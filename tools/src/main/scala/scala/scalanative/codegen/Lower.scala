// scalafmt: {maxColumn = 160}
package scala.scalanative
package codegen

import scala.collection.mutable

import scalanative.interflow.Interflow.LLVMIntrinsics
import scalanative.interflow.UseDef.eliminateDeadCode
import scalanative.linker._
import scalanative.nir.ControlFlow.{Block, Graph}
import scalanative.util.{ScopedVar, unsupported}

private[scalanative] object Lower {
  import ExternalThreadEntry._

  def apply(
      defns: Seq[nir.Defn]
  )(implicit meta: Metadata, logger: build.Logger): Seq[nir.Defn] =
    (new Impl).onDefns(defns)

  /** Lowers everything but the method bodies, see [[definitions]]. */
  def declarations(
      defns: Seq[nir.Defn]
  )(implicit meta: Metadata, logger: build.Logger): Seq[nir.Defn] =
    (new Impl).onDefns(defns, lowerDefinitions = false)

  /** Lowers method bodies one by one. Not thread-safe. */
  def definitions()(implicit
      meta: Metadata,
      logger: build.Logger
  ): nir.Defn.Define => nir.Defn.Define = {
    val impl = new Impl
    defn => impl.onDefn(defn).asInstanceOf[nir.Defn.Define]
  }

  private final class Impl(implicit meta: Metadata, logger: build.Logger) extends nir.Transform {
    import meta._
    import meta.layouts.{ArrayHeader, ClassRtti, ITable, Rtti}

    implicit val analysis: ReachabilityAnalysis.Result = meta.analysis

    val Object = analysis.infos(nir.Rt.Object.name).asInstanceOf[Class]

    private val zero = nir.Val.Int(0)
    private val none = nir.Next.None
    private val one = nir.Val.Int(1)
    val ClassRttiVtablePath = Seq(zero, nir.Val.Int(ClassRtti.VtableIdx))
    val ClassRttiITableMaskPath = Seq(zero, nir.Val.Int(ClassRtti.ITableMaskIdx))
    val ClassRttiITableShiftPath = Seq(zero, nir.Val.Int(ClassRtti.ITableShiftIdx))
    val ClassRttiItablesPath = Seq(zero, nir.Val.Int(ClassRtti.ItablesIdx))
    val ArrayHeaderLengthPath = Seq(zero, nir.Val.Int(ArrayHeader.LengthIdx))

    // Type of the bare runtime type information struct.
    private val classRttiType =
      rtti(analysis.infos(nir.Global.Top("java.lang.Object"))).struct

    // Names of the fields of the java.lang.String in the memory layout order.
    private val stringFieldNames = {
      val node = ClassRef.unapply(nir.Rt.StringName).get
      val names = layout(node).entries.map(_.name)
      assert(
        names.length == nir.Rt.jlStringFields.length,
        "unexpected fields of java.lang.String"
      )
      names
    }

    private val fresh = new util.ScopedVar[nir.Fresh]
    private val unwindHandler = new util.ScopedVar[Option[nir.Local]]
    private val currentDefnGraph = new util.ScopedVar[Graph]
    private val staticStackallocs = new util.ScopedVar[StaticStackallocs]
    private val coldBlocks = new util.ScopedVar[AllocationFastPath.ColdBlocks]
    private implicit val currentDefn: util.ScopedVar[nir.Defn.Define] = new util.ScopedVar()
    private implicit val intrinsicMethods: util.ScopedVar[mutable.Map[nir.Local, IntrinsicCall]] = new util.ScopedVar()
    private val generateLocalVariables =
      meta.config.sourceLevelDebuggingConfig.generateLocalVariables

    /* A copy has the type of the value it copies, which lowering can make less
     * precise than the type the value had in the sources: a string constant
     * becomes a raw pointer, a checked cast a copy of its operand. A local
     * variable keeps the source type for the debugger with a cast, which
     * unlike a copy is an instruction of its own.
     */
    private def copyOrNamedValue(n: nir.Local, ty: nir.Type, lowered: nir.Val): nir.Op =
      ty match {
        case ty: nir.Type.RefKind
            if generateLocalVariables &&
              ty != lowered.ty && ty != nir.Type.Unit &&
              ty != nir.Type.Null && ty != nir.Type.Nothing &&
              isNamedValue(n) =>
          nir.Op.Conv(nir.Conv.Bitcast, ty, lowered)
        case _ => nir.Op.Copy(lowered)
      }

    // Not the constant a `var` is initialized with: the variable is its slot
    private def isNamedValue(n: nir.Local): Boolean =
      currentDefn.get.debugInfo.localNames.get(n).exists(!mutableVariableNames.get.contains(_))
    private val mutableVariableNames = new util.ScopedVar[Set[nir.LocalName]]

    /* An unused value that the sources name is still a variable to show in
     * the debugger. Naming a constant costs nothing: a copy is not an
     * instruction and LLVM folds the cast of one. Anything else is only kept
     * where nothing else is optimized either.
     */
    private val keepUnusedLocalVariables = meta.buildConfig.isDebuggerBuild
    private def isLocalVariable(inst: nir.Inst.Let): Boolean = {
      def namesConstant = inst.op match {
        case nir.Op.Copy(_: nir.Val.Local)                      => false
        case _: nir.Op.Copy                                     => true
        case nir.Op.Conv(nir.Conv.Bitcast, _, _: nir.Val.Local) => false
        case nir.Op.Conv(nir.Conv.Bitcast, _, _)                => true
        case _                                                  => false
      }
      generateLocalVariables &&
        (keepUnusedLocalVariables || namesConstant) &&
        currentDefn.get.debugInfo.localNames.contains(inst.id)
    }

    private val blockInfo = mutable.Map.empty[Block, BlockInfo]
    // The values checked in any block of the method so far
    private val nullGuardedInMethod = mutable.HashSet.empty[nir.Val]
    private var currentBlock: Block = _
    // Objects allocated since the last point where a collection could have
    // run. They are young, so stores into them need no write barrier.
    private val youngObjects = mutable.Set.empty[nir.Local]
    // Raw pointers into objects, by the object they point into.
    private val rawPtrBases = mutable.Map.empty[nir.Local, nir.Val]
    // Raw pointers into stack memory of this method: stores through them need no barrier.
    private val stackSlots = mutable.Set.empty[nir.Local]
    private def getCurrentBlockInfo: BlockInfo = {
      assert(currentBlock != null)
      blockInfo.getOrElseUpdate(currentBlock, new BlockInfo())
    }
    class BlockInfo(
        val nullGuardedVals: mutable.Set[nir.Val] = mutable.Set.empty
    )

    // Whether `v` is checked on every path from the method's entry to this point of `currentBlock`.
    // An exception edge leaves its block in the middle, so its target is unchecked on entry.
    def isNullGuarded(currentBlock: Block, v: nir.Val): Boolean = {
      def checkedIn(block: Block) = blockInfo.get(block).exists(_.nullGuardedVals.contains(v))
      def uncheckedOnEntry(block: Block) =
        block.isEntry || block.inEdges.isEmpty || block.inEdges.exists(_.next.isInstanceOf[nir.Next.Unwind])
      // Walks back through the blocks that do not check `v`, looking for one entered unchecked.
      // This runs for nearly every pointer-dereferencing instruction of the program, so the
      // visited set is only allocated, small, once the walk goes past `currentBlock`: most
      // walks end there, with every predecessor checking `v`. Until then only `currentBlock`
      // has been visited.
      def guarded(): Boolean = {
        var visited = nir.LocalMap.unallocated[Unit]
        var todo: List[Block] = currentBlock :: Nil
        while (todo.nonEmpty) {
          val block = todo.head
          todo = todo.tail
          if (uncheckedOnEntry(block)) return false
          val edges = block.inEdges.iterator
          while (edges.hasNext) {
            val pred = edges.next().from
            val seen =
              if (!visited.isAllocated) pred eq currentBlock
              else visited.contains(pred.id)
            if (!seen && !checkedIn(pred)) {
              if (!visited.isAllocated) {
                visited = nir.LocalMap.withInitialSize[Unit](8)
                visited(currentBlock.id) = ()
              }
              visited(pred.id) = ()
              todo = pred :: todo
            }
          }
        }
        true
      }
      // A value that no block has checked yet is unchecked on some path
      checkedIn(currentBlock) || (nullGuardedInMethod.contains(v) && guarded())
    }

    private def inlinesAllocation: Boolean =
      meta.inlinesAllocation && !coldBlocks.get.contains(currentBlock)

    private def currentDefnRetType = {
      val nir.Type.Function(_, ret) = currentDefn.get.ty
      ret
    }

    private val unreachableSlowPath =
      mutable.Map.empty[Option[nir.Local], nir.Local]
    private val nullPointerSlowPath =
      mutable.Map.empty[Option[nir.Local], nir.Local]
    private val divisionByZeroSlowPath =
      mutable.Map.empty[Option[nir.Local], nir.Local]
    private val classCastSlowPath =
      mutable.Map.empty[Option[nir.Local], nir.Local]
    private val outOfBoundsSlowPath =
      mutable.Map.empty[Option[nir.Local], nir.Local]
    private val noSuchMethodSlowPath =
      mutable.Map.empty[Option[nir.Local], nir.Local]

    private def unwind: nir.Next =
      unwindHandler.get.fold[nir.Next](nir.Next.None) { handler =>
        val exc = nir.Val.Local(fresh(), nir.Rt.Throwable)
        nir.Next.Unwind(exc, nir.Next.Label(handler, Seq(exc)))
      }

    override def onDefns(defns: Seq[nir.Defn]): Seq[nir.Defn] =
      onDefns(defns, lowerDefinitions = true)

    def onDefns(
        defns: Seq[nir.Defn],
        lowerDefinitions: Boolean
    ): Seq[nir.Defn] = {
      val buf = mutable.UnrolledBuffer.empty[nir.Defn]

      defns.foreach {
        case _: nir.Defn.Class | _: nir.Defn.Module | _: nir.Defn.Trait =>
          ()
        case nir.Defn.Declare(attrs, MethodRef(_: Class | _: Trait, _), _) if !attrs.isExtern =>
          ()
        case nir.Defn.Var(attrs, FieldRef(_: Class, _), _, _) if !attrs.isExtern =>
          ()
        case defn: nir.Defn.Define if !lowerDefinitions =>
          buf += defn
        case defn =>
          buf += onDefn(defn)
      }

      buf.toSeq
    }

    override def onDefn(defn: nir.Defn): nir.Defn = defn match {
      case defn: nir.Defn.Define =>
        val nir.Type.Function(_, ty) = defn.ty
        val graph = Graph(defn.insts)
        ScopedVar.scoped(
          fresh := nir.Fresh(defn.insts),
          currentDefn := defn,
          mutableVariableNames := {
            if (generateLocalVariables)
              DebugVariables.mutableVariableNames(defn.insts, defn.debugInfo.localNames)
            else Set.empty
          },
          currentDefnGraph := graph,
          staticStackallocs := StaticStackallocs(graph),
          coldBlocks := new AllocationFastPath.ColdBlocks(defn, graph),
          intrinsicMethods := mutable.Map.empty
        ) {
          try super.onDefn(defn)
          finally {
            blockInfo.clear()
            nullGuardedInMethod.clear()
          }
        }
      case _ =>
        super.onDefn(defn)
    }

    override def onType(ty: nir.Type): nir.Type = ty

    def genNext(
        buf: nir.InstructionBuilder,
        next: nir.Next
    )(implicit pos: nir.SourcePosition): nir.Next = {
      next match {
        case nir.Next.Unwind(exc, next) =>
          nir.Next.Unwind(exc, genNext(buf, next))
        case nir.Next.Case(value, next) =>
          nir.Next.Case(genVal(buf, value), genNext(buf, next))
        case nir.Next.Label(name, args) =>
          nir.Next.Label(name, args.map(genVal(buf, _)))
        case n => n
      }
    }

    private def optionallyBoxedUnit(
        v: nir.Val
    )(implicit pos: nir.SourcePosition): nir.Val = {
      require(
        v.ty == nir.Type.Unit,
        s"Definition is expected to return Unit type, found ${v.ty}"
      )
      if (currentDefnRetType == nir.Type.Unit) nir.Val.Unit
      else unit
    }

    override def onInsts(insts: Seq[nir.Inst]): Seq[nir.Inst] = {
      val defn = currentDefn.get
      youngObjects.clear()
      rawPtrBases.clear()
      stackSlots.clear()
      val buf = new nir.InstructionBuilder()(fresh)
      val handlers = new nir.InstructionBuilder()(fresh)

      buf += insts.head

      // Native entry wrappers can box arguments or initialize their module
      // before calling the Scala method. Admission must precede all of that,
      // including the stack check below.
      val entryScope = if (ExternalThreadEntry.shouldGuard(defn)) {
        Some(buf.call(EnterManagedSig, EnterManaged, Nil, nir.Next.None)(defn.pos, nir.ScopeId.TopLevel))
      } else None
      def leaveEntry()(implicit pos: nir.SourcePosition): Unit =
        entryScope.foreach { scope =>
          buf.call(LeaveManagedSig, LeaveManaged, Seq(scope), nir.Next.None)(pos, nir.ScopeId.TopLevel)
        }

      var unwindHandlerCache = mutable.Map.empty[nir.Next, Option[nir.Local]]
      def getUnwindHandler(next: nir.Next)(implicit pos: nir.SourcePosition): Option[nir.Local] = unwindHandlerCache.getOrElseUpdate(
        next,
        next match {
          case nir.Next.None if entryScope.nonEmpty =>
            val handler = fresh()
            val exc = nir.Val.Local(fresh(), nir.Rt.Throwable)
            handlers.label(handler, Seq(exc))
            if (platform.handlersCallOnCatch) {
              handlers.call(ExceptionOnCatchSig, ExceptionOnCatch, Seq(exc), nir.Next.None)(pos, nir.ScopeId.TopLevel)
            }
            handlers.call(LeaveManagedAndThrowSig, LeaveManagedAndThrow, entryScope.toSeq :+ exc, nir.Next.None)(pos, nir.ScopeId.TopLevel)
            handlers.unreachable(nir.Next.None)
            Some(handler)
          case nir.Next.None              => None
          case nir.Next.Unwind(exc, next) =>
            val handler = fresh()
            handlers.label(handler, Seq(exc))
            if (platform.handlersCallOnCatch) {
              handlers.call(ExceptionOnCatchSig, ExceptionOnCatch, Seq(exc), nir.Next.None)(pos, nir.ScopeId.TopLevel)
            }
            handlers.jump(next)
            Some(handler)
          case _ =>
            util.unreachable
        }
      )

      // Polling before `ret` would keep calls out of tail position
      genGCYieldpoint(buf)(defn.pos, nir.ScopeId.TopLevel)

      insts.foreach {
        case inst @ nir.Inst.Let(n, nir.Op.Var(ty), unwind) =>
          buf.let(n, nir.Op.Stackalloc(ty, one), unwind)(inst.pos, inst.scopeId)
        case _ => ()
      }
      // Zeroed at the original position, see genStackallocOp
      staticStackallocs.get.hoisted.foreach { inst =>
        buf.let(inst.id, inst.op, nir.Next.None)(inst.pos, inst.scopeId)
      }

      // Stack checks can throw too; use the entry cleanup handler when present.
      // On Windows the VEH only sets a pending flag; this poll throws so
      // synchronized/finally cleanup runs outside the vectored-handler context.
      // The check reads C thread-local state (a call on Darwin), so first poll
      // a global count of the threads that have a pending overflow or a guard
      // to protect again, and call into C only when it is non-zero. Emitted
      // after the stack slots so that their allocas stay in the entry block.
      if (shouldGenerateStackOverflowChecks(defn)) {
        // Explicit position and scope: an implicit ScopeId here would be
        // ambiguous with `lastScopeId` below on Scala 2.
        val pos = defn.pos
        val scopeId = nir.ScopeId.TopLevel
        ScopedVar.scoped(unwindHandler := getUnwindHandler(nir.Next.None)(pos)) {
          if (!platform.isMultithreadingEnabled)
            buf.call(CheckStackOverflowGuardsSig, CheckStackOverflowGuards, Nil, unwind)(pos, scopeId)
          else {
            val pendingCount = buf.let(
              nir.Op.Load(nir.Type.Int, StackOverflowPendingCount, Some(nir.MemoryOrder.Monotonic)),
              nir.Next.None
            )(pos, scopeId)
            val isPending = buf.comp(nir.Comp.Ine, nir.Type.Int, pendingCount, nir.Val.Int(0), nir.Next.None)(pos, scopeId)
            val pendingL = fresh()
            val continueL = fresh()
            buf.branch(isPending, nir.Next(pendingL), nir.Next(continueL))(pos)
            buf.label(pendingL)(pos)
            buf.call(CheckStackOverflowGuardsSig, CheckStackOverflowGuards, Nil, unwind)(pos, scopeId)
            buf.jump(nir.Next(continueL))(pos)
            buf.label(continueL)(pos)
          }
        }
      }

      // Stack slots for lambdas which do not escape this method, see LambdaEscapeAnalysis
      lambdaStackSlots = nir.LocalMap.unallocated
      meta.stackAllocatedLambdas.get(defn.name).foreach { stackAllocated =>
        lambdaStackSlots = nir.LocalMap.empty
        insts.foreach {
          case inst @ nir.Inst.Let(n, _: nir.Op.Lambda, _) =>
            val cls = stackAllocated.getOrNull(n)
            if (cls != null) {
              val struct = meta.layout(cls).struct
              lambdaStackSlots(n) = buf.let(fresh(), nir.Op.Stackalloc(struct, one), nir.Next.None)(inst.pos, nir.ScopeId.TopLevel)
            }
          case _ => ()
        }
      }

      val nir.Inst.Label(firstLabel, _) = insts.head: @unchecked
      currentBlock = currentDefnGraph.get.block(firstLabel)
      val labelPositions = nir.LocalMap.empty[Int]
      locally {
        var position = 0
        insts.foreach {
          case nir.Inst.Label(id, _) =>
            labelPositions(id) = position
            position += 1
          case _ => ()
        }
      }
      var currentBlockPosition = labelPositions(firstLabel)

      genThisValueNullGuardIfUsed(
        currentDefn.get,
        buf,
        () => getUnwindHandler(nir.Next.None)(insts.head.pos)
      )

      implicit var lastScopeId: nir.ScopeId = nir.ScopeId.TopLevel
      insts.tail.foreach {
        case inst @ nir.Inst.Let(n, op, unwind) =>
          ScopedVar.scoped(
            unwindHandler := getUnwindHandler(unwind)(inst.pos)
          ) {
            lastScopeId = inst.scopeId
            genLet(buf, n, op)(inst.pos, lastScopeId)
            if (platform.useGCWriteBarrier) {
              trackYoungObjects(n, op)
              trackRawPtrBase(n, op)
            }
          }

        case inst @ nir.Inst.Throw(v, unwind) =>
          ScopedVar.scoped(
            unwindHandler := getUnwindHandler(unwind)(inst.pos)
          ) {
            genThrow(buf, v, unwind)(inst.pos, lastScopeId)
          }

        case inst @ nir.Inst.Unreachable(unwind) =>
          ScopedVar.scoped(
            unwindHandler := getUnwindHandler(unwind)(inst.pos)
          ) {
            genUnreachable(buf)(inst.pos)
          }

        case inst @ nir.Inst.Ret(v) =>
          implicit val pos: nir.SourcePosition = inst.pos
          if (config.semanticsConfig.finalFields.isNone) () // no-op
          else
            currentDefn.get.name match {
              case nir.Global.Member(ClassRef(cls), sig) if sig.isCtor && publishesFinalFields(cls) =>
                // Release memory fence after initialization of constructor with final fields
                buf.fence(nir.MemoryOrder.Release)
              case _ => () // no-op
            }
          val retVal =
            if (v.ty == nir.Type.Unit) optionallyBoxedUnit(v)
            else genVal(buf, v)
          leaveEntry()
          buf += nir.Inst.Ret(retVal)

        case inst @ nir.Inst.Jump(next) =>
          implicit val pos: nir.SourcePosition = inst.pos
          // Generate GC yield points before backward jumps, e.g. in loops
          next match {
            case nir.Next.Label(target, _) if labelPositions(target) <= currentBlockPosition =>
              genGCYieldpoint(buf)
            case _ => ()
          }
          buf += nir.Inst.Jump(genNext(buf, next))

        case inst @ nir.Inst.Label(id, params) =>
          youngObjects.clear()
          currentBlockPosition = labelPositions(id)
          currentBlock = currentDefnGraph.get
            .blockOption(id)
            .getOrElse {
              // Block is not reachable, it's not a part of control flow graph
              val instIdx = insts.indexOf(inst)
              val lastInstIdx =
                insts.indexWhere(_.isInstanceOf[nir.Inst.Cf], from = instIdx)
              Block(
                id = id,
                params = params,
                insts = insts.slice(instIdx, lastInstIdx + 1),
                isEntry = false
              )(inst.pos)
            }
          buf += inst

        case inst =>
          buf += inst
      }

      locally {
        implicit val pos: nir.SourcePosition = nir.SourcePosition.NoPosition
        genNullPointerSlowPath(buf)
        genDivisionByZeroSlowPath(buf)
        genClassCastSlowPath(buf)
        genUnreachableSlowPath(buf)
        genOutOfBoundsSlowPath(buf)
        genNoSuchMethodSlowPath(buf)
      }

      nullPointerSlowPath.clear()
      divisionByZeroSlowPath.clear()
      classCastSlowPath.clear()
      unreachableSlowPath.clear()
      outOfBoundsSlowPath.clear()
      noSuchMethodSlowPath.clear()

      buf ++= handlers

      val loweredInsts = buf.toSeq.map(onInst)
      try eliminateDeadCode(loweredInsts, isLocalVariable)
      catch {
        case scala.util.control.NonFatal(error) =>
          logger.synchronized {
            logger.error(
              s"""|Dead code elimnation failed: ${error.getMessage()}
                  |Original defn: 
                  |${currentDefn.get.show}
                  |Lowered instructions: 
                  |${loweredInsts.zipWithIndex.map { case (inst, idx) => s"${idx.toString().padTo(4, ' ')}| ${inst.show}" }.mkString("\n")}
                  |""".stripMargin
            )
          }
          throw error
      }
    }

    // A constructor of `cls` ends with a release fence
    private def publishesFinalFields(cls: Class): Boolean =
      (config.semanticsConfig.finalFields.isStrict && cls.hasFinalFields) ||
        (config.semanticsConfig.finalFields.isRelaxed && cls.hasFinalSafePublishFields)

    override def onInst(inst: nir.Inst): nir.Inst = {
      implicit def pos: nir.SourcePosition = inst.pos
      inst match {
        case nir.Inst.Ret(v) if v.ty == nir.Type.Unit =>
          nir.Inst.Ret(optionallyBoxedUnit(v))
        case _ =>
          super.onInst(inst)
      }
    }

    override def onVal(value: nir.Val): nir.Val = value match {
      case nir.Val.ClassOf(_) =>
        util.unsupported("Lowering ClassOf needs nir.InstructionBuilder")
      case nir.Val.Global(ScopeRef(node), _) =>
        rtti(node).const
      case nir.Val.String(v) =>
        genStringVal(v)
      case nir.Val.Unit =>
        unit
      case _ =>
        super.onVal(value)
    }

    def genVal(buf: nir.InstructionBuilder, value: nir.Val)(implicit
        pos: nir.SourcePosition
    ): nir.Val =
      value match {
        case nir.Val.ClassOf(ScopeRef(node)) =>
          rtti(node).const
        case nir.Val.Const(v) =>
          nir.Val.Const(genVal(buf, v))
        case nir.Val.StructValue(values) =>
          nir.Val.StructValue(values.map(genVal(buf, _)))
        case nir.Val.ArrayValue(ty, values) =>
          nir.Val.ArrayValue(onType(ty), values.map(genVal(buf, _)))
        case _ => onVal(value)
      }

    /** Loads the RTTI of the class of a non-null object. */
    def genLoadRtti(buf: nir.InstructionBuilder, obj: nir.Val)(implicit
        srcPosition: nir.SourcePosition,
        scopeId: nir.ScopeId
    ): nir.Val =
      if (!meta.usesCompactClassRefs) buf.let(nir.Op.Load(nir.Type.Ptr, obj), unwind)
      else {
        val reference = genLoadClassRef(buf, obj)
        val offset = buf.let(nir.Op.Conv(nir.Conv.Sext, nir.Type.Long, reference), unwind)
        buf.let(nir.Op.Elem(nir.Type.Byte, ClassReference.Base, Seq(offset)), unwind)
      }

    /** Loads the class reference of a non-null object, an Int, see ClassReference. Does not read the other half of the header word: other threads can write the
     *  lock word there.
     */
    private def genLoadClassRef(buf: nir.InstructionBuilder, obj: nir.Val)(implicit
        srcPosition: nir.SourcePosition,
        scopeId: nir.ScopeId
    ): nir.Val = {
      val offset = nir.Val.Long(ClassReference.ReferenceOffset)
      val reference = buf.let(nir.Op.Elem(nir.Type.Byte, obj, Seq(offset)), unwind)
      buf.let(nir.Op.Load(nir.Type.Int, reference), unwind)
    }

    /** Tests if the class of a non-null object is the class with the RTTI `clsRtti`. */
    def genIsExactClass(buf: nir.InstructionBuilder, obj: nir.Val, clsRtti: nir.Val.Global)(implicit
        srcPosition: nir.SourcePosition,
        scopeId: nir.ScopeId
    ): nir.Val =
      meta.classBase.offsetOf(clsRtti.name) match {
        // The class is in the class base: its reference is a constant
        case Some(known) =>
          val reference = genLoadClassRef(buf, obj)
          buf.let(
            nir.Op.Comp(nir.Comp.Ieq, nir.Type.Int, reference, nir.Val.Int(known.toInt)),
            unwind
          )
        // The reference of other classes is not a constant. It is cheaper to
        // decode the header once than to compute a reference for each test.
        case None =>
          val typeptr = genLoadRtti(buf, obj)
          buf.let(nir.Op.Comp(nir.Comp.Ieq, nir.Type.Ptr, typeptr, clsRtti), unwind)
      }

    def genNullPointerSlowPath(
        buf: nir.InstructionBuilder
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      nullPointerSlowPath.toSeq.sortBy(_._2.id).foreach {
        case (slowPathUnwindHandler, slowPath) =>
          ScopedVar.scoped(
            unwindHandler := slowPathUnwindHandler
          ) {
            buf.label(slowPath)
            buf.call(
              throwNullPointerTy,
              throwNullPointerVal,
              Seq(nir.Val.Null),
              unwind
            )
            buf.unreachable(nir.Next.None)
          }
      }
    }

    def genDivisionByZeroSlowPath(
        buf: nir.InstructionBuilder
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      divisionByZeroSlowPath.toSeq.sortBy(_._2.id).foreach {
        case (slowPathUnwindHandler, slowPath) =>
          ScopedVar.scoped(
            unwindHandler := slowPathUnwindHandler
          ) {
            buf.label(slowPath)
            buf.call(
              throwDivisionByZeroTy,
              throwDivisionByZeroVal,
              Seq(nir.Val.Null),
              unwind
            )
            buf.unreachable(nir.Next.None)
          }
      }
    }

    def genClassCastSlowPath(
        buf: nir.InstructionBuilder
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      classCastSlowPath.toSeq.sortBy(_._2.id).foreach {
        case (slowPathUnwindHandler, slowPath) =>
          ScopedVar.scoped(
            unwindHandler := slowPathUnwindHandler
          ) {
            val obj = nir.Val.Local(fresh(), nir.Type.Ptr)
            val toty = nir.Val.Local(fresh(), nir.Type.Ptr)

            buf.label(slowPath, Seq(obj, toty))
            val fromty = genLoadRtti(buf, obj)
            buf.call(
              throwClassCastTy,
              throwClassCastVal,
              Seq(nir.Val.Null, fromty, toty),
              unwind
            )
            buf.unreachable(nir.Next.None)
          }
      }
    }

    def genUnreachableSlowPath(
        buf: nir.InstructionBuilder
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      unreachableSlowPath.toSeq.sortBy(_._2.id).foreach {
        case (slowPathUnwindHandler, slowPath) =>
          ScopedVar.scoped(
            unwindHandler := slowPathUnwindHandler
          ) {
            buf.label(slowPath)
            buf.call(
              throwUndefinedTy,
              throwUndefinedVal,
              Seq(nir.Val.Null),
              unwind
            )
            buf.unreachable(nir.Next.None)
          }
      }
    }

    def genOutOfBoundsSlowPath(
        buf: nir.InstructionBuilder
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      outOfBoundsSlowPath.toSeq.sortBy(_._2.id).foreach {
        case (slowPathUnwindHandler, slowPath) =>
          ScopedVar.scoped(
            unwindHandler := slowPathUnwindHandler
          ) {
            val idx = nir.Val.Local(fresh(), nir.Type.Int)
            val len = nir.Val.Local(fresh(), nir.Type.Int)

            buf.label(slowPath, Seq(idx, len))
            buf.call(
              throwOutOfBoundsTy,
              throwOutOfBoundsVal,
              Seq(nir.Val.Null, idx, len),
              unwind
            )
            buf.unreachable(nir.Next.None)
          }
      }
    }

    def genNoSuchMethodSlowPath(
        buf: nir.InstructionBuilder
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      noSuchMethodSlowPath.toSeq.sortBy(_._2.id).foreach {
        case (slowPathUnwindHandler, slowPath) =>
          ScopedVar.scoped(
            unwindHandler := slowPathUnwindHandler
          ) {
            val sig = nir.Val.Local(fresh(), nir.Type.Ptr)

            buf.label(slowPath, Seq(sig))
            buf.call(
              throwNoSuchMethodTy,
              throwNoSuchMethodVal,
              Seq(nir.Val.Null, sig),
              unwind
            )
            buf.unreachable(nir.Next.None)
          }
      }
    }

    def genLet(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        op: nir.Op
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit =
      op.resty match {
        case nir.Type.Unit =>
          genOp(buf, fresh(), op)
          buf.let(n, nir.Op.Copy(unit), unwind)
        case nir.Type.Nothing =>
          genOp(buf, fresh(), op)
          genUnreachable(buf)
          buf.label(fresh(), Seq(nir.Val.Local(n, op.resty)))
        case _ =>
          genOp(buf, n, op)
      }

    def genThrow(
        buf: nir.InstructionBuilder,
        exc: nir.Val,
        unwind: nir.Next
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId) = {
      genGuardNotNull(buf, exc)
      unwind match {
        case nir.Next.Unwind(excVal, toLabel) =>
          // We know exactly where the next exception handler is defined.
          // Jump to the label and skip unwinding
          buf.jump(toLabel.id, Seq(exc))
        case _ =>
          // Invoke scalanative_throw and let exception handling find the handler
          genOp(buf, fresh(), nir.Op.Call(throwSig, throw_, Seq(exc)))
          buf.unreachable(nir.Next.None)
      }
    }

    def genUnreachable(
        buf: nir.InstructionBuilder
    )(implicit pos: nir.SourcePosition) = {
      val failL = unreachableSlowPath.getOrElseUpdate(unwindHandler, fresh())

      buf.jump(nir.Next(failL))
    }

    def genOp(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        op: nir.Op
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      op match {
        case op: nir.Op.Field =>
          genFieldOp(buf, n, op)
        case op: nir.Op.Fieldload =>
          genFieldloadOp(buf, n, op)
        case op: nir.Op.Fieldstore =>
          genFieldstoreOp(buf, n, op)
        case op: nir.Op.Load =>
          genLoadOp(buf, n, op)
        case op: nir.Op.Store =>
          if (isReferenceStore(op.ty, op.value)) genRawStoreWriteBarrier(buf, op.ptr)
          genStoreOp(buf, n, op)
        case op: nir.Op.Method =>
          genMethodOp(buf, n, op)
        case op: nir.Op.Dynmethod =>
          genDynmethodOp(buf, n, op)
        case op: nir.Op.Is =>
          genIsOp(buf, n, op)
        case op: nir.Op.As =>
          genAsOp(buf, n, op)
        case op: nir.Op.SizeOf =>
          genSizeOfOp(buf, n, op)
        case op: nir.Op.AlignmentOf =>
          genAlignmentOfOp(buf, n, op)
        case op: nir.Op.Classalloc =>
          genClassallocOp(buf, n, op)
        case op: nir.Op.Lambda =>
          genLambdaOp(buf, n, op)
        case op: nir.Op.Conv =>
          genConvOp(buf, n, op)
        case op: nir.Op.Call =>
          op match {
            case IntrinsicCall(kind) => genIntrinsicCallOp(kind, buf, n, op)
            // The saved stack pointer is an absolute address, it cannot be restored in a frame relocated by a continuation
            case nir.Op.Call(_, LLVMIntrinsics.StackRestore, _) if staticStackallocs.get.dropStackRestores => ()
            case _                                                                                         => genCallOp(buf, n, op)
          }
        case op: nir.Op.Comp =>
          genCompOp(buf, n, op)
        case op: nir.Op.Bin =>
          genBinOp(buf, n, op)
        case op: nir.Op.Box =>
          genBoxOp(buf, n, op)
        case op: nir.Op.Unbox =>
          genUnboxOp(buf, n, op)
        case op: nir.Op.Module =>
          genModuleOp(buf, n, op)
        case nir.Op.Var(_) =>
          () // Already emmited
        case nir.Op.Varload(nir.Val.Local(slot, nir.Type.Var(ty))) =>
          genLoadOp(buf, n, nir.Op.Load(ty, nir.Val.Local(slot, nir.Type.Ptr)))
        case nir.Op.Varstore(nir.Val.Local(slot, nir.Type.Var(ty)), value) =>
          genStoreOp(
            buf,
            n,
            nir.Op.Store(ty, nir.Val.Local(slot, nir.Type.Ptr), genVal(buf, value))
          )
        case op: nir.Op.Arrayalloc =>
          genArrayallocOp(buf, n, op)
        case op: nir.Op.Arrayload =>
          genArrayloadOp(buf, n, op)
        case op: nir.Op.Arraystore =>
          genArraystoreOp(buf, n, op)
        case op: nir.Op.AtomicLoad =>
          val ptr = genVal(buf, op.ptr)
          val ty = atomicType(op.ty)
          fromAtomic(buf, n, op.ty) { r =>
            genAtomic(buf, r, ty, op.order, LoadOrder)(o => nir.Op.AtomicLoad(ty, ptr, o))
          }
        case op: nir.Op.AtomicStore =>
          if (isReferenceStore(op.ty, op.value)) genRawStoreWriteBarrier(buf, op.ptr)
          val ptr = genVal(buf, op.ptr)
          val value = toAtomic(buf, op.value)
          val ty = atomicType(op.ty)
          genAtomic(buf, n, op.resty, op.order, StoreOrder)(o => nir.Op.AtomicStore(ty, ptr, value, o))
        case op: nir.Op.AtomicUpdate =>
          if (op.update == nir.AtomicUpdate.Exchange && isReferenceStore(op.ty, op.value))
            genRawStoreWriteBarrier(buf, op.ptr)
          val ptr = genVal(buf, op.ptr)
          val value = toAtomic(buf, op.value)
          val ty = atomicType(op.ty)
          fromAtomic(buf, n, op.ty) { r =>
            genAtomic(buf, r, ty, op.order, AnyOrder)(o => op.copy(ty = ty, ptr = ptr, value = value, order = o))
          }
        case op: nir.Op.CmpXchg =>
          if (isReferenceStore(op.ty, op.desired)) genRawStoreWriteBarrier(buf, op.ptr)
          val ty = atomicType(op.ty)
          val cmpxchg = op.copy(
            ty = ty,
            ptr = genVal(buf, op.ptr),
            expected = toAtomic(buf, op.expected),
            desired = toAtomic(buf, op.desired)
          )
          val resty = cmpxchg.resty
          def gen(r: nir.Local) =
            genOrdered(buf, r, resty, op.success, AnyOrder) { (r, success) =>
              // A single switch for the same order
              val failure = if (op.failure == op.success) success else op.failure
              genAtomic(buf, r, resty, failure, FailureOrder) { failure =>
                cmpxchg.copy(success = success, failure = failure)
              }
            }
          if (op.ty != nir.Type.Bool) gen(n)
          else {
            // The previous value as a bool
            val r = fresh()
            gen(r)
            val result = nir.Val.Local(r, resty)
            val old = buf.let(nir.Op.Extract(result, Seq(0)), nir.Next.None)
            val stored = buf.let(nir.Op.Extract(result, Seq(1)), nir.Next.None)
            val oldBool = fresh()
            genConvOp(buf, oldBool, nir.Op.Conv(nir.Conv.Trunc, nir.Type.Bool, old))
            val boolty = op.resty
            val withOld = buf.let(
              nir.Op.Insert(nir.Val.Zero(boolty), nir.Val.Local(oldBool, nir.Type.Bool), Seq(0)),
              nir.Next.None
            )
            buf.let(n, nir.Op.Insert(withOld, stored, Seq(1)), nir.Next.None)
          }
        case op: nir.Op.AtomicFence =>
          genOrdered(buf, n, op.resty, op.order, AnyOrder) { (n, order) =>
            // A relaxed fence is none
            if (order.value != nir.MemoryOrder.Value.Relaxed) buf.let(n, op.copy(order = order), nir.Next.None)
          }
        case op: nir.Op.Arraylength =>
          genArraylengthOp(buf, n, op)
        case op: nir.Op.Stackalloc =>
          genStackallocOp(buf, n, op)
        case op: nir.Op.Copy =>
          val v = genVal(buf, op.value)
          buf.let(n, copyOrNamedValue(n, op.value.ty, v), unwind)
        case _ =>
          buf.let(n, op, unwind)
      }
    }

    import nir.MemoryOrder.{Value => Order}

    // The order an atomic takes for each order: consume is acquire, any
    // order not valid for it is seq_cst
    private val LoadOrder: Int => Int = {
      case Order.Relaxed                 => Order.Relaxed
      case Order.Consume | Order.Acquire => Order.Acquire
      case _                             => Order.SeqCst
    }
    private val StoreOrder: Int => Int = {
      case Order.Relaxed => Order.Relaxed
      case Order.Release => Order.Release
      case _             => Order.SeqCst
    }
    private val AnyOrder: Int => Int = {
      case Order.Consume                                                      => Order.Acquire
      case o @ (Order.Relaxed | Order.Acquire | Order.Release | Order.AcqRel) => o
      case _                                                                  => Order.SeqCst
    }
    // The failure order of a cmpxchg, which cannot release
    private val FailureOrder: Int => Int = {
      case Order.Relaxed | Order.Release                => Order.Relaxed
      case Order.Consume | Order.Acquire | Order.AcqRel => Order.Acquire
      case _                                            => Order.SeqCst
    }

    // LLVM has no atomic i1: a bool is a byte
    private def atomicType(ty: nir.Type): nir.Type =
      if (ty == nir.Type.Bool) nir.Type.Byte else ty

    private def toAtomic(buf: nir.InstructionBuilder, value: nir.Val)(implicit
        pos: nir.SourcePosition,
        scope: nir.ScopeId
    ): nir.Val = {
      val v = genVal(buf, value)
      if (v.ty != nir.Type.Bool) v
      else {
        val byte = fresh()
        genConvOp(buf, byte, nir.Op.Conv(nir.Conv.Zext, nir.Type.Byte, v))
        nir.Val.Local(byte, nir.Type.Byte)
      }
    }

    private def fromAtomic(buf: nir.InstructionBuilder, n: nir.Local, ty: nir.Type)(
        gen: nir.Local => Unit
    )(implicit pos: nir.SourcePosition, scope: nir.ScopeId): Unit =
      if (ty != nir.Type.Bool) gen(n)
      else {
        val byte = fresh()
        gen(byte)
        genConvOp(buf, n, nir.Op.Conv(nir.Conv.Trunc, nir.Type.Bool, nir.Val.Local(byte, nir.Type.Byte)))
      }

    /** An atomic of a memory order, a switch on it when it is not constant. */
    private def genAtomic(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        resty: nir.Type,
        order: nir.Val,
        valid: Int => Int
    )(op: nir.Val.Int => nir.Op)(implicit pos: nir.SourcePosition, scope: nir.ScopeId): Unit =
      genOrdered(buf, n, resty, order, valid) { (n, order) =>
        buf.let(n, op(order), nir.Next.None)
      }

    /** Generates the result `n` for the order, or for each one it may be. */
    private def genOrdered(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        resty: nir.Type,
        order: nir.Val,
        valid: Int => Int
    )(gen: (nir.Local, nir.Val.Int) => Unit)(implicit pos: nir.SourcePosition, scope: nir.ScopeId): Unit =
      order match {
        case nir.Val.Int(order) =>
          gen(n, nir.Val.Int(valid(order)))
        case _ =>
          val orders = (Order.Relaxed to Order.SeqCst).map(valid).distinct
          val labels = orders.map(_ -> fresh()).toMap
          val merge = fresh()
          val cases = (Order.Relaxed until Order.SeqCst).collect {
            case o if valid(o) != valid(Order.SeqCst) =>
              nir.Next.Case(nir.Val.Int(o), nir.Next(labels(valid(o))))
          }
          buf.switch(genVal(buf, order), nir.Next(labels(valid(Order.SeqCst))), cases)
          val isUnit = resty == nir.Type.Unit
          orders.foreach { o =>
            buf.label(labels(o))
            val r = fresh()
            gen(r, nir.Val.Int(o))
            if (isUnit) buf.jump(nir.Next(merge))
            else buf.jump(nir.Next.Label(merge, Seq(nir.Val.Local(r, resty))))
          }
          if (isUnit) buf.label(merge)
          else buf.label(merge, Seq(nir.Val.Local(n, resty)))
      }

    def genGuardNotNull(
        buf: nir.InstructionBuilder,
        obj: nir.Val
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit =
      obj.ty match {
        case ty: nir.Type.RefKind if !ty.isNullable =>
          ()

        case _ if !isNullGuarded(currentBlock, obj) =>
          getCurrentBlockInfo.nullGuardedVals += obj
          nullGuardedInMethod += obj
          import buf._
          val v = genVal(buf, obj)

          val notNullL = fresh()
          val isNullL =
            nullPointerSlowPath.getOrElseUpdate(unwindHandler, fresh())

          val isNull = comp(nir.Comp.Ine, v.ty, v, nir.Val.Null, unwind)
          branch(isNull, nir.Next(notNullL), nir.Next(isNullL))
          label(notNullL)

        case _ => ()
      }

    // Interflow passes the object of the RTTI intrinsics as a reference, which
    // may be null, nativelib as a raw pointer
    private def genGuardRefNotNull(
        buf: nir.InstructionBuilder,
        obj: nir.Val
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit =
      if (obj.ty.isInstanceOf[nir.Type.RefKind]) genGuardNotNull(buf, obj)

    def genGuardInBounds(
        buf: nir.InstructionBuilder,
        idx: nir.Val,
        len: nir.Val
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      import buf._

      val inBoundsL = fresh()
      val outOfBoundsL =
        outOfBoundsSlowPath.getOrElseUpdate(unwindHandler, fresh())

      val gt0 = comp(nir.Comp.Sge, nir.Type.Int, idx, zero, unwind)
      val ltLen = comp(nir.Comp.Slt, nir.Type.Int, idx, len, unwind)
      val inBounds = bin(nir.Bin.And, nir.Type.Bool, gt0, ltLen, unwind)
      branch(
        inBounds,
        nir.Next(inBoundsL),
        nir.Next.Label(outOfBoundsL, Seq(idx, len))
      )
      label(inBoundsL)
    }

    def genFieldElemOp(
        buf: nir.InstructionBuilder,
        obj: nir.Val,
        name: nir.Global.Member
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId) = {
      import buf._
      val v = genVal(buf, obj)
      val FieldRef(cls: Class, fld) = name: @unchecked

      val layout = meta.layout(cls)
      val ty = layout.struct
      val index = layout.index(fld)

      genGuardNotNull(buf, v)
      elem(ty, v, Seq(zero, nir.Val.Int(index)), unwind)
    }

    def genFieldloadOp(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        op: nir.Op.Fieldload
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId) = {
      val nir.Op.Fieldload(ty, obj, name) = op
      val field = name match {
        case FieldRef(_, field) => field
        case _                  =>
          throw new LinkingException(s"Metadata for field '$name' not found")
      }

      val memoryOrder =
        if (field.attrs.isVolatile) Some(nir.MemoryOrder.SeqCst)
        else heapAccessOrder(ty)

      // Acquire memory fence before loading a final field
      if (field.attrs.isFinal && {
            config.semanticsConfig.finalFields.isStrict ||
            (field.attrs.isSafePublish && config.semanticsConfig.finalFields.isRelaxed)
          }) buf.fence(nir.MemoryOrder.Acquire)

      val elem = genFieldElemOp(buf, genVal(buf, obj), name)
      genLoadOp(buf, n, nir.Op.Load(ty, elem, memoryOrder, nir.MemoryAccess.Field))
    }

    def genFieldstoreOp(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        op: nir.Op.Fieldstore
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId) = {
      val nir.Op.Fieldstore(ty, obj, name, value) = op
      val field = name match {
        case FieldRef(_, field) => field
        case _                  =>
          throw new LinkingException(s"Metadata for field '$name' not found")
      }

      val memoryOrder =
        if (field.attrs.isVolatile) Some(nir.MemoryOrder.SeqCst)
        else heapAccessOrder(ty)
      val objVal = genVal(buf, obj)
      val elem = genFieldElemOp(buf, objVal, name)
      if (needsWriteBarrier(ty, obj, value)) genWriteBarrier(buf, objVal)
      genStoreOp(buf, n, nir.Op.Store(ty, elem, value, memoryOrder, nir.MemoryAccess.Field))
    }

    private def needsWriteBarrier(
        ty: nir.Type,
        obj: nir.Val,
        value: nir.Val
    ): Boolean =
      isReferenceStore(ty, value) && !isYoung(obj)

    private def isYoung(obj: nir.Val): Boolean = obj match {
      case nir.Val.Local(id, _) => youngObjects.contains(id)
      case _                    => false
    }

    /** Only operations that cannot allocate or reach a safepoint keep the objects allocated before them young.
     */
    private def trackYoungObjects(n: nir.Local, op: nir.Op): Unit = op match {
      case _: nir.Op.Classalloc =>
        youngObjects.clear()
        youngObjects += n
      case nir.Op.Copy(nir.Val.Local(id, _)) if youngObjects.contains(id) =>
        youngObjects += n
      case _: nir.Op.Fieldload | _: nir.Op.Fieldstore | _: nir.Op.Field | _: nir.Op.Load | _: nir.Op.Store | _: nir.Op.Elem | _: nir.Op.Copy | _: nir.Op.Conv |
          _: nir.Op.Bin | _: nir.Op.Comp | _: nir.Op.Arrayload | _: nir.Op.Arraystore | _: nir.Op.Arraylength =>
        ()
      case _ =>
        youngObjects.clear()
    }

    /** Remembers `obj`, already known to be non-null, when the GC considers it old and has not remembered it since the last collection. See
     *  gc/immix_commix/WriteBarrier.h for the protocol.
     */
    private def genWriteBarrier(buf: nir.InstructionBuilder, obj: nir.Val, slot: Option[nir.Val] = None)(implicit
        srcPosition: nir.SourcePosition,
        scopeId: nir.ScopeId
    ): Unit = {
      import buf._
      val sizeTy = nir.Type.Size
      val slowL, doneL = fresh()

      // One ObjectMeta byte per allocation granule of two words.
      val granuleShift = if (platform.is32Bit) 3 else 4
      val index = platform.gcBarrierWindowBits match {
        case None =>
          val offset = genHeapRangeCheck(buf, obj, doneL)
          bin(nir.Bin.Lshr, sizeTy, offset, nir.Val.Size(granuleShift), unwind)
        case Some(windowBits) =>
          // The heap is aligned to the barrier window and the bytemap covers
          // all of it (see WriteBarrier.h), so the masked address indexes it
          // for any object. An object outside the heap reads an unrelated
          // byte; the slow path checks the range.
          val addr = conv(nir.Conv.Ptrtoint, sizeTy, obj, unwind)
          val granule =
            bin(nir.Bin.Lshr, sizeTy, addr, nir.Val.Size(granuleShift), unwind)
          bin(nir.Bin.And, sizeTy, granule, nir.Val.Size((1L << (windowBits - granuleShift)) - 1), unwind)
      }
      val bytemap = load(nir.Type.Ptr, GCBarrierBytemap, unwind)
      val metaPtr = elem(nir.Type.Byte, bytemap, Seq(index), unwind)
      val meta = load(nir.Type.Byte, metaPtr, unwind, Some(nir.MemoryOrder.Monotonic))
      val isOldUnlogged = comp(
        nir.Comp.Ieq,
        nir.Type.Byte,
        meta,
        nir.Val.Byte(GCBarrierOldUnlogged),
        unwind
      )
      branch(isOldUnlogged, nir.Next(slowL), nir.Next(doneL))

      label(slowL)
      slot match {
        case Some(slot) => call(GCWriteBarrierElemSig, GCWriteBarrierElem, Seq(obj, slot), unwind)
        case None       => call(GCWriteBarrierSlowSig, GCWriteBarrierSlow, Seq(obj), unwind)
      }
      jump(nir.Next(doneL))
      label(doneL)
    }

    /** Records the object a raw pointer was derived from, so that stores through it can use the object barrier. Locals are in SSA form, so the relation holds
     *  in every block of the method.
     */
    private def trackRawPtrBase(n: nir.Local, op: nir.Op): Unit = {
      def isRef(value: nir.Val) = value.ty.isInstanceOf[nir.Type.RefKind]
      def inheritBase(ptr: nir.Local) = rawPtrBases.get(ptr).foreach(rawPtrBases(n) = _)
      op match {
        case nir.Op.Conv(nir.Conv.Bitcast, nir.Type.Ptr, obj) if isRef(obj) =>
          rawPtrBases(n) = obj
        // The address as an integer, as the intptr atomics may take it
        case nir.Op.Conv(nir.Conv.Ptrtoint, _, obj) if isRef(obj) =>
          rawPtrBases(n) = obj
        case nir.Op.Conv(nir.Conv.Ptrtoint, _, nir.Val.Local(ptr, _)) =>
          inheritBase(ptr)
        case nir.Op.Field(obj, _) =>
          rawPtrBases(n) = obj
        case _: nir.Op.Stackalloc | _: nir.Op.Var =>
          stackSlots += n
        case nir.Op.Elem(_, nir.Val.Local(ptr, _), _) =>
          inheritBase(ptr)
          if (stackSlots.contains(ptr)) stackSlots += n
        case nir.Op.Copy(nir.Val.Local(ptr, _)) =>
          inheritBase(ptr)
          if (stackSlots.contains(ptr)) stackSlots += n
        case _ => ()
      }
    }

    /** Write barrier for a possible reference (see isReferenceStore) stored through the raw pointer `ptr`. */
    private def genRawStoreWriteBarrier(buf: nir.InstructionBuilder, ptr: nir.Val)(implicit
        srcPosition: nir.SourcePosition,
        scopeId: nir.ScopeId
    ): Unit = ptr match {
      case nir.Val.Local(id, _) if stackSlots.contains(id)  => ()
      case nir.Val.Local(id, _) if rawPtrBases.contains(id) =>
        val obj = rawPtrBases(id)
        if (!isYoung(obj)) genWriteBarrier(buf, genVal(buf, obj), Some(genVal(buf, ptr)))
      case _ =>
        genSlotWriteBarrier(buf, genVal(buf, ptr))
    }

    /** Remembers the object containing `slot` before a reference is stored through it, when the object itself is not known. */
    private def genSlotWriteBarrier(buf: nir.InstructionBuilder, slot: nir.Val)(implicit
        srcPosition: nir.SourcePosition,
        scopeId: nir.ScopeId
    ): Unit = {
      import buf._
      val doneL = fresh()
      genHeapRangeCheck(buf, slot, doneL)
      call(GCWriteBarrierSlowSig, GCWriteBarrierSlot, Seq(slot), unwind)
      jump(nir.Next(doneL))
      label(doneL)
    }

    /** Continues in a new block when `ptr` lies in the reserved heap range, jumping to `outsideL` otherwise. Returns the offset of `ptr` from the heap start.
     *  The unsigned comparison excludes statics, zone allocations and stack memory with a single branch.
     */
    private def genHeapRangeCheck(buf: nir.InstructionBuilder, ptr: nir.Val, outsideL: nir.Local)(implicit
        srcPosition: nir.SourcePosition,
        scopeId: nir.ScopeId
    ): nir.Val = {
      import buf._
      val sizeTy = nir.Type.Size
      val insideL = fresh()
      val addr = conv(nir.Conv.Ptrtoint, sizeTy, ptr, unwind)
      val heapStart = load(nir.Type.Ptr, GCBarrierHeapStart, unwind)
      val heapStartAddr = conv(nir.Conv.Ptrtoint, sizeTy, heapStart, unwind)
      val offset = bin(nir.Bin.Isub, sizeTy, addr, heapStartAddr, unwind)
      val heapSize = load(sizeTy, GCBarrierHeapSize, unwind)
      val inHeap = comp(nir.Comp.Ult, sizeTy, offset, heapSize, unwind)
      branch(inHeap, nir.Next(insideL), nir.Next(outsideL))
      label(insideL)
      offset
    }

    /** Whether storing `value` may store a reference to a heap object. A raw pointer computed at run time may be an object cast to one, in this method or, for
     *  a parameter or a loaded value, anywhere else. Constants never are: strings, classes and modules live outside the heap, where nothing is young.
     *
     *  An integer counts only when this method converted it from an object or from a pointer into one. A plain store of an object address that reached the
     *  method as an integer is not seen, and needs GC.writeBarrier: checking every integer store through a pointer would slow down all native memory access.
     */
    private def isReferenceStore(ty: nir.Type, value: nir.Val): Boolean =
      platform.useGCWriteBarrier && (value match {
        case nir.Val.Local(id, _) =>
          ty match {
            case _: nir.Type.RefKind | nir.Type.Ptr => true
            case _                                  => rawPtrBases.contains(id)
          }
        case _ => false
      })

    /** The memory order of a non-volatile field or array element access.
     *
     *  References stay `unordered`: a racy read must return a reference that was written, or the GC could see a pointer that never existed. Primitives are
     *  plain, so LLVM can vectorize them. As in C, a racy read of a primitive has no guarantee about its value; the JMM promises one of the written values.
     */
    private def heapAccessOrder(ty: nir.Type): Option[nir.MemoryOrder] =
      ty match {
        case _: nir.Type.RefKind => Some(nir.MemoryOrder.Unordered)
        case _                   => None
      }

    def genFieldOp(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        op: nir.Op
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId) = {
      val nir.Op.Field(obj, name) = op: @unchecked
      val elem = genFieldElemOp(buf, obj, name)
      buf.let(n, nir.Op.Copy(elem), unwind)
    }

    def genLoadOp(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        op: nir.Op.Load
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      op match {
        // Convert synchronized load(bool) into load(byte)
        // LLVM is not providing synchronization on booleans.
        // Booleans of objects are always accessed as bytes.
        case nir.Op.Load(nir.Type.Bool, ptr, memoryOrder, access) if memoryOrder.isDefined || access != nir.MemoryAccess.Raw =>
          val valueAsByte = fresh()
          genLoadOp(
            buf,
            valueAsByte,
            nir.Op.Load(nir.Type.Byte, ptr, memoryOrder, access)
          )
          genConvOp(
            buf,
            n,
            nir.Op.Conv(
              nir.Conv.Trunc,
              nir.Type.Bool,
              nir.Val.Local(valueAsByte, nir.Type.Byte)
            )
          )

        case nir.Op.Load(ty, ptr, memoryOrder, access) =>
          buf.let(
            n,
            nir.Op.Load(ty, genVal(buf, ptr), memoryOrder, access),
            unwind
          )
      }
    }

    def genStoreOp(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        op: nir.Op.Store
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      op match {
        // Convert synchronized store(bool) into store(byte)
        // LLVM is not providing synchronization on booleans.
        // Booleans of objects are always accessed as bytes.
        case nir.Op.Store(nir.Type.Bool, ptr, value, memoryOrder, access) if memoryOrder.isDefined || access != nir.MemoryAccess.Raw =>
          val valueAsByte = fresh()
          genConvOp(
            buf,
            valueAsByte,
            nir.Op.Conv(nir.Conv.Zext, nir.Type.Byte, value)
          )
          genStoreOp(
            buf,
            n,
            nir.Op.Store(
              nir.Type.Byte,
              ptr,
              nir.Val.Local(valueAsByte, nir.Type.Byte),
              memoryOrder,
              access
            )
          )

        case nir.Op.Store(ty, ptr, value, memoryOrder, access) =>
          buf.let(
            n,
            nir.Op.Store(ty, genVal(buf, ptr), genVal(buf, value), memoryOrder, access),
            unwind
          )
      }
    }

    def genCompOp(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        op: nir.Op.Comp
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      val nir.Op.Comp(comp, ty, l, r) = op
      val left = genVal(buf, l)
      val right = genVal(buf, r)
      buf.let(n, nir.Op.Comp(comp, ty, left, right), unwind)
    }

    private def shouldGenerateStackOverflowChecks(defn: nir.Defn.Define): Boolean = {
      if (!defn.name.sig.isMethod) false
      else {
        val owner = defn.name.top
        val ownerName = defn.name.top.id
        // Ignore list for methods that are performance critical
        val shouldSkip =
          owner == nir.Rt.Object.name ||
            owner == nir.Rt.String.name ||
            ownerName.startsWith("scala.scalanative.runtime.package") ||
            ownerName.startsWith("scala.scalanative.runtime.monitor.") ||
            ownerName.startsWith("scala.scalanative.unsafe.") ||
            ownerName.startsWith("java.lang.") && {
              ownerName == "java.lang.StringBuilder" ||
              ownerName == "java.lang.AbstractStringBuilder" ||
              ownerName == "java.lang.System$"
            }
        !shouldSkip && meta.analysis.references.isSelfRecursive(defn.name)
      }
    }

    // Cached function
    private object shouldGenerateGCYieldPoints {
      import scalanative.build.GC._
      private var lastDefn: nir.Defn.Define = _
      private var lastResult: Boolean = false

      private val supportedGC = meta.config.gc match {
        case Immix | Commix => true
        case _              => false
      }
      private val multithreadingEnabled = meta.platform.isMultithreadingEnabled
      private val usesGCYieldPoints = multithreadingEnabled && supportedGC

      def apply(defn: nir.Defn.Define): Boolean = {
        // Bootstrap can reject entry on an OS thread with no mutator or trap
        // page. Its native completion hook also returns the loading thread to
        // unmanaged execution before the generated return.
        if (!usesGCYieldPoints) false
        else if (defn eq lastDefn) lastResult
        else {
          lastDefn = defn
          val nir.Global.Member(_, sig) = defn.name
          lastResult = defn.name match {
            case Extern("ScalaNativeInit" | "main") => false
            case _                                  =>
              // Exclude accessors and generated methods
              def mayContainLoops =
                defn.insts.exists {
                  case nir.Inst.Jump(_: nir.Next.Label) => true
                  case _                                => false
                }
              !sig.isGenerated && (defn.insts.size > 4 || mayContainLoops)
          }
          lastResult
        }
      }
    }
    private def genGCYieldpoint(
        buf: nir.InstructionBuilder,
        genUnwind: Boolean = true
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      if (shouldGenerateGCYieldPoints(currentDefn.get)) {
        // Intrinsic method for LLVM codegen
        buf.call(GCYieldSig, GCYield, Nil, nir.Next.None)
      }
    }

    /* Itable lookup for `trt`, see codegen.ITable. Jumps to `found` with the
     * itable pointer and slot index as arguments, or to `missing`. Probes the
     * slot where the lookup starts inline: most classes store `trt` there.
     * When every class of the program holds `trt` there or in the next slot,
     * the next slot decides: receivers that implement `trt` need no second
     * check. Otherwise a slot holding another trait continues the lookup out
     * of line, in scalanative_itable_find.
     */
    def genItableProbe(buf: nir.InstructionBuilder, rttiPtr: nir.Val, trt: Trait, implemented: Boolean)(found: nir.Local, missing: nir.Local)(implicit
        srcPosition: nir.SourcePosition,
        scopeId: nir.ScopeId
    ): Unit = {
      import buf._
      val traitRtti = rtti(trt).const
      val (mask, itables, start) = genItableStart(buf, rttiPtr, trt)
      val nextL = fresh()

      val entryTrait = genLoadEntryTrait(buf, itables, start)
      val isFound = let(nir.Op.Comp(nir.Comp.Ieq, nir.Type.Ptr, entryTrait, traitRtti), unwind)
      branch(isFound, nir.Next.Label(found, Seq(itables, start)), nir.Next(nextL))

      label(nextL)
      if (meta.maxDisplacement(trt) <= 1) {
        val after = let(nir.Op.Bin(nir.Bin.Iadd, nir.Type.Int, start, one), unwind)
        val next = let(nir.Op.Bin(nir.Bin.And, nir.Type.Int, after, mask), unwind)
        if (implemented) jump(found, Seq(itables, next))
        else {
          val nextTrait = genLoadEntryTrait(buf, itables, next)
          val isNext = let(nir.Op.Comp(nir.Comp.Ieq, nir.Type.Ptr, nextTrait, traitRtti), unwind)
          branch(isNext, nir.Next.Label(found, Seq(itables, next)), nir.Next(missing))
        }
      } else {
        val searchL = fresh()
        val isEmpty = let(nir.Op.Comp(nir.Comp.Ieq, nir.Type.Ptr, entryTrait, nir.Val.Null), unwind)
        branch(isEmpty, nir.Next(missing), nir.Next(searchL))

        label(searchL)
        val pos = call(ItableFindSig, ItableFind, Seq(rttiPtr, traitRtti, start), unwind)
        val isMissing = let(nir.Op.Comp(nir.Comp.Slt, nir.Type.Int, pos, zero), unwind)
        branch(isMissing, nir.Next(missing), nir.Next.Label(found, Seq(itables, pos)))
      }
    }

    // The trait RTTI stored in slot `pos` of `itables`, null for an empty slot
    def genLoadEntryTrait(buf: nir.InstructionBuilder, itables: nir.Val, pos: nir.Val)(implicit
        srcPosition: nir.SourcePosition,
        scopeId: nir.ScopeId
    ): nir.Val = {
      import buf._
      val entryTraitPtr = let(nir.Op.Elem(ITable.layout, itables, Seq(pos, nir.Val.Int(ITable.TraitIdx))), unwind)
      let(nir.Op.Load(nir.Type.Ptr, entryTraitPtr), unwind)
    }

    /* The itable mask, the itable and the slot where the lookup for `trt`
     * starts: (key >>> shift) & mask, with the class's shift and mask. When no
     * class shifts the keys of `trt`, key & mask: a whole-program fact.
     */
    def genItableStart(buf: nir.InstructionBuilder, rttiPtr: nir.Val, trt: Trait)(implicit
        srcPosition: nir.SourcePosition,
        scopeId: nir.ScopeId
    ): (nir.Val, nir.Val, nir.Val) = {
      import buf._
      val maskPtr = let(nir.Op.Elem(ClassRtti.layout, rttiPtr, ClassRttiITableMaskPath), unwind)
      val mask = let(nir.Op.Load(nir.Type.Int, maskPtr), unwind)
      val itablesPtr = let(nir.Op.Elem(ClassRtti.layout, rttiPtr, ClassRttiItablesPath), unwind)
      val itables = let(nir.Op.Load(nir.Type.Ptr, itablesPtr), unwind)
      val key = nir.Val.Int(meta.traitKey(trt))
      val shifted =
        if (meta.neverShifted(trt)) key
        else {
          val shiftPtr = let(nir.Op.Elem(ClassRtti.layout, rttiPtr, ClassRttiITableShiftPath), unwind)
          val shift = let(nir.Op.Load(nir.Type.Int, shiftPtr), unwind)
          let(nir.Op.Bin(nir.Bin.Lshr, nir.Type.Int, key, shift), unwind)
        }
      val start = let(nir.Op.Bin(nir.Bin.And, nir.Type.Int, shifted, mask), unwind)
      (mask, itables, start)
    }

    def genIntrinsicCallOp(
        kind: IntrinsicCall,
        buf: nir.InstructionBuilder,
        n: nir.Local,
        op: nir.Op.Call
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = kind match {
      case IntrinsicCall.MultiplyHigh | IntrinsicCall.UnsignedMultiplyHigh =>
        val isSigned = kind == IntrinsicCall.MultiplyHigh
        val i64to128Conv = if (isSigned) nir.Conv.Sext else nir.Conv.Zext

        val (lhs, rhs) = op.args match {
          case Seq(lhs, rhs)    => (lhs, rhs)
          case Seq(_, lhs, rhs) => (lhs, rhs)
          case _                => unsupported(s"Unexpected signature of Intrinsics.(unsigned)multiplyHigh: $op")
        }
        val l128 = buf.conv(i64to128Conv, nir.Type.Int128, lhs, nir.Next.None)
        val r128 = buf.conv(i64to128Conv, nir.Type.Int128, rhs, nir.Next.None)
        val res128 = buf.bin(nir.Bin.Imul, nir.Type.Int128, l128, r128, nir.Next.None)

        val highBitsShift = if (isSigned) nir.Bin.Ashr else nir.Bin.Lshr
        val high64 = buf.bin(highBitsShift, nir.Type.Int128, res128, nir.Val.Int(64), nir.Next.None)
        buf.let(n, nir.Op.Conv(nir.Conv.Trunc, nir.Type.Long, high64), nir.Next.None)

      case IntrinsicCall.EnumLookup =>
        // if (cls eq classOf[E1]) E1$.values() else if ... else null
        val resty = op.resty
        val cls = genVal(buf, op.args.last)
        val join = fresh()
        meta.linkedEnums.foreach {
          case (enumCls, values) =>
            val matched, next = fresh()
            val enumClsVal = genVal(buf, nir.Val.ClassOf(enumCls))
            val isEnumCls = buf.comp(nir.Comp.Ieq, nir.Rt.Object, cls, enumClsVal, nir.Next.None)
            buf.branch(isEnumCls, nir.Next(matched), nir.Next(next))
            buf.label(matched)
            val module = values.owner.top
            val moduleRef = nir.Type.Ref(module)
            val instance, array = fresh()
            genModuleOp(buf, instance, nir.Op.Module(module))
            genCallOp(
              buf,
              array,
              nir.Op.Call(
                nir.Type.Function(Seq(moduleRef), nir.Type.Array(nir.Type.Ref(enumCls))),
                nir.Val.Global(values, nir.Type.Ptr),
                Seq(nir.Val.Local(instance, moduleRef))
              )
            )
            buf.jump(join, Seq(nir.Val.Local(array, resty)))
            buf.label(next)
        }
        buf.jump(join, Seq(nir.Val.Null))
        buf.label(join, Seq(nir.Val.Local(n, resty)))
    }

    // Extern functions that don't block in strict mode
    object isWellKnownNonBlockingExternFunction extends Function1[nir.Sig, Boolean] {
      var nonBlocking = mutable.HashSet.empty[nir.Sig]
      nonBlocking ++= Seq(
        "scalanative_GC_alloc",
        "scalanative_GC_alloc_small",
        "scalanative_GC_alloc_large",
        "scalanative_GC_alloc_array",
        "memcpy",
        // Arrays.copy: no collection between the write barrier and the copy
        "memmove",
        "errno"
      ).map(nir.Sig.Extern(_).mangled)
      nonBlocking ++= Set(
        GCYieldName.sig,
        memsetName.sig
      )

      def apply(sig: nir.Sig): Boolean = {
        nonBlocking.contains(sig) || {
          sig.unmangled match {
            case nir.Sig.Extern(name) =>
              // The continuation runtime relies on running without
              // safepoints.
              val isNonBlocking =
                name.startsWith("scalanative_atomic_") ||
                  name.startsWith("scalanative_continuation_") ||
                  name.startsWith("llvm.")
              if (isNonBlocking) nonBlocking += sig
              isNonBlocking
            case _ => false
          }
        }
      }
    }
    def shouldSwitchThreadState(name: nir.Global.Member) =
      platform.isMultithreadingEnabled && analysis.infos.get(name).exists { info =>
        val attrs = info.attrs
        attrs.isExtern && {
          config.semanticsConfig.strictExternCallSemantics match {
            case false => attrs.isBlocking
            case _     => !isWellKnownNonBlockingExternFunction(name.sig)
          }
        }
      }

    object shouldCarrierCompensateBlockingExtern {
      private val usesVirtualThreads = platform.isMultithreadingEnabled && {
        analysis.infos.get(RuntimeVirtualThread).exists {
          case info: ScopeInfo => info.implementors.exists(_.allocations > 0)
          case _               => false
        }
      }
      def apply(name: nir.Global.Member) =
        usesVirtualThreads && analysis.infos.get(name).exists { info =>
          val attrs = info.attrs
          attrs.isExtern && attrs.isBlocking
        }
    }

    def genCallOp(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        op: nir.Op.Call
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      val nir.Op.Call(ty, ptr, args) = op
      def genCall() = {
        buf.let(
          n,
          nir.Op.Call(
            ty = ty,
            ptr = genVal(buf, ptr),
            args = args.map(genVal(buf, _))
          ),
          unwind
        )
      }

      def switchThreadState(managed: Boolean) = buf.call(
        GCSetMutatorThreadStateSig,
        GCSetMutatorThreadState,
        Seq(nir.Val.Int(if (managed) 0 else 1)),
        if (unwindHandler.isInitialized) unwind else nir.Next.None
      )

      ptr match {
        case nir.Val.Global(GCWriteBarrier.name, _) =>
          // Returns Unit, so genLet defines the result.
          if (platform.useGCWriteBarrier) genWriteBarrier(buf, genVal(buf, args.head))

        case nir.Val.Global(nir.Global.Member(_, Lower.ObjectRttiName.sig), _) =>
          genGuardRefNotNull(buf, args.head)
          buf.let(n, nir.Op.Copy(genLoadRtti(buf, genVal(buf, args.head))), unwind)

        case nir.Val.Global(nir.Global.Member(_, Lower.ObjectHasRttiName.sig), _) =>
          genGuardRefNotNull(buf, args.head)
          val Seq(obj, clsRtti: nir.Val.Global) = args.map(genVal(buf, _)): @unchecked
          buf.let(n, nir.Op.Copy(genIsExactClass(buf, obj, clsRtti)), unwind)

        case nir.Val.Global(global: nir.Global.Member, _) =>
          if (platform.useGCWriteBarrier) {
            referenceStoringAtomics.get(global.sig).foreach { valueIdx =>
              // Whatever the type of the value: these operations exist to
              // store addresses, and the barrier is cheap next to them.
              if (args(valueIdx).isInstanceOf[nir.Val.Local])
                genRawStoreWriteBarrier(buf, args.head)
              // A failed compare-exchange stores the value it found, which may
              // be a reference, through the pointer to the expected value.
              if (valueIdx == CompareExchangeDesiredIdx)
                genRawStoreWriteBarrier(buf, args(1))
            }
          }
          // Notify GC about entering blocking external call
          def maybeSwitchThreadState(body: => Unit): Unit = {
            if (shouldSwitchThreadState(global)) {
              switchThreadState(managed = false)
              body
              genGCYieldpoint(buf, genUnwind = false)
              switchThreadState(managed = true)
            } else body
          }

          // Notify VT carrier thread scheduler about entering blocking external call
          def maybeCarrierCompensateBlockingExtern(body: => Unit): Unit = {
            if (shouldCarrierCompensateBlockingExtern(global)) {
              val unwindForPrep =
                if (unwindHandler.isInitialized) unwind
                else nir.Next.None
              // Module methods take the (unused) receiver first.
              val attemptedVal = buf.let(nir.Op.Call(Lower.RuntimeBlockerBeginTy, Lower.RuntimeBlockerBegin, Seq(nir.Val.Null)), unwindForPrep)
              body
              buf.call(Lower.RuntimeBlockerEndTy, Lower.RuntimeBlockerEnd, Seq(nir.Val.Null, attemptedVal), nir.Next.None)
            } else body
          }

          maybeCarrierCompensateBlockingExtern {
            maybeSwitchThreadState {
              genCall()
            }
          }

        case _ => genCall()
      }
    }

    def genMethodOp(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        op: nir.Op.Method
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      import buf._
      op match {
        case IntrinsicCall(intrinsic) =>
          // Don't emit if that's intrinsic call
          // Reachable only in non-optimzied builds
          // Would be handled handling next nir.Op.Call instruction
          return intrinsicMethods.get.update(n, intrinsic)
        case _ => ()
      }
      val nir.Op.Method(v, sig) = op
      val obj = genVal(buf, v)

      def genClassVirtualLookup(cls: Class): Unit = {
        val vindex = vtable(cls).index(sig)
        assert(
          vindex != -1,
          s"The virtual table of ${cls.name} does not contain $sig"
        )

        val typeptr = genLoadRtti(buf, obj)
        val methptrptr = let(
          nir.Op.Elem(
            rtti(cls).struct,
            typeptr,
            ClassRttiVtablePath :+ nir.Val.Int(vindex)
          ),
          unwind
        )

        let(n, nir.Op.Load(nir.Type.Ptr, methptrptr), unwind)
      }

      def genTraitVirtualLookup(trt: Trait): Unit = {
        val methodIdx = nir.Val.Int(
          trt.methods
            .indexOf(sig)
            .ensuring(_ >= 0, s"Not found ${sig.show} entry in ${trt.name.id} methods")
        )
        val rttiPtr = genLoadRtti(buf, obj)

        def genLoadMethod(itables: nir.Val, pos: nir.Val): nir.Val = {
          val methodsPtr = let(nir.Op.Elem(ITable.layout, itables, Seq(pos, nir.Val.Int(ITable.MethodsIdx))), unwind)
          val methods = let(nir.Op.Load(nir.Type.Ptr, methodsPtr), unwind)
          val methodPtr = let(nir.Op.Elem(nir.Type.Ptr, methods, Seq(methodIdx)), unwind)
          let(nir.Op.Load(nir.Type.Ptr, methodPtr), unwind)
        }

        // Every class of the program stores `trt` in the slot where its
        // lookup starts, a single probe finds it
        if (meta.alwaysAtHomeSlot(trt)) {
          val (_, itables, pos) = genItableStart(buf, rttiPtr, trt)
          let(n, nir.Op.Copy(genLoadMethod(itables, pos)), unwind)
        } else {
          val foundL, missingL, merge = fresh()
          genItableProbe(buf, rttiPtr, trt, implemented = true)(found = foundL, missing = missingL)

          val itables = nir.Val.Local(fresh(), nir.Type.Ptr)
          val pos = nir.Val.Local(fresh(), nir.Type.Int)
          label(foundL, Seq(itables, pos))
          jump(merge, Seq(genLoadMethod(itables, pos)))

          // Unreachable for well-typed code: the receiver implements the trait
          label(missingL)
          jump(merge, Seq(nir.Val.Null))

          label(merge, Seq(nir.Val.Local(n, nir.Type.Ptr)))
        }
      }

      def genMethodLookup(scope: ScopeInfo): Unit = {
        meta.analysis.targets(scope, sig).toSeq match {
          case Seq() =>
            // logger.warn(s"Unable to call ${sig.show} on instance of ${scope.name.id} in ${srcPosition.show}. It would result in NullPointerException at runtime")
            let(n, nir.Op.Copy(nir.Val.Null), unwind)
          case Seq(impl) =>
            let(n, nir.Op.Copy(nir.Val.Global(impl, nir.Type.Ptr)), unwind)
          case _ =>
            obj.ty match {
              case ClassRef(cls) =>
                genClassVirtualLookup(cls)
              case TraitRef(_) if Object.calls.contains(sig) =>
                genClassVirtualLookup(Object)
              case TraitRef(trt) =>
                genTraitVirtualLookup(trt)
              case _ => util.unreachable
            }
        }
      }

      def genStaticMethod(cls: Class): Unit = {
        val method = cls
          .resolve(sig)
          .getOrElse {
            unsupported(
              s"Did not find the signature of method $sig in ${cls.name}"
            )
          }
        let(n, nir.Op.Copy(nir.Val.Global(method, nir.Type.Ptr)), unwind)
      }

      def staticMethodIn(cls: Class): Boolean =
        !sig.isVirtual || !cls.calls.contains(sig)

      // We check type of original value, because it may change inside `genVal` transformation
      // Eg. nir.Val.String is transformed to Const(StructValue) which changes type from Ref to Ptr
      v.ty match {
        // Method call with `null` ref argument might be inlined, in such case materialization of local value in Eval would
        // result with nir.Val.Null. We're directly throwing NPE which normally would be handled in slow path of `genGuardNotNull`
        case nir.Type.Null =>
          let(
            n,
            nir.Op
              .Call(throwNullPointerTy, throwNullPointerVal, Seq(nir.Val.Null)),
            unwind
          )
          buf.unreachable(nir.Next.None)

        case ClassRef(cls) if staticMethodIn(cls) =>
          genStaticMethod(cls)

        case ScopeRef(scope) =>
          genGuardNotNull(buf, obj)
          genMethodLookup(scope)

        case _ => util.unreachable
      }
    }

    def genDynmethodOp(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        op: nir.Op.Dynmethod
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      import buf._

      val nir.Op.Dynmethod(v, sig) = op
      val obj = genVal(buf, v)

      def throwIfNull(value: nir.Val) = {
        val notNullL = fresh()
        val noSuchMethodL =
          noSuchMethodSlowPath.getOrElseUpdate(unwindHandler, fresh())

        val condNull =
          comp(nir.Comp.Ine, nir.Type.Ptr, value, nir.Val.Null, unwind)
        branch(
          condNull,
          nir.Next(notNullL),
          nir.Next.Label(noSuchMethodL, Seq(nir.Val.String(sig.mangle)))
        )
        label(notNullL)
      }

      def genReflectiveLookup(): nir.Val = {
        // The program's reflective proxy table, see ReflectiveProxyTable
        val typeptr = genLoadRtti(buf, obj)
        val proxy = call(
          dyndispatchSig,
          dyndispatch,
          Seq(typeptr, nir.Val.Int(StableHash.dynsigKey(sig))),
          unwind
        )
        // The class has no proxy for the signature
        throwIfNull(proxy)
        let(n, nir.Op.Copy(proxy), unwind)
      }

      genGuardNotNull(buf, obj)
      genReflectiveLookup()
    }

    def genIsOp(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        op: nir.Op.Is
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      import buf._

      op match {
        case nir.Op.Is(_, nir.Val.Null | nir.Val.Zero(_)) =>
          let(n, nir.Op.Copy(nir.Val.False), unwind)

        case nir.Op.Is(ty, v) =>
          val obj = genVal(buf, v)
          val isNullL, checkL, resultL = fresh()

          // check if obj is null
          val isNull = let(
            nir.Op.Comp(nir.Comp.Ieq, nir.Type.Ptr, obj, nir.Val.Null),
            unwind
          )
          branch(isNull, nir.Next(isNullL), nir.Next(checkL))

          // in case it's null, result is always false
          label(isNullL)
          jump(resultL, Seq(nir.Val.False))

          // otherwise, do an actual instance check
          label(checkL)
          val isInstanceOf = genIsOp(buf, ty, obj)
          jump(resultL, Seq(isInstanceOf))

          // merge the result of two branches
          label(resultL, Seq(nir.Val.Local(n, op.resty)))
      }
    }

    def genIsOp(
        buf: nir.InstructionBuilder,
        ty: nir.Type,
        v: nir.Val,
        isCast: Boolean = false
    )(implicit
        srcPosition: nir.SourcePosition,
        scopeId: nir.ScopeId
    ): nir.Val = {
      import buf._
      val obj = genVal(buf, v)
      ty match {
        case nir.Type.Array(elem, _) if Sub.isStrictArrayTest(ty) && (!isCast || config.semanticsConfig.strictArrayCasts) =>
          genArrayIsOp(buf, nir.Type.canonicalArrayElement(elem), genLoadRtti(buf, obj), isCast)
        case ClassRef(cls) if cls.isLeaf =>
          genIsExactClass(buf, obj, rtti(cls).const)
        case _ =>
          genClassIs(buf, ty, genLoadRtti(buf, obj))
      }
    }

    private def genClassIs(
        buf: nir.InstructionBuilder,
        ty: nir.Type,
        typeptr: nir.Val
    )(implicit
        srcPosition: nir.SourcePosition,
        scopeId: nir.ScopeId
    ): nir.Val = {
      import buf._
      ty match {
        case ClassRef(cls) if cls.isLeaf =>
          let(nir.Op.Comp(nir.Comp.Ieq, nir.Type.Ptr, typeptr, rtti(cls).const), unwind)

        case ClassRef(cls) =>
          // In the lineage of an instance of `cls`, `cls` is at index superclassCount(cls)
          val superclassCount = meta.superclassCount(cls)
          if (superclassCount < CommonMemoryLayouts.LineageSize) {
            val ancestorPtr = let(
              nir.Op.Elem(ClassRtti.layout, typeptr, Seq(zero, nir.Val.Int(ClassRtti.LineageIdx), nir.Val.Int(superclassCount))),
              unwind
            )
            val ancestor = let(nir.Op.Load(nir.Type.Ptr, ancestorPtr), unwind)
            let(nir.Op.Comp(nir.Comp.Ieq, nir.Type.Ptr, ancestor, rtti(cls).const), unwind)
          } else {
            // Beyond the first chunk of the lineage: the last slot of each
            // chunk points to the next one, null for classes without more
            // superclasses
            val size = CommonMemoryLayouts.LineageSize
            val resultL = fresh()
            val linkPtr = let(
              nir.Op.Elem(ClassRtti.layout, typeptr, Seq(zero, nir.Val.Int(ClassRtti.LineageIdx), nir.Val.Int(size))),
              unwind
            )
            val first = let(nir.Op.Load(nir.Type.Ptr, linkPtr), unwind)
            val chunk = (1 to superclassCount / size).foldLeft(first) { (chunk, level) =>
              val presentL = fresh()
              val isLast = let(nir.Op.Comp(nir.Comp.Ieq, nir.Type.Ptr, chunk, nir.Val.Null), unwind)
              branch(isLast, nir.Next.Label(resultL, Seq(nir.Val.False)), nir.Next(presentL))
              label(presentL)
              if (level == superclassCount / size) chunk
              else {
                val nextPtr = let(nir.Op.Elem(nir.Type.Ptr, chunk, Seq(nir.Val.Int(size))), unwind)
                let(nir.Op.Load(nir.Type.Ptr, nextPtr), unwind)
              }
            }
            val ancestorPtr = let(nir.Op.Elem(nir.Type.Ptr, chunk, Seq(nir.Val.Int(superclassCount % size))), unwind)
            val ancestor = let(nir.Op.Load(nir.Type.Ptr, ancestorPtr), unwind)
            val isClass = let(nir.Op.Comp(nir.Comp.Ieq, nir.Type.Ptr, ancestor, rtti(cls).const), unwind)
            jump(resultL, Seq(isClass))

            val result = nir.Val.Local(fresh(), nir.Type.Bool)
            label(resultL, Seq(result))
            result
          }

        case TraitRef(trt) if meta.alwaysAtHomeSlot(trt) =>
          // A class implementing `trt` holds it in the slot where its lookup
          // starts, any other trait there means the class does not implement it
          val (_, itables, pos) = genItableStart(buf, typeptr, trt)
          val entryTrait = genLoadEntryTrait(buf, itables, pos)
          let(nir.Op.Comp(nir.Comp.Ieq, nir.Type.Ptr, entryTrait, rtti(trt).const), unwind)

        case TraitRef(trt) =>
          val foundL, missingL, resultL = fresh()
          genItableProbe(buf, typeptr, trt, implemented = false)(found = foundL, missing = missingL)

          label(foundL, Seq(nir.Val.Local(fresh(), nir.Type.Ptr), nir.Val.Local(fresh(), nir.Type.Int)))
          jump(resultL, Seq(nir.Val.True))

          label(missingL)
          jump(resultL, Seq(nir.Val.False))

          val result = nir.Val.Local(fresh(), nir.Type.Bool)
          label(resultL, Seq(result))
          result

        case _ =>
          util.unsupported(s"is[$ty] $typeptr")
      }
    }

    // No other array type is a subtype of arrays of `elem`
    private def isExactArrayElement(elem: nir.Type): Boolean = elem match {
      case nir.Rt.Object            => false
      case nir.Type.Array(inner, _) => isExactArrayElement(inner)
      case ClassRef(cls)            => cls.subclasses.isEmpty
      case _: nir.Type.Ref          => false // traits
      case _                        => true // primitives
    }

    private def isTraitLikeElement(elem: nir.Type): Boolean = elem match {
      case nir.Type.Array(inner, _) => isTraitLikeElement(inner)
      case TraitRef(_)              => true
      case _                        => false
    }

    /* Casts rarely fail: a failed inline test always calls the runtime, to keep
     * the inline code short.
     */
    private def genArrayIsOp(buf: nir.InstructionBuilder, elemTy: nir.Type, typeptr: nir.Val, isCast: Boolean)(implicit
        srcPosition: nir.SourcePosition,
        scopeId: nir.ScopeId
    ): nir.Val = {
      import buf._
      val targetName = nir.Type.arrayClassName(elemTy)
      val target = rtti(analysis.infos(targetName)).const
      if (isExactArrayElement(elemTy))
        let(nir.Op.Comp(nir.Comp.Ieq, nir.Type.Ptr, typeptr, target), unwind)
      else {
        // A lineage test against the array class, or an itable test against
        // the marker of arrays of a trait
        val testTy = nir.Type.Ref(
          if (isTraitLikeElement(elemTy)) nir.Type.markerOfArrayClass(targetName)
          else targetName
        )
        val slowL, runtimeL, callL, resultL = fresh()
        val isSubtype = genClassIs(buf, testTy, typeptr)
        branch(isSubtype, nir.Next.Label(resultL, Seq(nir.Val.True)), nir.Next(if (isCast) callL else slowL))

        // Only a class created at runtime needs the runtime check. It has the
        // lineage of ObjectArray, but is not ObjectArray.
        if (!isCast) {
          label(slowL)
          val isArray = genClassIs(buf, nir.Rt.ObjectArray, typeptr)
          branch(isArray, nir.Next(runtimeL), nir.Next.Label(resultL, Seq(nir.Val.False)))

          label(runtimeL)
          val objectArrayClass = analysis.infos(nir.Rt.ObjectArray.name).asInstanceOf[Class]
          val nextIdx = nir.Val.Int(meta.superclassCount(objectArrayClass) + 1)
          val nextPtr =
            elem(ClassRtti.layout, typeptr, Seq(zero, nir.Val.Int(ClassRtti.LineageIdx), nextIdx), unwind)
          val next = let(nir.Op.Load(nir.Type.Ptr, nextPtr), unwind)
          val isLast = let(nir.Op.Comp(nir.Comp.Ieq, nir.Type.Ptr, next, nir.Val.Null), unwind)
          val isCopy = let(nir.Op.Comp(nir.Comp.Ine, nir.Type.Ptr, typeptr, rtti(objectArrayClass).const), unwind)
          val isRuntimeClass = let(nir.Op.Bin(nir.Bin.And, nir.Type.Bool, isLast, isCopy), unwind)
          branch(isRuntimeClass, nir.Next(callL), nir.Next.Label(resultL, Seq(nir.Val.False)))
        }

        label(callL)
        val isSubclass =
          call(isAssignableFromSig, nir.Val.Global(isAssignableFrom, nir.Type.Ptr), Seq(target, typeptr), unwind)
        jump(resultL, Seq(isSubclass))

        val result = nir.Val.Local(fresh(), nir.Type.Bool)
        label(resultL, Seq(result))
        result
      }
    }

    def genAsOp(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        op: nir.Op.As
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      import buf._

      op match {
        case nir.Op.As(ty: nir.Type.RefKind, v) if v.ty == nir.Type.Null =>
          let(n, nir.Op.Copy(nir.Val.Null), unwind)

        case nir.Op.As(ty: nir.Type.RefKind, obj) if obj.ty.isInstanceOf[nir.Type.RefKind] =>
          val v = genVal(buf, obj)
          val checkIfIsInstanceOfL, castL = fresh()

          val isNull = comp(nir.Comp.Ieq, v.ty, v, nir.Val.Null, unwind)
          branch(isNull, nir.Next(castL), nir.Next(checkIfIsInstanceOfL))

          label(checkIfIsInstanceOfL)
          genCastCheck(buf, ty, v, castL)

          label(castL)
          let(n, copyOrNamedValue(n, ty, v), unwind)

        case nir.Op.As(to, v) =>
          util.unsupported(s"can't cast from ${v.ty} to $to")
      }
    }

    def genSizeOfOp(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        op: nir.Op.SizeOf
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      val size = op.ty match {
        case ClassRef(cls) if op.ty != nir.Type.Unit =>
          if (!cls.allocated) {
            val nir.Global.Top(clsName) = cls.name
            logger.warn(
              s"Referencing size of non allocated type ${clsName} in ${srcPosition.show}"
            )
          }
          meta.layout(cls).size
        case _ => MemoryLayout.sizeOf(op.ty)
      }
      buf.let(n, nir.Op.Copy(nir.Val.Size(size)), unwind)
    }

    def genAlignmentOfOp(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        op: nir.Op.AlignmentOf
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      val alignment = MemoryLayout.alignmentOf(op.ty)
      buf.let(n, nir.Op.Copy(nir.Val.Size(alignment)), unwind)
    }

    def genClassallocOp(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        op: nir.Op.Classalloc
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      val nir.Op.Classalloc(ClassRef(cls), v) = op: @unchecked
      val zone = v.map(genVal(buf, _))

      val size = meta.layout(cls).size
      assert(size == size.toInt)

      zone match {
        case Some(zone) =>
          val safeZoneAllocImplMethod = nir.Val.Local(fresh(), nir.Type.Ptr)
          genMethodOp(
            buf,
            safeZoneAllocImplMethod.id,
            nir.Op.Method(zone, safeZoneAllocImpl.sig)
          )
          buf.let(
            n,
            nir.Op.Call(
              safeZoneAllocImplSig,
              safeZoneAllocImplMethod,
              Seq(zone, rtti(cls).const, nir.Val.Size(size.toInt))
            ),
            unwind
          )
        case None =>
          val allocMethod =
            if (size < LARGE_OBJECT_MIN_SIZE) alloc else largeAlloc
          val call = nir.Op.Call(
            allocSig(cls.ty),
            allocMethod,
            Seq(rtti(cls).const, nir.Val.Size(size.toInt))
          )
          if (!inlinesAllocation) buf.let(n, call, unwind)
          else
            AllocationFastPath.genAlloc(buf, fresh, n, cls.ty, nir.Val.Size(size), call, unwind)(
              genStoreHeader(buf, _, cls)
            )
      }
    }

    /** Writes the class of a zeroed object, the lock word stays zero. */
    private def genStoreHeader(buf: nir.InstructionBuilder, obj: nir.Val, cls: Class)(implicit
        srcPosition: nir.SourcePosition,
        scopeId: nir.ScopeId
    ): Unit = {
      val clsRtti = rtti(cls).const
      if (!meta.usesCompactClassRefs || meta.classBase.offsetOf(clsRtti.name).isDefined)
        buf.store(meta.headerWordType, obj, meta.staticHeaderWord(cls), none)
      else {
        val rttiAddress = buf.conv(nir.Conv.Ptrtoint, nir.Type.Long, clsRtti, none)
        val baseAddress = buf.conv(nir.Conv.Ptrtoint, nir.Type.Long, ClassReference.Base, none)
        val offset = buf.bin(nir.Bin.Isub, nir.Type.Long, rttiAddress, baseAddress, none)
        val reference = buf.elem(nir.Type.Byte, obj, Seq(nir.Val.Long(ClassReference.ReferenceOffset)), none)
        buf.store(nir.Type.Int, reference, buf.conv(nir.Conv.Trunc, nir.Type.Int, offset, none), none)
      }
    }

    private var lambdaStackSlots = nir.LocalMap.unallocated[nir.Val.Local]

    def genLambdaOp(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        op: nir.Op.Lambda
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      val nir.Op.Lambda(desc, impl, captures) = op
      val cls = meta.lambdaClass(desc, impl.name)
      def initFields(obj: nir.Val.Local): Unit = {
        if (linker.LambdaClasses.usesImplField(cls))
          genFieldstoreOp(buf, fresh(), nir.Op.Fieldstore(nir.Type.Ptr, obj, desc.implField, impl))
        val tys = desc.captureTypes.iterator
        val flds = desc.captureFields.iterator
        val values = captures.iterator
        while (values.hasNext)
          genFieldstoreOp(buf, fresh(), nir.Op.Fieldstore(tys.next(), obj, flds.next(), values.next()))
      }
      def heapAlloc(result: nir.Local): Unit = {
        genClassallocOp(buf, result, nir.Op.Classalloc(cls.name, None))
        initFields(nir.Val.Local(result, cls.ty))
        // Publish the implementation pointer, captures follow final fields semantics
        if (meta.platform.isMultithreadingEnabled &&
            (linker.LambdaClasses.usesImplField(cls) || config.semanticsConfig.finalFields.isStrict))
          buf.fence(nir.MemoryOrder.Release)
      }
      // Header and fields are reinitialized, the previous lambda in the slot is dead
      def stackAlloc(slot: nir.Val.Local, result: nir.Local): Unit = {
        buf.let(nir.Op.Store(meta.headerWordType, slot, meta.staticHeaderWord(cls)), unwind)
        if (meta.usesLockWords) {
          val path = Seq(zero, nir.Val.Int(meta.layouts.Object.ObjectHeaderIdx), nir.Val.Int(meta.layouts.ObjectHeader.LockWordIdx))
          val lockWord = buf.let(nir.Op.Elem(meta.layout(cls).struct, slot, path), unwind)
          buf.let(nir.Op.Store(nir.Type.Ptr, lockWord, nir.Val.Null), unwind)
        }
        genConvOp(buf, result, nir.Op.Conv(nir.Conv.Bitcast, cls.ty, slot))
        initFields(nir.Val.Local(result, cls.ty))
      }
      val slot = if (lambdaStackSlots.isAllocated) lambdaStackSlots.getOrNull(n) else null
      if (slot != null) {
        if (!meta.analysis.usesMultiShotContinuations) stackAlloc(slot, n)
        else {
          // Multi-shot continuations relocate frames, allocate on the heap there
          val inBoundary = buf.call(ContinuationInBoundarySig, ContinuationInBoundary, Nil, unwind)
          val isInBoundary = buf.comp(nir.Comp.Ine, nir.Type.Int, inBoundary, zero, unwind)
          val heapL, stackL, mergeL, heapObj, stackObj = fresh()
          buf.branch(isInBoundary, nir.Next(heapL), nir.Next(stackL))
          buf.label(heapL)
          heapAlloc(heapObj)
          buf.jump(nir.Next.Label(mergeL, Seq(nir.Val.Local(heapObj, cls.ty))))
          buf.label(stackL)
          stackAlloc(slot, stackObj)
          buf.jump(nir.Next.Label(mergeL, Seq(nir.Val.Local(stackObj, cls.ty))))
          buf.label(mergeL, Seq(nir.Val.Local(n, cls.ty)))
        }
      } else
        impl.name match {
          case implName: nir.Global.Member if captures.isEmpty && meta.hasConstantInstance(implName, desc) =>
            // Statically allocated instance, see Generate.genLambdaInstances
            val instance = nir.LambdaDescriptor.constantInstance(implName)
            val value = nir.Val.Global(instance, nir.Type.Ptr)
            buf.let(n, copyOrNamedValue(n, cls.ty, value), unwind)
          case _ => heapAlloc(n)
        }
    }

    def genConvOp(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        op: nir.Op.Conv
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      import buf._

      op match {
        // Fptosi is undefined behaviour on LLVM if the resulting
        // value doesn't fit the MIN...MAX range for given integer type.
        // We insert range checks and return MIN_VALUE for floating values
        // that are numerically less than or equal to MIN_VALUE and MAX_VALUE
        // for the ones which are greate or equal to MAX_VALUE. Additionally,
        // NaNs are converted to 0.
        case nir.Op.Conv(nir.Conv.Fptosi, toty, value) =>
          val v = genVal(buf, value)
          val (imin, imax, fmin, fmax) = toty match {
            case nir.Type.Int =>
              val min = java.lang.Integer.MIN_VALUE
              val max = java.lang.Integer.MAX_VALUE
              v.ty match {
                case nir.Type.Float =>
                  (
                    nir.Val.Int(min),
                    nir.Val.Int(max),
                    nir.Val.Float(min.toFloat),
                    nir.Val.Float(max.toFloat)
                  )
                case nir.Type.Double =>
                  (
                    nir.Val.Int(min),
                    nir.Val.Int(max),
                    nir.Val.Double(min.toDouble),
                    nir.Val.Double(max.toDouble)
                  )
                case _ =>
                  util.unreachable
              }
            case nir.Type.Long =>
              val min = java.lang.Long.MIN_VALUE
              val max = java.lang.Long.MAX_VALUE
              v.ty match {
                case nir.Type.Float =>
                  (
                    nir.Val.Long(min),
                    nir.Val.Long(max),
                    nir.Val.Float(min.toFloat),
                    nir.Val.Float(max.toFloat)
                  )
                case nir.Type.Double =>
                  (
                    nir.Val.Long(min),
                    nir.Val.Long(max),
                    nir.Val.Double(min.toDouble),
                    nir.Val.Double(max.toDouble)
                  )
                case _ =>
                  util.unreachable
              }
            case _ =>
              util.unreachable
          }

          val isNaNL, checkLessThanMinL, lessThanMinL, checkLargerThanMaxL, largerThanMaxL, inBoundsL, resultL = fresh()

          val isNaN = comp(nir.Comp.Fne, v.ty, v, v, unwind)
          branch(isNaN, nir.Next(isNaNL), nir.Next(checkLessThanMinL))

          label(isNaNL)
          jump(resultL, Seq(nir.Val.Zero(op.resty)))

          label(checkLessThanMinL)
          val isLessThanMin = comp(nir.Comp.Fle, v.ty, v, fmin, unwind)
          branch(
            isLessThanMin,
            nir.Next(lessThanMinL),
            nir.Next(checkLargerThanMaxL)
          )

          label(lessThanMinL)
          jump(resultL, Seq(imin))

          label(checkLargerThanMaxL)
          val isLargerThanMax = comp(nir.Comp.Fge, v.ty, v, fmax, unwind)
          branch(isLargerThanMax, nir.Next(largerThanMaxL), nir.Next(inBoundsL))

          label(largerThanMaxL)
          jump(resultL, Seq(imax))

          label(inBoundsL)
          val inBoundsResult = let(op, unwind)
          jump(resultL, Seq(inBoundsResult))

          label(resultL, Seq(nir.Val.Local(n, op.resty)))

        // Remove redundant `bitcast ptr %x to ptr`
        case nir.Op.Conv(nir.Conv.Bitcast, toty, value) if isPtrInLLVM(toty) && isPtrInLLVM(value.ty) =>
          let(n, nir.Op.Copy(genVal(buf, value)), unwind)

        case nir.Op.Conv(conv, ty, value) =>
          let(n, nir.Op.Conv(conv, ty, genVal(buf, value)), unwind)
      }
    }

    private def isPtrInLLVM(ty: nir.Type): Boolean = ty match {
      case nir.Type.Unit                                         => false
      case _: nir.Type.RefKind | nir.Type.Ptr | nir.Type.Nothing => true
      case _                                                     => false
    }

    def genBinOp(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        op: nir.Op.Bin
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      import buf._

      // LLVM's division by zero is undefined behaviour. We guard
      // the case when the divisor is zero and fail gracefully
      // by throwing an arithmetic exception.
      def checkDivisionByZero(op: nir.Op.Bin): Unit = {
        val nir.Op.Bin(bin, ty: nir.Type.I, dividend, divisor) = op: @unchecked

        val thenL, elseL = fresh()

        val succL = fresh()
        val failL =
          divisionByZeroSlowPath.getOrElseUpdate(unwindHandler, fresh())

        val isZero =
          comp(nir.Comp.Ine, ty, divisor, nir.Val.Zero(ty), unwind)
        branch(isZero, nir.Next(succL), nir.Next(failL))

        label(succL)
        if (bin == nir.Bin.Srem || bin == nir.Bin.Sdiv) {
          checkDivisionOverflow(op)
        } else {
          let(n, op, unwind)
        }
      }

      // Detects taking remainder for division by -1 and replaces
      // it by division by 1 which can't overflow.
      //
      // We implement '%' (remainder) with LLVM's 'srem' and it
      // can overflow for cases:
      //
      // - Int.MinValue % -1
      // - Long.MinValue % -1
      //
      // E.g. On x86_64 'srem' might get translated to 'idiv'
      // which computes both quotient and remainder at once
      // and quotient can overflow.
      def checkDivisionOverflow(op: nir.Op.Bin): Unit = {
        val nir.Op.Bin(bin, ty: nir.Type.I, dividend, divisor) = op: @unchecked

        val mayOverflowL, noOverflowL, didOverflowL, resultL = fresh()

        val minus1 = ty match {
          case nir.Type.Int =>
            nir.Val.Int(-1)
          case nir.Type.Long =>
            nir.Val.Long(-1L)
          case nir.Type.Size =>
            nir.Val.Size(-1L)
          case _ =>
            util.unreachable
        }

        val minValue = ty match {
          case nir.Type.Int =>
            nir.Val.Int(java.lang.Integer.MIN_VALUE)
          case nir.Type.Long =>
            nir.Val.Long(java.lang.Long.MIN_VALUE)
          case nir.Type.Size =>
            if (platform.is32Bit) nir.Val.Size(java.lang.Integer.MIN_VALUE)
            else nir.Val.Size(java.lang.Long.MIN_VALUE)
          case _ =>
            util.unreachable
        }

        val divisorIsMinus1 =
          let(nir.Op.Comp(nir.Comp.Ieq, ty, divisor, minus1), unwind)
        branch(divisorIsMinus1, nir.Next(mayOverflowL), nir.Next(noOverflowL))

        label(mayOverflowL)
        val dividendIsMinValue =
          let(nir.Op.Comp(nir.Comp.Ieq, ty, dividend, minValue), unwind)
        branch(
          dividendIsMinValue,
          nir.Next(didOverflowL),
          nir.Next(noOverflowL)
        )

        label(didOverflowL)
        val overflowResult = bin match {
          case nir.Bin.Srem =>
            nir.Val.Zero(ty)
          case nir.Bin.Sdiv =>
            minValue
          case _ =>
            util.unreachable
        }
        jump(resultL, Seq(overflowResult))

        label(noOverflowL)
        val noOverflowResult = let(op, unwind)
        jump(resultL, Seq(noOverflowResult))

        label(resultL, Seq(nir.Val.Local(n, ty)))
      }

      // Shifts are undefined if the bits shifted by are >= bits in the type.
      // We mask the right hand side with bits in type - 1 to make it defined.
      def maskShift(op: nir.Op.Bin) = {
        val nir.Op.Bin(_, ty: nir.Type.I, _, r) = op: @unchecked
        val mask = ty match {
          case nir.Type.Int =>
            nir.Val.Int(31)
          case nir.Type.Long =>
            nir.Val.Int(63)
          case _ =>
            util.unreachable
        }
        val masked = bin(nir.Bin.And, ty, r, mask, unwind)
        let(n, op.copy(r = masked), unwind)
      }

      op match {
        case op @ nir.Op.Bin(
              bin @ (nir.Bin.Srem | nir.Bin.Urem | nir.Bin.Sdiv | nir.Bin.Udiv),
              ty: nir.Type.I,
              l,
              r
            ) =>
          checkDivisionByZero(op)

        case op @ nir.Op.Bin(
              bin @ (nir.Bin.Shl | nir.Bin.Lshr | nir.Bin.Ashr),
              ty: nir.Type.I,
              l,
              r
            ) =>
          maskShift(op)

        case op =>
          let(n, op, unwind)
      }
    }

    def genBoxOp(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        op: nir.Op.Box
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      val nir.Op.Box(ty, v) = op
      val from = genVal(buf, v)

      // `new Box(from)` with the constructor inlined
      def allocate(id: nir.Local, cls: Class, field: nir.Global.Member): Unit = {
        genClassallocOp(buf, id, nir.Op.Classalloc(cls.name, None))
        val obj = nir.Val.Local(id, nir.Type.Ref(cls.name, exact = true, nullable = false))
        genFieldstoreOp(buf, fresh(), nir.Op.Fieldstore(from.ty, obj, field, from))
        if (publishesFinalFields(cls)) buf.fence(nir.MemoryOrder.Release)
      }

      def cached(id: nir.Local, cls: Class, cache: BoxCache, index: nir.Val): Unit = {
        val boxes = nir.Val.Global(cache.name, nir.Type.Ptr)
        val box = buf.let(fresh(), nir.Op.Elem(meta.layout(cls).struct, boxes, Seq(index)), unwind)
        buf.let(id, copyOrNamedValue(id, ty, box), unwind)
      }

      (ty, unboxFields.get(ty)) match {
        case (ClassRef(cls), Some(field)) if cls.allocated && isJavaBox(cls.name) =>
          BoxCaches.get(cls.name) match {
            case None        => allocate(n, cls, field)
            case Some(cache) =>
              val (index, indexTy) = from.ty match {
                case ty @ (nir.Type.Int | nir.Type.Long) => (from, ty)
                case nir.Type.Bool | nir.Type.Char       =>
                  (buf.conv(nir.Conv.Zext, nir.Type.Int, from, unwind), nir.Type.Int)
                case _ => (buf.conv(nir.Conv.Sext, nir.Type.Int, from, unwind), nir.Type.Int)
              }
              def const(value: Long) = if (indexTy == nir.Type.Long) nir.Val.Long(value) else nir.Val.Int(value.toInt)
              val offset =
                if (cache.min == 0) index
                else buf.bin(nir.Bin.Isub, indexTy, index, const(cache.min), unwind)
              if (cache.complete) cached(n, cls, cache, offset)
              else {
                val cachedL, allocL, doneL = fresh()
                val inCache, allocated = fresh()
                val isCached = buf.comp(nir.Comp.Ult, indexTy, offset, const(cache.size), unwind)
                buf.branch(isCached, nir.Next(cachedL), nir.Next(allocL))
                buf.label(cachedL)
                cached(inCache, cls, cache, offset)
                buf.jump(doneL, Seq(nir.Val.Local(inCache, ty)))
                buf.label(allocL)
                allocate(allocated, cls, field)
                buf.jump(doneL, Seq(nir.Val.Local(allocated, ty)))
                buf.label(doneL, Seq(nir.Val.Local(n, ty)))
              }
          }
        case _ =>
          val methodName = BoxTo(ty)
          val boxTy = nir.Type.Function(Seq(nir.Type.Ref(methodName.top), nir.Type.unbox(ty)), ty)
          buf.let(n, nir.Op.Call(boxTy, nir.Val.Global(methodName, nir.Type.Ptr), Seq(nir.Val.Null, from)), unwind)
      }
    }

    private lazy val unboxFields: Map[nir.Type, nir.Global.Member] =
      nir.Type.boxClasses.iterator.flatMap { name =>
        val boxed: nir.Type = nir.Type.Ref(name)
        ClassRef.unapply(name).map(_.fields).collect {
          case Seq(field) if field.attrs.isFinal && field.ty == nir.Type.unbox(boxed) =>
            boxed -> field.name
        }
      }.toMap

    // Jumps to `castL` if `v` is an instance of `ty`, throws a ClassCastException otherwise
    private def genCastCheck(buf: nir.InstructionBuilder, ty: nir.Type.RefKind, v: nir.Val, castL: nir.Local)(implicit
        srcPosition: nir.SourcePosition,
        scopeId: nir.ScopeId
    ): Unit = {
      val failL = classCastSlowPath.getOrElseUpdate(unwindHandler, fresh())
      val toTy = rtti(analysis.infos(nir.Type.classOfClassName(ty))).const
      val isInstanceOf = genIsOp(buf, ty, v, isCast = true)
      buf.branch(isInstanceOf, nir.Next(castL), nir.Next.Label(failL, Seq(v, toTy)))
    }

    def genUnboxOp(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        op: nir.Op.Unbox
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      val nir.Op.Unbox(ty, v) = op
      val from = genVal(buf, v)
      val rt = op.resty

      (ty, from.ty, unboxFields.get(ty)) match {
        case (boxed: nir.Type.Ref, ref: nir.Type.RefKind, Some(field)) if ref.className == boxed.name || isJavaBox(boxed.name) =>
          def load(id: nir.Local, obj: nir.Val): Unit = {
            // As in BoxesRunTime.unboxToX: any other object is a ClassCastException
            if (ref.className != boxed.name) {
              val castL = fresh()
              genCastCheck(buf, boxed, obj, castL)
              buf.label(castL)
            }
            genFieldloadOp(buf, id, nir.Op.Fieldload(rt, obj, field))
          }

          if (!ref.isNullable) load(n, from)
          else {
            // Only the field-load edge proves the box non-null. A later use of `from` can still throw.
            val loadL, doneL = fresh()
            val nonNullTy = ref match {
              case ref: nir.Type.Ref => ref.copy(nullable = false)
              case _                 => ref
            }
            val nonNull = nir.Val.Local(fresh(), nonNullTy)
            val raw = nir.Val.Local(fresh(), rt)
            val isNull = buf.comp(nir.Comp.Ieq, ref, from, nir.Val.Null, unwind)
            val zero = nir.Val.Zero(rt).canonicalize
            buf.branch(isNull, nir.Next.Label(doneL, Seq(zero)), nir.Next.Label(loadL, Seq(from)))
            buf.label(loadL, Seq(nonNull))
            load(raw.id, nonNull)
            buf.jump(doneL, Seq(raw))
            buf.label(doneL, Seq(nir.Val.Local(n, rt)))
          }
        case _ =>
          val methodName = UnboxTo(ty)
          val unboxTy = nir.Type.Function(Seq(nir.Type.Ref(methodName.top), ty), rt)
          buf.let(n, nir.Op.Call(unboxTy, nir.Val.Global(methodName, nir.Type.Ptr), Seq(nir.Val.Null, from)), unwind)
      }
    }

    def genModuleOp(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        op: nir.Op.Module
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId) = {
      val nir.Op.Module(name) = op

      meta.analysis.infos(name) match {
        case cls: Class if cls.isConstantModule =>
          val instance = name.member(nir.Sig.Generated("instance"))
          buf.let(
            n,
            copyOrNamedValue(n, nir.Type.Ref(name), nir.Val.Global(instance, nir.Type.Ptr)),
            unwind
          )

        case _ =>
          val loadSig = nir.Type.Function(Seq.empty, nir.Type.Ref(name))
          val load =
            nir.Val.Global(name.member(nir.Sig.Generated("load")), nir.Type.Ptr)

          buf.let(n, nir.Op.Call(loadSig, load, Seq.empty), unwind)
      }
    }

    /** Allocates from the GC without the wrapper of the array class, which is called only for a negative length to throw.
     */
    private def genInlineArrayalloc(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        cls: Class,
        arrayTy: nir.Type.RefKind,
        stride: Long,
        len: nir.Val
    )(throwNegative: => Unit)(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      val (length, bytes) = len match {
        case nir.Val.Int(length) if length >= 0 =>
          (nir.Val.Size(length), nir.Val.Size(ArrayHeader.size + length * stride))
        case _ =>
          val negativeL, lengthL = fresh()
          buf.branch(buf.comp(nir.Comp.Slt, nir.Type.Int, len, zero, none), nir.Next(negativeL), nir.Next(lengthL))
          buf.label(negativeL)
          throwNegative
          buf.unreachable(none)
          buf.label(lengthL)
          val length = buf.conv(nir.Conv.Zext, nir.Type.Size, len, none)
          val data = buf.bin(nir.Bin.Imul, nir.Type.Size, length, nir.Val.Size(stride), none)
          (length, buf.bin(nir.Bin.Iadd, nir.Type.Size, data, nir.Val.Size(ArrayHeader.size), none))
      }
      val gcCall = nir.Op.Call(allocArraySig(arrayTy), allocArray, Seq(rtti(cls).const, length, nir.Val.Size(stride)))
      AllocationFastPath.genAlloc(buf, fresh, n, arrayTy, bytes, gcCall, unwind) { obj =>
        genStoreHeader(buf, obj, cls)
        def header(idx: Int) = buf.elem(ArrayHeader.layout, obj, Seq(zero, nir.Val.Int(idx)), none)
        buf.store(nir.Type.Int, header(ArrayHeader.LengthIdx), len, none)
        buf.store(nir.Type.Int, header(ArrayHeader.StrideIdx), nir.Val.Int(stride.toInt), none)
      }
    }

    def genArrayallocOp(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        op: nir.Op.Arrayalloc
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      val nir.Op.Arrayalloc(ty, v1, v2) = op
      val init = genVal(buf, v1)
      val zone = v2.map(genVal(buf, _))
      if (!nir.Type.hasSyntheticArrayClass(ty)) genUntypedArrayalloc(buf, n, ty, init, zone)
      else {
        val ClassRef(cls) = nir.Type.arrayClassName(ty): @unchecked
        genTypedArrayalloc(buf, n, cls, init, zone)
      }
    }

    private def genTypedArrayalloc(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        cls: Class,
        init: nir.Val,
        zone: Option[nir.Val]
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      val arrayClass = rtti(cls).const
      def module = genModuleOp(buf, fresh(), nir.Op.Module(ObjectArrayModule))
      def heapAlloc(len: nir.Val) =
        nir.Op.Call(typedArrayHeapAllocSig, nir.Val.Global(typedArrayHeapAlloc, nir.Type.Ptr), Seq(module, len, arrayClass))
      init match {
        case len if len.ty == nir.Type.Int && zone.isEmpty && inlinesAllocation =>
          val stride = MemoryLayout.sizeOf(nir.Type.Ptr)
          genInlineArrayalloc(buf, n, cls, nir.Rt.ObjectArray, stride, len)(buf.let(heapAlloc(len), unwind))
        case len if len.ty == nir.Type.Int =>
          val call = zone match {
            case Some(zone) =>
              nir.Op.Call(typedArrayZoneAllocSig, nir.Val.Global(typedArrayZoneAlloc, nir.Type.Ptr), Seq(module, len, arrayClass, zone))
            case None => heapAlloc(len)
          }
          buf.let(n, call, unwind)
        case arrval: nir.Val.ArrayValue =>
          val len = nir.Val.Int(arrval.values.length)
          val data = genArrayValueData(buf, arrval)
          buf.let(n, nir.Op.Call(typedArraySnapshotSig, nir.Val.Global(typedArraySnapshot, nir.Type.Ptr), Seq(module, len, arrayClass, data)), unwind)
        case _ => util.unreachable
      }
    }

    private def genArrayValueData(buf: nir.InstructionBuilder, arrval: nir.Val.ArrayValue)(implicit
        srcPosition: nir.SourcePosition,
        scopeId: nir.ScopeId
    ): nir.Val =
      if (arrval.values.exists(!_.isCanonical)) {
        val alloc = buf.stackalloc(arrval.ty, one, unwind)
        arrval.values.zipWithIndex.foreach {
          case (value, idx) =>
            val innerPtr = buf.elem(arrval.ty, alloc, Seq(zero, nir.Val.Int(idx)), unwind)
            buf.store(arrval.elemty, innerPtr, genVal(buf, value), unwind)
        }
        alloc
      } else nir.Val.Const(arrval)

    private def genUntypedArrayalloc(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        ty: nir.Type,
        init: nir.Val,
        zone: Option[nir.Val]
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      init match {
        case len if len.ty == nir.Type.Int && zone.isEmpty && inlinesAllocation =>
          val arrayName = nir.Type.toArrayClass(ty)
          val ClassRef(cls) = arrayName: @unchecked
          genInlineArrayalloc(buf, n, cls, nir.Type.Ref(arrayName), MemoryLayout.sizeOf(ty), len) {
            val func = arrayHeapAlloc.getOrElse(ty, arrayHeapAlloc(nir.Rt.Object))
            val sig = arrayHeapAllocSig.getOrElse(ty, arrayHeapAllocSig(nir.Rt.Object))
            buf.call(sig, nir.Val.Global(func, nir.Type.Ptr), Seq(genModuleOp(buf, fresh(), nir.Op.Module(func.owner)), len), unwind)
          }
        case len if len.ty == nir.Type.Int =>
          val (arrayAlloc, arrayAllocSig) = zone match {
            case Some(_) => (arrayZoneAlloc, arrayZoneAllocSig)
            case None    => (arrayHeapAlloc, arrayHeapAllocSig)
          }
          val sig = arrayAllocSig.getOrElse(ty, arrayAllocSig(nir.Rt.Object))
          val func = arrayAlloc.getOrElse(ty, arrayAlloc(nir.Rt.Object))
          val module = genModuleOp(buf, fresh(), nir.Op.Module(func.owner))
          buf.let(
            n,
            nir.Op.Call(
              sig,
              nir.Val.Global(func, nir.Type.Ptr),
              zone match {
                case Some(zone) => Seq(module, len, zone)
                case None       => Seq(module, len)
              }
            ),
            unwind
          )
        case arrval: nir.Val.ArrayValue =>
          val sig =
            arraySnapshotSig.getOrElse(ty, arraySnapshotSig(nir.Rt.Object))
          val func = arraySnapshot.getOrElse(ty, arraySnapshot(nir.Rt.Object))
          val module = genModuleOp(buf, fresh(), nir.Op.Module(func.owner))
          val len = nir.Val.Int(arrval.values.length)
          val init = genArrayValueData(buf, arrval)
          buf.let(
            n,
            nir.Op.Call(
              sig,
              nir.Val.Global(func, nir.Type.Ptr),
              Seq(module, len, init)
            ),
            unwind
          )
        case _ => util.unreachable
      }
    }

    private def arrayMemoryLayout(
        ty: nir.Type,
        length: Int = 0
    ): nir.Type.StructValue = nir.Type.StructValue(
      Seq(ArrayHeader.layout, nir.Type.ArrayValue(ty, length))
    )
    // The bounds check makes the index non-negative. LLVM folds that check into one unsigned compare and then loses
    // this fact, so a sign-extended index can keep it from forming a pointer induction variable.
    private def checkedElemPath(buf: nir.InstructionBuilder, idx: nir.Val)(implicit
        srcPosition: nir.SourcePosition,
        scopeId: nir.ScopeId
    ): Seq[nir.Val] = {
      val offset = idx match {
        case nir.Val.Int(i) => nir.Val.Long(i)
        case _              => buf.conv(nir.Conv.Zext, nir.Type.Long, idx, unwind)
      }
      Seq(zero, one, offset)
    }

    def genArrayloadOp(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        op: nir.Op.Arrayload
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      val nir.Op.Arrayload(ty, v, idx) = op
      val arr = genVal(buf, v)

      val len = fresh()

      genArraylengthOp(buf, len, nir.Op.Arraylength(arr))
      genGuardInBounds(buf, idx, nir.Val.Local(len, nir.Type.Int))

      val arrTy = arrayMemoryLayout(ty)
      val elemPtr = buf.elem(arrTy, arr, checkedElemPath(buf, idx), unwind)
      genLoadOp(buf, n, nir.Op.Load(ty, elemPtr, heapAccessOrder(ty), nir.MemoryAccess.ArrayElement))
    }

    def genArraystoreOp(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        op: nir.Op.Arraystore
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      val nir.Op.Arraystore(ty, arr, idx, v) = op
      val len = fresh()
      val value = genVal(buf, v)

      genArraylengthOp(buf, len, nir.Op.Arraylength(arr))
      genGuardInBounds(buf, idx, nir.Val.Local(len, nir.Type.Int))

      val arrTy = arrayMemoryLayout(ty)
      val elemPtr = buf.elem(arrTy, arr, checkedElemPath(buf, idx), unwind)
      if (needsWriteBarrier(ty, arr, value)) genWriteBarrier(buf, genVal(buf, arr), Some(elemPtr))
      genStoreOp(
        buf,
        n,
        nir.Op.Store(ty, elemPtr, value, heapAccessOrder(ty), nir.MemoryAccess.ArrayElement)
      )
    }

    def genArraylengthOp(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        op: nir.Op.Arraylength
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      val nir.Op.Arraylength(v) = op
      val arr = genVal(buf, v)

      val sig = arrayLengthSig
      val func = arrayLength

      genGuardNotNull(buf, arr)
      val lenPtr =
        buf.elem(ArrayHeader.layout, arr, ArrayHeaderLengthPath, unwind)
      // Written only before the array is published: never raced
      genLoadOp(buf, n, nir.Op.Load(nir.Type.Int, lenPtr, None, nir.MemoryAccess.ArrayLength))
    }

    def genStackallocOp(
        buf: nir.InstructionBuilder,
        n: nir.Local,
        op: nir.Op.Stackalloc
    )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
      val nir.Op.Stackalloc(ty, size) = op
      val initValue = nir.Val.Zero(ty).canonicalize
      val pointee =
        if (staticStackallocs.get.isHoisted(n)) nir.Val.Local(n, nir.Type.Ptr)
        else buf.let(n, op, unwind)
      size match {
        case nir.Val.Size(1) if initValue.isCanonical =>
          buf.let(
            nir.Op.Store(ty, pointee, initValue, None),
            unwind
          )
        case sizeV =>
          val elemSize = MemoryLayout.sizeOf(ty)
          val size = sizeV match {
            case nir.Val.Size(v) => nir.Val.Size(v * elemSize)
            case _               =>
              val asSize = sizeV.ty match {
                case i: nir.Type.FixedSizeI =>
                  if (i.width == platform.sizeOfPtrBits) sizeV
                  else if (i.width > platform.sizeOfPtrBits)
                    buf.conv(nir.Conv.Trunc, nir.Type.Size, sizeV, unwind)
                  else
                    buf.conv(nir.Conv.Zext, nir.Type.Size, sizeV, unwind)

                case _ => sizeV
              }
              if (elemSize == 1) asSize
              else
                buf.let(
                  nir.Op.Bin(
                    nir.Bin.Imul,
                    nir.Type.Size,
                    asSize,
                    nir.Val.Size(elemSize)
                  ),
                  unwind
                )
          }
          buf.call(
            memsetSig,
            memset,
            Seq(pointee, nir.Val.Int(0), size),
            unwind
          )
      }
    }

    def genStringVal(value: String): nir.Val = {
      val StringCls = ClassRef.unapply(nir.Rt.StringName).get

      val charsLength = nir.Val.Int(value.length)
      // Compact strings: one byte per char when every char is Latin1
      val latin1 = JavaStrings.isLatin1(value)
      /* A Latin1 payload is one data constant; its implicit NUL is past the
       * end of the array. The stride is used only by the GC.
       */
      val (arrayName, stride, payload) =
        if (latin1)
          (
            ByteArrayName,
            1,
            nir.Val.ByteString(
              value.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1)
            )
          )
        else
          (
            CharArrayName,
            2,
            nir.Val.ArrayValue(nir.Type.Char, value.toSeq.map(nir.Val.Char(_)))
          )
      val charsConst = meta.globalSections.constant(
        GlobalSections.Strings,
        nir.Val.StructValue(
          meta.staticHeaderWord(ClassRef.unapply(arrayName).get) ::
            meta.lockWordVals :::
            charsLength ::
            nir.Val.Int(stride) ::
            meta.arrayHeaderPadding :::
            payload :: Nil
        )
      )

      val fieldValues = stringFieldNames.map {
        case nir.Rt.StringValueName =>
          charsConst
        case nir.Rt.StringOffsetName =>
          zero
        case nir.Rt.StringCountName =>
          charsLength
        case nir.Rt.StringCachedHashCodeName =>
          nir.Val.Int(JavaStrings.hashCode(value))
        case nir.Rt.StringCoderName =>
          nir.Val.Byte(JavaStrings.coder(latin1))
        case _ =>
          util.unreachable
      }

      meta.globalSections.stringLiteral(
        value,
        nir.Val.StructValue(
          meta.staticHeaderWord(StringCls) ::
            meta.lockWordVals ++
            fieldValues
        )
      )
    }

    private def genThisValueNullGuardIfUsed(
        defn: nir.Defn.Define,
        buf: nir.InstructionBuilder,
        createUnwindHandler: () => Option[nir.Local]
    ) = {
      def usesValue(expected: nir.Val): Boolean = {
        var wasUsed = false
        import scala.util.control.Breaks._
        breakable {
          new nir.Traverse {
            override def onVal(value: nir.Val): Unit = {
              wasUsed = expected eq value
              if (wasUsed) break()
              else super.onVal(value)
            }
            // We're not intrested in cheecking these structures, skip them
            override def onType(ty: nir.Type): Unit = ()
            override def onNext(next: nir.Next): Unit = ()
          }.onDefn(defn)
        }
        wasUsed
      }

      val nir.Global.Member(_, sig) = defn.name
      val nir.Inst.Label(_, args) = defn.insts.head: @unchecked

      val canHaveThisValue =
        !(sig.isStatic || sig.isClinit || sig.isExtern)

      if (canHaveThisValue) {
        args.headOption.foreach { thisValue =>
          thisValue.ty match {
            case ref: nir.Type.Ref if ref.isNullable && usesValue(thisValue) =>
              implicit def pos: nir.SourcePosition = defn.pos
              implicit def scopeId: nir.ScopeId = nir.ScopeId.TopLevel
              ScopedVar.scoped(
                unwindHandler := createUnwindHandler()
              ) {
                genGuardNotNull(buf, thisValue)
              }
            case _ => ()
          }
        }
      }
    }
  }

  private sealed trait IntrinsicCall
  private object IntrinsicCall {
    object MultiplyHigh extends IntrinsicCall
    object UnsignedMultiplyHigh extends IntrinsicCall
    object EnumLookup extends IntrinsicCall

    private def resolveIntrinsicCall(owner: nir.Global.Top, sig: nir.Sig)(implicit
        metadata: Metadata,
        logger: build.Logger,
        srcPos: nir.SourcePosition,
        currentDefn: util.ScopedVar[nir.Defn.Define]
    ): Option[IntrinsicCall] = {
      (owner.id, sig.unmangled) match {
        case ("scala.scalanative.runtime.Intrinsics$", nir.Sig.Method("multiplyHigh", _, _))         => Some(MultiplyHigh)
        case ("scala.scalanative.runtime.Intrinsics$", nir.Sig.Method("unsignedMultiplyHigh", _, _)) => Some(UnsignedMultiplyHigh)
        case _ if LinkedEnums.isLookup(owner.member(sig))                                            => Some(EnumLookup)

        case (_, nir.Sig.Method("intrinsic", _, _)) if owner == nir.Rt.Runtime.name =>
          val symbol @ nir.Global.Member(owner, sig) = currentDefn.get.name
          // Reflective proxies might make the intrinsic method reachable, but they're unlikely to be called
          def isMaybeReflectiveProxy = metadata.analysis.dynimpls.contains(symbol)
          // Ingore intrinsic call form intrinsic methods. It was already handled
          if (!isMaybeReflectiveProxy && resolveIntrinsicCall(owner, sig).isEmpty) {
            logger.warn(s"Instrinsic method was not resolved by Scala Native, it would lead to runtime exception. Defined at ${srcPos.show}")
          }
          None
        case _ => None
      }
    }

    def unapply(op: nir.Op.Call)(implicit
        metadata: Metadata,
        logger: build.Logger,
        srcPos: nir.SourcePosition,
        intrinsicMethods: util.ScopedVar[mutable.Map[nir.Local, IntrinsicCall]],
        currentDefn: util.ScopedVar[nir.Defn.Define]
    ): Option[IntrinsicCall] = op.ptr match {
      case nir.Val.Global(nir.Global.Member(owner, sig), _)       => resolveIntrinsicCall(owner, sig)
      case nir.Val.Local(id, _) if intrinsicMethods.isInitialized => intrinsicMethods.get.get(id)
      case _                                                      => None
    }

    // Required only in non-optimized builds
    def unapply(
        op: nir.Op.Method
    )(implicit metadata: Metadata, logger: build.Logger, srcPos: nir.SourcePosition, currentDefn: util.ScopedVar[nir.Defn.Define]): Option[IntrinsicCall] =
      op.obj.ty match {
        case owner: nir.Type.RefKind => resolveIntrinsicCall(owner.className, op.sig)
        case _                       => None
      }
  }

  val LARGE_OBJECT_MIN_SIZE = 8192

  val allocSig: nir.Type.Function =
    nir.Type.Function(Seq(nir.Type.Ptr, nir.Type.Size), nir.Type.Ptr)
  def allocSig(clsType: nir.Type.RefKind): nir.Type.Function =
    allocSig.copy(ret = clsType)

  private val ObjectHeader = nir.Global.Top("scala.scalanative.runtime.ObjectHeader$")

  // runtime.ObjectHeader.rtti. Lowered to a load from the object header.
  val ObjectRttiName: nir.Global.Member = ObjectHeader.member(nir.Sig.Extern("scalanative_object_rtti"))
  val ObjectRtti: nir.Val.Global = nir.Val.Global(ObjectRttiName, nir.Type.Ptr)

  // runtime.ObjectHeader.hasRtti, `(object, rtti constant) => Boolean`, see genIsExactClass.
  val ObjectHasRttiName: nir.Global.Member = ObjectHeader.member(nir.Sig.Extern("scalanative_object_has_rtti"))
  val ObjectHasRttiSig: nir.Type.Function =
    nir.Type.Function(Seq(nir.Type.Ptr, nir.Type.Ptr), nir.Type.Bool)
  // The same with a reference, which may be null
  val ObjectHasRttiRefSig: nir.Type.Function =
    nir.Type.Function(Seq(nir.Rt.Object, nir.Rt.Class), nir.Type.Bool)
  val ObjectHasRtti: nir.Val.Global = nir.Val.Global(ObjectHasRttiName, nir.Type.Ptr)

  /** Whether `sig` is the one of ObjectHeader.rtti or hasRtti: they throw only the NullPointerException of a null guard */
  def isObjectHeaderIntrinsic(sig: nir.Sig): Boolean =
    sig == ObjectRttiName.sig || sig == ObjectHasRttiName.sig

  val allocSmallName = Extern("scalanative_GC_alloc_small")
  val alloc = nir.Val.Global(allocSmallName, allocSig)

  val ContinuationInBoundaryName = Extern("scalanative_continuation_in_boundary")
  val ContinuationInBoundarySig = nir.Type.Function(Nil, nir.Type.Int)
  val ContinuationInBoundary = nir.Val.Global(ContinuationInBoundaryName, nir.Type.Ptr)

  val largeAllocName = Extern("scalanative_GC_alloc_large")
  val largeAlloc = nir.Val.Global(largeAllocName, allocSig)

  val allocArrayName = Extern("scalanative_GC_alloc_array")
  val allocArray = nir.Val.Global(allocArrayName, nir.Type.Ptr)
  def allocArraySig(arrayTy: nir.Type.RefKind): nir.Type.Function =
    nir.Type.Function(Seq(nir.Type.Ptr, nir.Type.Size, nir.Type.Size), arrayTy)

  val SafeZone = nir.Rt.SafeZone
  val safeZoneAllocImplSig =
    nir.Type.Function(Seq(SafeZone, nir.Type.Ptr, nir.Type.Size), nir.Type.Ptr)
  val safeZoneAllocImpl = SafeZone.name.member(
    nir.Sig.Method("allocImpl", Seq(nir.Type.Ptr, nir.Type.Size, nir.Type.Ptr))
  )

  val ItableFindName = Extern("scalanative_itable_find")
  val ItableFindSig = nir.Type.Function(Seq(nir.Type.Ptr, nir.Type.Ptr, nir.Type.Int), nir.Type.Int)
  val ItableFind = nir.Val.Global(ItableFindName, nir.Type.Ptr)

  val dyndispatchName = Extern("scalanative_dynmethod")
  val dyndispatchSig =
    nir.Type.Function(Seq(nir.Type.Ptr, nir.Type.Int), nir.Type.Ptr)
  val dyndispatch = nir.Val.Global(dyndispatchName, dyndispatchSig)

  val excptnGlobal = nir.Global.Top("java.lang.NoSuchMethodException")
  val excptnInitGlobal =
    nir.Global.Member(excptnGlobal, nir.Sig.Ctor(Seq(nir.Rt.String)))

  val excInitSig = nir.Type.Function(
    Seq(
      nir.Type.Ref(excptnGlobal),
      nir.Type.Ref(nir.Global.Top("java.lang.String"))
    ),
    nir.Type.Unit
  )
  val excInit = nir.Val.Global(excptnInitGlobal, nir.Type.Ptr)

  val CharArrayName =
    nir.Global.Top("scala.scalanative.runtime.CharArray")
  val ByteArrayName =
    nir.Global.Top("scala.scalanative.runtime.ByteArray")

  val BoxesRunTime = nir.Global.Top("scala.runtime.BoxesRunTime$")
  val RuntimeBoxes = nir.Global.Top("scala.scalanative.runtime.Boxes$")

  /** Boxes of the Java primitive types. The other boxes (Ptr, unsigned) are boxed by their helper, and unboxed by it unless statically typed.
   */
  private[codegen] def isJavaBox(name: nir.Global): Boolean =
    name.top.id.startsWith("java.")

  val BoxTo: Map[nir.Type, nir.Global] = nir.Type.boxClasses.map { cls =>
    val name = cls.asInstanceOf[nir.Global.Top].id
    val boxty = nir.Type.Ref(nir.Global.Top(name))
    val module = if (isJavaBox(cls)) BoxesRunTime else RuntimeBoxes
    val id = "boxTo" + name.split("\\.").last
    val tys = Seq(nir.Type.unbox(boxty), boxty)
    val meth = module.member(nir.Sig.Method(id, tys))

    boxty -> meth
  }.toMap

  /** Statically allocated boxes of the values that `valueOf` of a Java box class caches, `size` values from `min` on: the range of a Byte, ASCII characters,
   *  both Booleans. Boxing these values and `valueOf` return the same instances. `complete` when the cache holds every value.
   */
  private[codegen] final case class BoxCache(name: nir.Global.Member, min: Long, size: Int, complete: Boolean)

  private[codegen] val BoxCaches: Map[nir.Global, BoxCache] = Seq(
    ("Boolean", 0L, 2, true),
    ("Byte", -128L, 256, true),
    ("Character", 0L, 128, false),
    ("Short", -128L, 256, false),
    ("Integer", -128L, 256, false),
    ("Long", -128L, 256, false)
  ).map {
    case (id, min, size, complete) =>
      val cls = nir.Global.Top("java.lang." + id)
      cls -> BoxCache(cls.member(nir.Sig.Generated("cache")), min, size, complete)
  }.toMap

  /** The statically allocated box of `value` */
  private[codegen] def cachedBox(cls: Class, value: Long)(implicit meta: Metadata): nir.Val.StructValue = {
    val boxed = nir.Type.unbox(cls.ty) match {
      case nir.Type.Bool  => nir.Val.Bool(value != 0)
      case nir.Type.Byte  => nir.Val.Byte(value.toByte)
      case nir.Type.Char  => nir.Val.Char(value.toChar)
      case nir.Type.Short => nir.Val.Short(value.toShort)
      case nir.Type.Int   => nir.Val.Int(value.toInt)
      case nir.Type.Long  => nir.Val.Long(value)
      case ty             => util.unsupported(ty)
    }
    meta.layout(cls).staticInstance(_ => boxed)
  }

  val UnboxTo: Map[nir.Type, nir.Global] = nir.Type.boxClasses.map { cls =>
    val name = cls.asInstanceOf[nir.Global.Top].id
    val boxty = nir.Type.Ref(nir.Global.Top(name))
    val module = if (isJavaBox(cls)) BoxesRunTime else RuntimeBoxes
    val id = {
      val last = name.split("\\.").last
      val suffix =
        if (last == "Integer") "Int"
        else if (last == "Character") "Char"
        else last
      "unboxTo" + suffix
    }
    val tys = Seq(nir.Rt.Object, nir.Type.unbox(boxty))
    val meth = module.member(nir.Sig.Method(id, tys))

    boxty -> meth
  }.toMap

  val unitName = nir.Global.Top("scala.scalanative.runtime.BoxedUnit$")
  val unitInstance = unitName.member(nir.Sig.Generated("instance"))
  val unit = nir.Val.Global(unitInstance, nir.Type.Ptr)

  val throwName = Extern("scalanative_throw")
  val throwSig = nir.Type.Function(Seq(nir.Type.Ptr), nir.Type.Nothing)
  val throw_ = nir.Val.Global(throwName, nir.Type.Ptr)

  val ObjectArrayModule = nir.Global.Top(nir.Rt.ObjectArray.name.id + "$")
  private val ObjectArrayModuleRef = nir.Type.Ref(ObjectArrayModule)

  val typedArrayHeapAlloc =
    ObjectArrayModule.member(nir.Rt.TypedArrayAllocSig)
  val typedArrayHeapAllocSig =
    nir.Type.Function(Seq(ObjectArrayModuleRef, nir.Type.Int, nir.Type.Ptr), nir.Rt.ObjectArray)
  val typedArrayZoneAlloc =
    ObjectArrayModule.member(nir.Rt.TypedArrayZoneAllocSig)
  val typedArrayZoneAllocSig =
    nir.Type.Function(Seq(ObjectArrayModuleRef, nir.Type.Int, nir.Type.Ptr, SafeZone), nir.Rt.ObjectArray)
  val typedArraySnapshot =
    ObjectArrayModule.member(nir.Sig.Method("snapshot", Seq(nir.Type.Int, nir.Type.Ptr, nir.Type.Ptr, nir.Rt.ObjectArray)))
  val typedArraySnapshotSig =
    nir.Type.Function(Seq(ObjectArrayModuleRef, nir.Type.Int, nir.Type.Ptr, nir.Type.Ptr), nir.Rt.ObjectArray)
  val isAssignableFrom = nir.Rt.ClassName.member(nir.Rt.IsAssignableFromSig)
  val isAssignableFromSig =
    nir.Type.Function(Seq(nir.Rt.Class, nir.Rt.Class), nir.Type.Bool)

  def arrayHeapAllocOf(ty: nir.Type, arrayClassName: nir.Global.Top) = {
    val arrcls = nir.Type.Ref(arrayClassName)
    nir.Global.Member(
      nir.Global.Top(arrayClassName.id + "$"),
      nir.Sig.Method("alloc", Seq(nir.Type.Int, arrcls))
    )
  }
  val arrayHeapAlloc = nir.Type.typeToArray.map { case (ty, arrCls) => ty -> arrayHeapAllocOf(ty, arrCls) }.toMap
  val allArrayHeapAlloc = arrayHeapAlloc.values ++ Seq(arrayHeapAllocOf(nir.Type.Byte, nir.Rt.BlobArray.name))

  def arrayHeapAllocSigOf(ty: nir.Type, arrayClassName: nir.Global.Top) = {
    nir.Type.Function(
      Seq(nir.Type.Ref(nir.Global.Top(arrayClassName.id + "$")), nir.Type.Int),
      nir.Type.Ref(arrayClassName)
    )
  }
  val arrayHeapAllocSig = nir.Type.typeToArray.map { case (ty, arrname) => ty -> arrayHeapAllocSigOf(ty, arrname) }.toMap

  def arrayZoneAllocOf(ty: nir.Type, arrayClassName: nir.Global.Top) = {
    val arrcls = nir.Type.Ref(arrayClassName)
    nir.Global.Member(
      nir.Global.Top(arrayClassName.id + "$"),
      nir.Sig.Method("alloc", Seq(nir.Type.Int, SafeZone, arrcls))
    )
  }
  val arrayZoneAlloc = nir.Type.typeToArray.map { case (ty, arrname) => ty -> arrayZoneAllocOf(ty, arrname) }.toMap
  val allArrayZoneAlloc = arrayZoneAlloc.values ++ Seq(arrayZoneAllocOf(nir.Type.Byte, nir.Rt.BlobArray.name))

  def arrayZoneAllocSigOf(ty: nir.Type, arrayClassName: nir.Global.Top) = {
    nir.Type.Function(
      Seq(nir.Type.Ref(nir.Global.Top(arrayClassName.id + "$")), nir.Type.Int, SafeZone),
      nir.Type.Ref(arrayClassName)
    )
  }
  val arrayZoneAllocSig = nir.Type.typeToArray.map { case (ty, arrname) => ty -> arrayZoneAllocSigOf(ty, arrname) }.toMap

  def arraySnapshotOf(ty: nir.Type, arrayClassName: nir.Global.Top) = {
    val arrcls = nir.Type.Ref(arrayClassName)
    nir.Global.Member(
      nir.Global.Top(arrayClassName.id + "$"),
      nir.Sig.Method("snapshot", Seq(nir.Type.Int, nir.Type.Ptr, arrcls))
    )
  }
  val arraySnapshot = nir.Type.typeToArray.map { case (ty, arrname) => ty -> arraySnapshotOf(ty, arrname) }.toMap
  val allArraySnapshot = arraySnapshot.values ++ Seq(arraySnapshotOf(nir.Type.Byte, nir.Rt.BlobArray.name))

  def arraySnapshotSigOf(ty: nir.Type, arrayClassName: nir.Global.Top) = {
    nir.Type.Function(
      Seq(nir.Type.Ref(nir.Global.Top(arrayClassName.id + "$")), nir.Type.Int, nir.Type.Ptr),
      nir.Type.Ref(arrayClassName)
    )
  }
  val arraySnapshotSig = nir.Type.typeToArray.map { case (ty, arrname) => ty -> arraySnapshotSigOf(ty, arrname) }.toMap

  def arrayApplyGenericOf(ty: nir.Type, arrname: nir.Global.Top) = {
    nir.Global.Member(
      arrname,
      nir.Sig.Method("apply", Seq(nir.Type.Int, nir.Rt.Object))
    )
  }
  val arrayApplyGeneric = nir.Type.typeToArray.map { case (ty, arrname) => ty -> arrayApplyGenericOf(ty, arrname) }
  val allArrayApplyGeneric = arrayApplyGeneric.values ++ Seq(arrayApplyGenericOf(nir.Type.Byte, nir.Rt.BlobArray.name))

  def arrayApplyOf(ty: nir.Type, arrname: nir.Global.Top) = {
    nir.Global.Member(
      arrname,
      nir.Sig.Method("apply", Seq(nir.Type.Int, ty))
    )
  }
  val arrayApply = nir.Type.typeToArray.map { case (ty, arrname) => ty -> arrayApplyOf(ty, arrname) }.toMap
  val allArrayApply = arrayApply.values ++ Seq(arrayApplyOf(nir.Type.Byte, nir.Rt.BlobArray.name))

  def arrayApplySigOf(ty: nir.Type, arrname: nir.Global.Top) = {
    nir.Type.Function(Seq(nir.Type.Ref(arrname), nir.Type.Int), ty)
  }

  val arrayApplySig = nir.Type.typeToArray.map {
    case (ty, arrname) => ty -> arrayApplySigOf(ty, arrname)
  }.toMap

  def arrayUpdateGenericOf(ty: nir.Type, arrname: nir.Global.Top) = {
    nir.Global.Member(
      arrname,
      nir.Sig.Method("update", Seq(nir.Type.Int, nir.Rt.Object, nir.Type.Unit))
    )
  }

  val arrayUpdateGeneric = nir.Type.typeToArray.map { case (ty, arrname) => ty -> arrayUpdateGenericOf(ty, arrname) }
  val allArrayUpdateGeneric = arrayUpdateGeneric.values ++ Seq(arrayUpdateGenericOf(nir.Type.Byte, nir.Rt.BlobArray.name))

  def arrayUpdateOf(ty: nir.Type, arrname: nir.Global.Top) = {
    nir.Global.Member(
      arrname,
      nir.Sig.Method("update", Seq(nir.Type.Int, ty, nir.Type.Unit))
    )
  }
  val arrayUpdate = nir.Type.typeToArray.map { case (ty, arrname) => ty -> arrayUpdateOf(ty, arrname) }.toMap
  val allArrayUpdate = arrayUpdate.values ++ Seq(arrayUpdateOf(nir.Type.Byte, nir.Rt.BlobArray.name))

  def arrayUpdateSigOf(ty: nir.Type, arrname: nir.Global.Top) = {
    nir.Type.Function(
      Seq(nir.Type.Ref(arrname), nir.Type.Int, ty),
      nir.Type.Unit
    )
  }
  val arrayUpdateSig = nir.Type.typeToArray.map { case (ty, arrname) => ty -> arrayUpdateSigOf(ty, arrname) }.toMap

  val arrayLength =
    nir.Global.Member(
      nir.Global.Top("scala.scalanative.runtime.Array"),
      nir.Sig.Method("length", Seq(nir.Type.Int))
    )
  val arrayLengthSig =
    nir.Type.Function(
      Seq(nir.Type.Ref(nir.Global.Top("scala.scalanative.runtime.Array"))),
      nir.Type.Int
    )

  val throwDivisionByZeroTy =
    nir.Type.Function(Seq(nir.Rt.Runtime), nir.Type.Nothing)
  val throwDivisionByZero =
    nir.Global.Member(
      nir.Rt.Runtime.name,
      nir.Sig.Method("throwDivisionByZero", Seq(nir.Type.Nothing))
    )
  val throwDivisionByZeroVal =
    nir.Val.Global(throwDivisionByZero, nir.Type.Ptr)

  val throwClassCastTy =
    nir.Type.Function(
      Seq(nir.Rt.Runtime, nir.Type.Ptr, nir.Type.Ptr),
      nir.Type.Nothing
    )
  val throwClassCast =
    nir.Global.Member(
      nir.Rt.Runtime.name,
      nir.Sig.Method(
        "throwClassCast",
        Seq(nir.Type.Ptr, nir.Type.Ptr, nir.Type.Nothing)
      )
    )
  val throwClassCastVal =
    nir.Val.Global(throwClassCast, nir.Type.Ptr)

  val throwNullPointerTy =
    nir.Type.Function(Seq(nir.Rt.Runtime), nir.Type.Nothing)
  val throwNullPointer =
    nir.Global.Member(
      nir.Rt.Runtime.name,
      nir.Sig.Method("throwNullPointer", Seq(nir.Type.Nothing))
    )
  val throwNullPointerVal =
    nir.Val.Global(throwNullPointer, nir.Type.Ptr)

  val throwUndefinedTy =
    nir.Type.Function(Seq(nir.Type.Ptr), nir.Type.Nothing)
  val throwUndefined =
    nir.Global.Member(
      nir.Rt.Runtime.name,
      nir.Sig.Method("throwUndefined", Seq(nir.Type.Nothing))
    )
  val throwUndefinedVal =
    nir.Val.Global(throwUndefined, nir.Type.Ptr)

  val throwOutOfBoundsTy =
    nir.Type.Function(
      Seq(nir.Type.Ptr, nir.Type.Int, nir.Type.Int),
      nir.Type.Nothing
    )
  val throwOutOfBounds =
    nir.Global.Member(
      nir.Rt.Runtime.name,
      nir.Sig.Method(
        "throwOutOfBounds",
        Seq(nir.Type.Int, nir.Type.Int, nir.Type.Nothing)
      )
    )
  val throwOutOfBoundsVal =
    nir.Val.Global(throwOutOfBounds, nir.Type.Ptr)

  val throwNoSuchMethodTy =
    nir.Type.Function(Seq(nir.Type.Ptr, nir.Type.Ptr), nir.Type.Nothing)
  val throwNoSuchMethod =
    nir.Global.Member(
      nir.Rt.Runtime.name,
      nir.Sig.Method("throwNoSuchMethod", Seq(nir.Rt.String, nir.Type.Nothing))
    )
  val throwNoSuchMethodVal =
    nir.Val.Global(throwNoSuchMethod, nir.Type.Ptr)

  val GC = nir.Global.Top("scala.scalanative.runtime.GC$")
  val GCYieldName =
    GC.member(nir.Sig.Extern("scalanative_GC_yield"))
  val GCYieldSig = nir.Type.Function(Nil, nir.Type.Unit)
  val GCYield = nir.Val.Global(GCYieldName, nir.Type.Ptr)

  val GCYieldPointTrapName =
    GC.member(nir.Sig.Extern("scalanative_GC_yieldpoint_trap"))
  val GCYieldPointTrap = nir.Val.Global(GCYieldPointTrapName, nir.Type.Ptr)

  val GCBarrierHeapStart = nir.Val.Global(
    GC.member(nir.Sig.Extern("scalanative_GC_barrier_heap_start")),
    nir.Type.Ptr
  )
  val GCBarrierHeapSize = nir.Val.Global(
    GC.member(nir.Sig.Extern("scalanative_GC_barrier_heap_size")),
    nir.Type.Ptr
  )
  val GCBarrierBytemap = nir.Val.Global(
    GC.member(nir.Sig.Extern("scalanative_GC_barrier_bytemap")),
    nir.Type.Ptr
  )
  // om_old_unlogged in gc/immix_commix/metadata/ObjectMeta.h
  val GCBarrierOldUnlogged: Byte = 0x8
  val GCWriteBarrierSlowSig =
    nir.Type.Function(Seq(nir.Type.Ptr), nir.Type.Unit)
  val GCWriteBarrierSlow = nir.Val.Global(
    GC.member(nir.Sig.Extern("scalanative_GC_write_barrier_slow")),
    nir.Type.Ptr
  )
  val GCWriteBarrierSlot = nir.Val.Global(
    GC.member(nir.Sig.Extern("scalanative_GC_write_barrier_slot")),
    nir.Type.Ptr
  )
  val GCWriteBarrierElemSig =
    nir.Type.Function(Seq(nir.Type.Ptr, nir.Type.Ptr), nir.Type.Unit)
  // Slow path that also gets the address of the written slot, so that the GC
  // can remember only a part of a large array.
  val GCWriteBarrierElem = nir.Val.Global(
    GC.member(nir.Sig.Extern("scalanative_GC_write_barrier_elem")),
    nir.Type.Ptr
  )
  // GC.writeBarrier: calls to it are replaced by the inline write barrier.
  val GCWriteBarrier = nir.Val.Global(
    GC.member(nir.Sig.Extern("scalanative_GC_write_barrier")),
    nir.Type.Ptr
  )
  // Set by the GC once, before any Scala code runs.
  val GCBarrierConstants: Seq[nir.Global] =
    Seq(GCBarrierHeapStart.name, GCBarrierHeapSize.name, GCBarrierBytemap.name)
  val GCWriteBarrierSlowPaths: Seq[nir.Global] =
    Seq(GCWriteBarrierSlow.name, GCWriteBarrierSlot.name, GCWriteBarrierElem.name)
  // Atomic operations that may store a reference given as the argument at
  // the index into the location given as the first argument.
  // In the compare-exchange operations: (location, expected, desired, ...)
  val CompareExchangeDesiredIdx = 2
  val referenceStoringAtomics: Map[nir.Sig, Int] = Map(
    "scalanative_atomic_init_intptr" -> 1,
    "scalanative_atomic_store_intptr" -> 1,
    "scalanative_atomic_store_explicit_intptr" -> 1,
    "scalanative_atomic_exchange_intptr" -> 1,
    "scalanative_atomic_exchange_explicit_intptr" -> 1,
    "scalanative_atomic_compare_exchange_strong_intptr" -> 2,
    "scalanative_atomic_compare_exchange_strong_explicit_intptr" -> 2,
    "scalanative_atomic_compare_exchange_weak_intptr" -> 2,
    "scalanative_atomic_compare_exchange_weak_explicit_intptr" -> 2
  ).map { case (name, valueIdx) => nir.Sig.Extern(name).mangled -> valueIdx }

  val GCSetMutatorThreadStateSig =
    nir.Type.Function(Seq(nir.Type.Int), nir.Type.Unit)
  val GCSetMutatorThreadState = nir.Val.Global(
    GC.member(nir.Sig.Extern("scalanative_GC_set_mutator_thread_state")),
    nir.Type.Ptr
  )

  private val RuntimeVirtualThread = nir.Global.Top("scala.scalanative.runtime.VirtualThread")
  private val RuntimeBlockerModule = nir.Global.Top("scala.scalanative.runtime.Blocker$")
  private val RuntimeBlockerBeginSigUnmangled = nir.Sig.Method("begin", Seq(nir.Type.Bool), nir.Sig.Scope.Public)
  private val RuntimeBlockerEndSigUnmangled = nir.Sig.Method("end", Seq(nir.Type.Bool, nir.Type.Unit), nir.Sig.Scope.Public)
  val RuntimeBlockerBeginName = RuntimeBlockerModule.member(RuntimeBlockerBeginSigUnmangled)
  val RuntimeBlockerEndName = RuntimeBlockerModule.member(RuntimeBlockerEndSigUnmangled)
  private val RuntimeBlockerModuleTy = nir.Type.Ref(RuntimeBlockerModule)
  val RuntimeBlockerBeginTy = nir.Type.Function(Seq(RuntimeBlockerModuleTy), nir.Type.Bool)
  val RuntimeBlockerEndTy = nir.Type.Function(Seq(RuntimeBlockerModuleTy, nir.Type.Bool), nir.Type.Unit)
  val RuntimeBlockerBegin = nir.Val.Global(RuntimeBlockerBeginName, nir.Type.Ptr)
  val RuntimeBlockerEnd = nir.Val.Global(RuntimeBlockerEndName, nir.Type.Ptr)

  val memsetSig =
    nir.Type.Function(
      Seq(nir.Type.Ptr, nir.Type.Int, nir.Type.Size),
      nir.Type.Ptr
    )
  val memsetName = Extern("memset")
  val memset = nir.Val.Global(memsetName, nir.Type.Ptr)

  val RuntimeNull = nir.Type.Ref(nir.Global.Top("scala.runtime.Null$"))
  val RuntimeNothing = nir.Type.Ref(nir.Global.Top("scala.runtime.Nothing$"))

  val ExceptionOnCatchName = Extern("scalanative_Exception_onCatch")
  lazy val ExceptionOnCatch = nir.Val.Global(ExceptionOnCatchName, nir.Type.Ptr)
  lazy val ExceptionOnCatchSig = nir.Type.Function(nir.Rt.Throwable :: Nil, nir.Type.Unit)

  val CheckStackOverflowGuardsName = Extern("scalanative_StackOverflowGuards_check")
  val CheckStackOverflowGuards = nir.Val.Global(CheckStackOverflowGuardsName, nir.Type.Ptr)
  val CheckStackOverflowGuardsSig = nir.Type.Function(Nil, nir.Type.Unit)
  // Non-zero when some thread has work for the check, see stackOverflowGuards.h
  val StackOverflowPendingCountName = Extern("scalanative_StackOverflowGuards_pendingCount")
  val StackOverflowPendingCount = nir.Val.Global(StackOverflowPendingCountName, nir.Type.Ptr)

  def injects(implicit meta: Metadata): Seq[nir.Defn] = {
    implicit val pos = nir.SourcePosition.NoPosition
    val buf = mutable.UnrolledBuffer.empty[nir.Defn]
    def externDecl(name: nir.Global.Member, signature: nir.Type.Function) = nir.Defn.Declare(nir.Attrs.None.withIsExtern(true), name, signature)
    buf += externDecl(allocSmallName, allocSig)
    buf += externDecl(largeAllocName, allocSig)
    buf += externDecl(allocArrayName, allocArraySig(nir.Rt.Object))
    if (meta.analysis.usesMultiShotContinuations)
      buf += externDecl(ContinuationInBoundaryName, ContinuationInBoundarySig)
    buf += externDecl(dyndispatchName, dyndispatchSig)
    buf += externDecl(ItableFindName, ItableFindSig)
    buf += externDecl(throwName, throwSig)
    buf += externDecl(memsetName, memsetSig)
    buf += externDecl(ExceptionOnCatchName, ExceptionOnCatchSig)
    buf += externDecl(CheckStackOverflowGuardsName, CheckStackOverflowGuardsSig)
    buf += nir.Defn.Var(nir.Attrs.None.withIsExtern(true), StackOverflowPendingCountName, nir.Type.Int, nir.Val.Int(0))
    buf += externDecl(EnterManagedName, EnterManagedSig)
    buf += externDecl(LeaveManagedName, LeaveManagedSig)
    buf += externDecl(LeaveManagedAndThrowName, LeaveManagedAndThrowSig)
    buf.toSeq
  }

  def depends(implicit platform: PlatformInfo): Seq[nir.Global] = {
    val buf = mutable.UnrolledBuffer.empty[nir.Global]
    buf ++= nir.Rt.PrimitiveTypes
    buf += nir.Rt.ClassName
    buf ++= nir.Rt.jlClassFields
    buf += nir.Rt.StringName
    buf ++= nir.Rt.jlStringFields
    buf += CharArrayName
    buf += ByteArrayName
    buf += BoxesRunTime
    buf += RuntimeBoxes
    buf += unitName
    buf ++= BoxTo.values
    buf ++= UnboxTo.values
    buf += arrayLength
    buf ++= allArrayHeapAlloc
    buf ++= allArrayZoneAlloc
    buf ++= allArraySnapshot
    buf += typedArrayHeapAlloc
    buf += typedArrayZoneAlloc
    buf += typedArraySnapshot
    buf += isAssignableFrom
    buf ++= allArrayApplyGeneric
    buf ++= allArrayApply
    buf ++= allArrayUpdateGeneric
    buf ++= allArrayUpdate
    buf += ObjectRttiName
    buf += ObjectHasRttiName
    buf += throwDivisionByZero
    buf += throwClassCast
    buf += throwNullPointer
    buf += throwUndefined
    buf += throwOutOfBounds
    buf += throwNoSuchMethod
    buf += RuntimeNull.name
    buf += RuntimeNothing.name
    if (platform.isMultithreadingEnabled) {
      buf += GCYield.name
      if (platform.useGCYieldPointTraps) buf += GCYieldPointTrap.name
      buf += GCSetMutatorThreadState.name
      buf += RuntimeBlockerBeginName
      buf += RuntimeBlockerEndName
    }
    if (platform.useGCWriteBarrier) {
      buf ++= GCBarrierConstants
      buf ++= GCWriteBarrierSlowPaths
    }
    buf.toSeq
  }

}
