package scala.scalanative
package interflow

import scala.collection.mutable

import scala.scalanative.codegen.VectorPassing
import scala.scalanative.linker._
import scala.scalanative.nir.Defn.Define.DebugInfo
import scala.scalanative.util.unreachable

private[interflow] trait Inline { self: Interflow =>
  val optimizerConfig = config.compilerConfig.optimizerConfig
  import optimizerConfig.{
    maxCalleeSize, maxCallerSize, maxInlineDepth, smallFunctionSize
  }

  def shallInline(name: nir.Global.Member, args: Seq[nir.Val])(implicit
      state: State,
      analysis: ReachabilityAnalysis.Result
  ): Boolean = {
    val maybeDefn = mode match {
      case build.Mode.Debug      => maybeOriginal(name)
      case _: build.Mode.Release => maybeDone(name)
    }

    maybeDefn
      .fold[Boolean] {
        false
      } { defn =>
        def isCtor = name.sig.isCtor || name.sig.isTraitInit
        def isSmall = defn.insts.size <= smallFunctionSize
        def isExtern = defn.attrs.isExtern
        def hasVirtualArgs = args.exists(_.isInstanceOf[nir.Val.Virtual])
        // Inlining a higher-order function receiving a not yet materialized
        // lambda allows to call the lambda implementation directly and to
        // avoid its allocation. The same holds for an object holding one,
        // such as the iterator of a filter.
        def isVirtualLambda(v: nir.Val) = v match {
          case VirtualRef(LambdaKind, _, _) => true
          case _                            => false
        }
        def hasVirtualLambdaArgs = args.exists {
          case VirtualRef(LambdaKind, _, _)     => true
          case VirtualRef(ClassKind, _, values) =>
            values.exists(isVirtualLambda)
          case _ => false
        }
        def noOpt = defn.attrs.opt == nir.Attr.NoOpt
        def noInline = defn.attrs.inlineHint == nir.Attr.NoInline
        def alwaysInline = defn.attrs.inlineHint == nir.Attr.AlwaysInline
        def hintInline = defn.attrs.inlineHint == nir.Attr.InlineHint
        // The same method called with lambdas of other classes, as in nested
        // loops over ranges, is not a recursion
        def isRecursive = inliningBacktrace.contains(name, lambdaClasses(args))
        def isDenylisted = this.isDenylisted(name)
        def calleeTooBig = defn.insts.size > maxCalleeSize
        def callerTooBig =
          mergeProcessor.currentSize() > maxCallerSize && !mayExceedCallerSize
        // A callee no bigger than its call does not grow the caller. Not if
        // it has calls: these would be inlined in turn
        def mayExceedCallerSize = mode != build.Mode.Debug && {
          val bodySize = defn.insts.size - 2 // without the label and the ret
          bodySize <= callWeight(args) && !defn.insts.exists {
            case nir.Inst.Let(_, _: nir.Op.Call, _) => true
            case _                                  => false
          }
        }
        def inlineDepthLimitExceeded = inliningBacktrace.size > maxInlineDepth
        // Debug builds do not evaluate exception handlers
        def hasHandlers = defn.hasUnwind && mode == build.Mode.Debug
        // See [[Frame]]
        def stackallocWithHandlers = !mergeProcessor.frame.admits(defn)
        def lacksTargetFeatures = !mergeProcessor.frame.hasFeaturesOf(defn)
        // The caller would pass vectors differently than the callee. When the
        // call itself passes vectors, it can only be inlined
        def changesVectorPassing =
          mergeProcessor.frame.hasMoreFeaturesThan(defn) &&
            !VectorPassing.dependsOnFeatures(defn.ty) &&
            callsPassingVectors(defn)
        // Throw helpers are cold, inlining them only bloats the caller
        def isCold = defn.ty match {
          case nir.Type.Function(_, nir.Type.Nothing) =>
            !isSmall && !state.inTryRegion
          case _ => false
        }
        // A throw of an exception that the callee does not allocate, such
        // as a preallocated signal, becomes a jump to the handler of the call
        def throwsToHandler = state.inTryRegion && throwsPreallocated(defn)
        val shall = mode match {
          case build.Mode.Debug =>
            shallInlineInDebug(defn)
          case build.Mode.ReleaseFast =>
            alwaysInline || hintInline || isSmall || isCtor ||
              hasVirtualLambdaArgs || throwsToHandler
          case build.Mode.ReleaseSize =>
            alwaysInline || isSmall || isCtor
          case build.Mode.ReleaseFull =>
            alwaysInline || hintInline || isSmall || isCtor ||
              hasVirtualArgs || throwsToHandler
        }
        lazy val shallNot = {
          def hardLimits =
            isRecursive || isDenylisted || noInline || isExtern ||
              hasHandlers || stackallocWithHandlers || lacksTargetFeatures ||
              changesVectorPassing
          def softLimits =
            calleeTooBig || callerTooBig || inlineDepthLimitExceeded || isCold
          // With handlers, merging keeps a state per throwing instruction
          def alwaysInlineLimits = defn.hasUnwind && calleeTooBig

          if (alwaysInline) hardLimits || alwaysInlineLimits
          else hardLimits || softLimits
        }
        withLogger { logger =>
          if (shall) {
            if (shallNot) {
              logger(s"not inlining ${name.show}, because:")
              if (noOpt) logger("* has noopt attr")
              if (noInline) logger("* has noinline attr")
              if (isRecursive) logger("* is recursive")
              if (isDenylisted) logger("* is denylisted")
              if (calleeTooBig)
                logger(
                  s"* callee is too big (${defn.insts.size} > $maxCalleeSize)"
                )
              if (callerTooBig)
                logger(
                  s"* caller is too big (${mergeProcessor.currentSize()} > $maxCallerSize)"
                )
              if (isExtern) logger("* is an extern method")
              if (hasHandlers) logger("* has unwind")
              if (stackallocWithHandlers)
                logger("* brings stack allocations and handlers together")
              if (lacksTargetFeatures)
                logger("* needs target features that the caller lacks")
              if (changesVectorPassing)
                logger("* has calls that pass vectors, the caller can't")
              if (inlineDepthLimitExceeded)
                logger("* inline depth limit exceeded")
              if (isCold) logger("* never returns")
            }
          } else {
            logger(
              s"no reason to inline ${name.show}(${args.map(_.show).mkString(",")})"
            )
          }
        }

        shall && !shallNot
      }
  }

  /** Whether debug builds inline a method, unless a limit forbids it. */
  private def shallInlineInDebug(defn: nir.Defn.Define): Boolean =
    defn.name.sig.isCtor || defn.name.sig.isTraitInit ||
      defn.attrs.inlineHint == nir.Attr.AlwaysInline

  /** Whether a method, when inlined, leaves calls that pass vectors in a way
   *  that depends on the features of the caller.
   */
  private def callsPassingVectors(defn: nir.Defn.Define)(implicit
      analysis: ReachabilityAnalysis.Result
  ): Boolean = {
    // Methods found to leave no such calls. A method on a cycle is never one
    // of them: reaching it again ends the search
    val inlinable = mutable.Set.empty[nir.Global]
    def hasCalls(defn: nir.Defn.Define, inlined: Set[nir.Global]): Boolean =
      defn.insts.exists {
        case nir.Inst.Let(_, call: nir.Op.Call, _) =>
          VectorPassing.dependsOnFeatures(call) &&
            (mode != build.Mode.Debug ||
            staysCalled(call.ptr, defn, inlined + defn.name))
        case _ => false
      }
    // Only debug builds inline into the body of a callee after it is inlined
    def staysCalled(
        ptr: nir.Val,
        caller: nir.Defn.Define,
        inlined: Set[nir.Global]
    ): Boolean =
      calledMethod(ptr, caller).flatMap(maybeOriginal).forall { callee =>
        // Assumes that lambdas passed to the callee, not known yet, are the same
        def isRecursive = inlined.contains(callee.name) ||
          inliningBacktrace.contains(callee.name)
        // Even a constructor
        def noInline = callee.attrs.inlineHint == nir.Attr.NoInline
        def stays =
          !shallInlineInDebug(callee) || noInline || callee.hasUnwind ||
            isRecursive || hasCalls(callee, inlined)
        val leavesCalls = !inlinable.contains(callee.name) && stays
        if (!leavesCalls) inlinable += callee.name
        leavesCalls
      }
    hasCalls(defn, Set.empty)
  }

  /** The only method that a call in a not yet optimized method can reach. */
  private def calledMethod(ptr: nir.Val, caller: nir.Defn.Define)(implicit
      analysis: ReachabilityAnalysis.Result
  ): Option[nir.Global.Member] = ptr match {
    case nir.Val.Global(name: nir.Global.Member, _) => Some(name)
    case nir.Val.Local(id, _)                       =>
      caller.insts
        .collectFirst {
          case nir.Inst.Let(`id`, nir.Op.Method(obj, sig), _) => (obj.ty, sig)
        }
        .collect { case (ScopeRef(scope), sig) => analysis.targets(scope, sig) }
        .collect { case targets if targets.size == 1 => targets.head }
    case _ => None
  }

  /** Whether a method throws, out of it, an exception read from a field or a
   *  module rather than allocated: an exception used for control flow, which is
   *  cheap to pass to a handler. A rethrow of a caught exception does not
   *  count.
   */
  private def throwsPreallocated(defn: nir.Defn.Define): Boolean = {
    val thrown = defn.insts.collect {
      case nir.Inst.Throw(nir.Val.Local(id, _), nir.Next.None) => id
    }
    thrown.nonEmpty && defn.insts.exists {
      case nir.Inst.Let(id, _: nir.Op.Fieldload | _: nir.Op.Module, _) =>
        thrown.contains(id)
      case _ => false
    }
  }

  private def lambdaClasses(args: Seq[nir.Val])(implicit
      state: State
  ): Seq[nir.Global] =
    if (!args.exists(_.isInstanceOf[nir.Val.Virtual])) Nil
    else
      args.flatMap {
        case VirtualRef(LambdaKind, cls, _) => cls.name :: Nil
        case _                              => Nil
      }

  /** Instructions a call takes in the caller, virtual arguments allocated. */
  private def callWeight(args: Seq[nir.Val])(implicit state: State): Int =
    // A repeated virtual argument is allocated once, a default value of
    // a field is not stored
    1 + args.size + args.distinct.iterator.map {
      case VirtualRef(ClassKind, _, vs) => 1 + vs.count(!_.isDefaultValue)
      case VirtualRef(_, _, _) | DelayedRef(_) => 1
      case _                                   => 0
    }.sum

  def adapt(value: nir.Val, ty: nir.Type)(implicit
      state: State,
      srcPosition: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): nir.Val = {
    val valuety = value match {
      case InstanceRef(ty) => ty
      case _               => value.ty
    }
    value match {
      // A parameter of a duplicate taking the box by value
      case UnboxedArg(prim, primty) if primty == ty =>
        prim
      case _ if !Sub.is(valuety, ty) =>
        combine(nir.Conv.Bitcast, ty, value)
      case _ =>
        value
    }
  }

  def adapt(args: Seq[nir.Val], sig: nir.Type.Function)(implicit
      state: State,
      srcPosition: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): Seq[nir.Val] = {
    val nir.Type.Function(argtys, _) = sig

    // Varargs signature might appear to have less
    // argument types than arguments at the call site.
    val expected = argtys match {
      case inittys :+ nir.Type.Vararg =>
        val nonvarargs = args.take(inittys.size).zip(inittys)
        val varargs =
          args.drop(inittys.size).map { arg => (arg, nir.Type.Vararg) }
        nonvarargs ++ varargs
      case _ =>
        args.zip(argtys)
    }

    expected.map {
      case (value, nir.Type.Vararg) =>
        value
      case (value, argty) =>
        adapt(value, argty)
    }
  }

  /** The code of a constructor of a throwable, positioned at its call: stack
   *  traces are captured in there, but start at the caller.
   */
  private def positionedAt(
      callPosition: nir.SourcePosition,
      defn: nir.Defn.Define
  ): nir.Defn.Define = {
    implicit val pos: nir.SourcePosition = callPosition
    defn.copy(
      insts = defn.insts.map {
        case inst: nir.Inst.Let         => inst.copy()(pos, inst.scopeId)
        case inst: nir.Inst.Label       => inst.copy()
        case inst: nir.Inst.Ret         => inst.copy()
        case inst: nir.Inst.Jump        => inst.copy()
        case inst: nir.Inst.If          => inst.copy()
        case inst: nir.Inst.Switch      => inst.copy()
        case inst: nir.Inst.Throw       => inst.copy()
        case inst: nir.Inst.Unreachable => inst.copy()
        case inst                       => inst
      },
      debugInfo = defn.debugInfo.copy(
        lexicalScopes =
          defn.debugInfo.lexicalScopes.map(_.copy(srcPosition = pos))
      )
    )
  }

  def `inline`(
      name: nir.Global.Member,
      args: Seq[nir.Val],
      callPosition: nir.SourcePosition
  )(implicit
      state: State,
      analysis: ReachabilityAnalysis.Result,
      parentScopeId: nir.ScopeId
  ): nir.Val =
    in(s"inlining ${name.show}") {
      val original = mode match {
        case build.Mode.Debug      => getOriginal(name)
        case _: build.Mode.Release => getDone(name)
      }
      def isThrowable = Sub.is(nir.Type.Ref(name.owner), nir.Rt.Throwable)
      val defn =
        if (preserveDebugInfo && name.sig.isCtor && isThrowable)
          positionedAt(callPosition, original)
        else original
      val nir.Type.Function(_, origRetTy) = defn.ty

      implicit val srcPosition: nir.SourcePosition = defn.pos
      // Whether an exception thrown by the callee has a handler in this
      // method or in one it is being inlined into
      val inTryRegion = state.inTryRegion
      val adaptedArgs = adapt(args, defn.ty)
      val frame = mergeProcessor.frame
      val blocks = frame.inlining(defn) {
        inliningBacktrace.tracked(name, lambdaClasses(args)) {
          process(
            insts = defn.insts.toArray,
            debugInfo = defn.debugInfo,
            args = adaptedArgs,
            state = state,
            doInline = true,
            retTy = origRetTy,
            parentScopeId = parentScopeId,
            inOuterRegion = inTryRegion,
            frame = frame
          )
        }
      }

      val emit = new nir.InstructionBuilder()(state.fresh)

      def nothing = {
        emit.label(state.fresh(), Seq.empty)
        NoValue
      }

      // The entry block continues the block of the call, the others start
      // with their label
      val entry = blocks.head
      def body(block: MergeBlock): Seq[nir.Inst] =
        if (block eq entry) block.toInsts().tail
        else block.toInsts()

      def emitBlock(block: MergeBlock): Unit = block.cf match {
        case nir.Inst.Throw(value, nir.Next.None)
            if inTryRegion && (isNonNull(value)(block.end) ||
            value.ty.isInstanceOf[nir.Type.RefKind] &&
            value.ty != nir.Type.Null) =>
          // The exception goes to its handler without unwinding, and without
          // being allocated if the handler does not let it escape. Throwing
          // null throws a NullPointerException instead, which unwinds as usual
          val end = block.end
          if (isNonNull(value)(end)) {
            val site = end.newThrownSite(value)
            emit ++= body(block).init
            emit.jump(nir.Next.Label(site.trampoline, Seq.empty))
          } else {
            val excv = end.materialize(value)
            val isNull = end.emit(
              nir.Op.Comp(nir.Comp.Ieq, nir.Rt.Object, excv, nir.Val.Null),
              mayThrow = false
            )
            val npe = end.newUnwindSite()
            val site = end.newThrownSite(excv)
            val throwsNull = state.fresh()
            emit ++= body(block).init
            emit.branch(
              isNull,
              nir.Next(throwsNull),
              nir.Next.Label(site.trampoline, Seq.empty)
            )
            emit.label(throwsNull, Seq.empty)
            emit.raise(excv, npe.unwind)
          }
        case nir.Inst.Throw(value, nir.Next.None) =>
          val excv = block.end.materialize(value)
          val unwind =
            if (inTryRegion) block.end.newUnwindSite().unwind
            else nir.Next.None
          emit ++= body(block).init
          emit.raise(excv, unwind)
        case _ =>
          emit ++= body(block)
      }

      val (res, endState) =
        blocks.find(_.cf.isInstanceOf[nir.Inst.Ret]) match {
          case None =>
            blocks.foreach(emitBlock)
            (nothing, state)
          case Some(block) =>
            val nir.Inst.Ret(value) = block.cf: @unchecked
            if (block eq entry) {
              emit ++= body(block).init
              // Handlers and trampolines of the callee are out of the way
              if (blocks.tail.nonEmpty) {
                val continue = state.fresh()
                emit.jump(nir.Next(continue))
                blocks.tail.foreach(emitBlock)
                emit.label(continue)
              }
            } else {
              blocks.foreach { other =>
                if (other ne block) emitBlock(other)
              }
              emit ++= block.toInsts().init
            }
            (value, block.end)
        }

      // Instructions of the callee that have no handler in it unwind to
      // the handler of the call, or to the one of a caller of this method
      if (inTryRegion) {
        lazy val callerState =
          state.fullClone(state.blockId, shareNames = true)
        val roots = adaptedArgs ++ args
        blocks.foreach { block =>
          block.end.sites.foreach { site =>
            if (site.handler eq nir.Next.None) {
              site.passTo(callerState, roots, state.handler)
              state.addSite(site)
            }
          }
        }
      }
      if (self.preserveDebugInfo) {
        // Trampolines share the names of the block they leave
        val ends = blocks.map(_.end)
        MergeProcessor
          .distinctByIdentity(ends.map(_.localNames))
          .foreach(names => endState.localNames.addMissing(names))
        MergeProcessor
          .distinctByIdentity(ends.map(_.virtualNames))
          .foreach(names => endState.virtualNames.addMissing(names))

        // Adapt result of inlined call
        // Replace the callee position and scopeId with these of the call, to represent that result of this call is available in parent
        res match {
          case nir.Val.Local(id, _) =>
            emit.updateLetInst(id)(_.copy()(callPosition, parentScopeId))
          case nir.Val.Virtual(addr) =>
            endState.heap(addr) = endState.deref(addr) match {
              case inst: EscapedInstance =>
                inst.copy()(callPosition, parentScopeId)
              case inst: DelayedInstance =>
                inst.copy()(callPosition, parentScopeId)
              case inst: VirtualInstance =>
                inst.copy()(callPosition, parentScopeId)
            }
          case _ => ()
        }
      }

      state.emit ++= emit
      state.inherit(endState, res +: args)

      val nir.Type.Function(_, retty) = defn.ty
      adapt(res, retty)
    }
}
