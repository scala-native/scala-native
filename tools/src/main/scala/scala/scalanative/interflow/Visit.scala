package scala.scalanative
package interflow

import scala.annotation.tailrec
import scala.concurrent._

import scalanative.linker._

private[interflow] trait Visit { self: Interflow =>

  def shallVisit(name: nir.Global.Member): Boolean = {
    val orig = originalName(name)

    if (!hasOriginal(orig)) {
      false
    } else {
      val defn = getOriginal(orig)
      val hasInsts = defn.insts.size > 0
      val hasSema = analysis.infos.contains(defn.name)

      hasInsts && hasSema
    }
  }

  def shallDuplicate(name: nir.Global.Member, argtys: Seq[nir.Type]): Boolean =
    mode match {
      case build.Mode.Debug | build.Mode.ReleaseFast | build.Mode.ReleaseSize =>
        false

      case build.Mode.ReleaseFull =>
        if (!shallVisit(name)) {
          false
        } else {
          val defn =
            getOriginal(name)
          val nonExtern =
            !defn.attrs.isExtern
          val canOptimize =
            defn.attrs.opt != nir.Attr.NoOpt
          val canSpecialize =
            defn.attrs.specialize != nir.Attr.NoSpecialize
          val differentArgumentTypes =
            argumentTypes(name) != argtys

          canOptimize && canSpecialize && nonExtern && differentArgumentTypes
        }
    }

  def visitEntries(): Unit =
    mode match {
      case build.Mode.Debug =>
        analysis.defns.foreach(defn => visitEntry(defn.name))
      case _: build.Mode.Release =>
        analysis.entries.foreach(visitEntry)
    }

  def visitEntry(name: nir.Global): Unit = {
    if (!name.isTop) {
      visitEntry(name.top)
    }
    analysis.infos(name) match {
      case meth: Method =>
        visitRoot(meth.name)
      case cls: Class if cls.isModule =>
        val init = cls.name.member(nir.Sig.Ctor(Seq.empty))
        if (hasOriginal(init)) {
          visitRoot(init)
        }
      case _ =>
        ()
    }
  }

  def visitRoot(name: nir.Global.Member): Unit =
    if (shallVisit(name)) {
      pushTodo(name)
    }

  def visitDuplicate(
      name: nir.Global.Member,
      argtys: Seq[nir.Type]
  ): Option[nir.Defn.Define] =
    visitDuplicateTarget(name, argtys).flatMap {
      case (target, _) => maybeDone(target)
    }

  /** The method to call for the given argument types, and its type. Unlike
   *  [[visitDuplicate]], also yields a duplicate that is still being visited.
   */
  def visitDuplicateTarget(
      name: nir.Global.Member,
      argtys: Seq[nir.Type]
  ): Option[(nir.Global.Member, nir.Type.Function)] = {
    mode match {
      case build.Mode.Debug =>
        None
      case _: build.Mode.Release =>
        val origname = originalName(name)
        def boxed(argtys: Seq[nir.Type]) =
          argtys.zip(argumentTypes(origname)).map {
            case (argty, origty) =>
              // The type an allocation of the box has in a signature
              unboxedArgClass(argty, origty).getOrElse(argty)
          }
        val dup = duplicateName(
          name,
          if (unboxedArgsDenied(origname)) boxed(argtys) else argtys
        )
        if (shallVisit(dup)) {
          lazy val boxedArgtys = boxed(argumentTypes(dup))
          def takesUnboxedArgs =
            dup.sig.isDuplicate && boxedArgtys != argumentTypes(dup)
          def reject(reason: String): Unit = {
            log(s"rejected ${dup.show}: $reason")
            dropDone(dup)
          }
          if (!isDone(dup)) {
            visitMethod(dup)
            // A duplicate is judged once, when its visit completes
            maybeDone(dup).foreach { defn =>
              // Passing a box by value pays off only if the callee does not
              // need the object on every path. Otherwise the box would be
              // allocated by each callee it is passed through instead of
              // once by the caller.
              if (allocatesUnboxedArgs(defn))
                reject("allocates a box passed by value")
              // A box passed by value saves an allocation, but each kind of
              // an argument, a primitive or an object, needs its own
              // duplicate of the method. It is not worth it for a method
              // that grows big: the duplicates of it requested from now on
              // take boxes as objects.
              else if (defn.insts.size > optimizerConfig.maxCallerSize &&
                  takesUnboxedArgs) {
                denyUnboxedArgs(origname)
                reject("too big to take a box by value")
              }
            }
          }
          maybeDone(dup) match {
            case Some(defn) =>
              Some((defn.name, defn.ty))
            // A duplicate that was rejected, or one that is still being
            // visited and may be rejected yet
            case None if takesUnboxedArgs =>
              visitDuplicateTarget(origname, boxedArgtys)
            // Recursive call from the duplicate being visited: keep targeting
            // it, so the specialization is not lost below the first level of
            // recursion. Its result type is not known yet, the one of the
            // original method is used instead.
            case None if dup.sig.isDuplicate =>
              val retty = originalFunctionType(dup).ret
              Some((dup, nir.Type.Function(argumentTypes(dup), retty)))
            case None =>
              None
          }
        } else {
          None
        }
    }
  }

  def visitLoop()(implicit ec: ExecutionContext): Future[Unit] = {
    def visit(name: nir.Global.Member): Unit = {
      if (!isDone(name)) {
        visitMethod(name)
      }
    }

    @tailrec def loop(): Unit = popTodo() match {
      case name: nir.Global.Member =>
        visit(name); loop()
      case nir.Global.None =>
        ()
      case name: nir.Global.Top =>
        throw new IllegalStateException(
          s"Unexpected Global.Top in visit loop: ${name}"
        )
    }

    mode match {
      case build.Mode.Debug =>
        Future
          .traverse(allTodo()) { defn => Future(visit(defn)) }
          .map(_ => ())
      case _: build.Mode.Release =>
        Future(loop())
    }
  }

  def visitMethod(name: nir.Global.Member): Unit =
    if (!hasStarted(name)) {
      markStarted(name)
      val origname = originalName(name)
      val origdefn = getOriginal(origname)
      try {
        if (shallOpt(name)) {
          setDone(name, opt(name))
        } else {
          noOpt(origdefn)
          setDone(name, origdefn)
          setDone(origname, origdefn)
        }
      } catch {
        case BailOut(msg) =>
          log(s"failed to expand ${name.show}: $msg")
          val baildefn =
            origdefn.copy(attrs =
              origdefn.attrs.withOpt(nir.Attr.BailOpt(msg))
            )(
              origdefn.pos
            )
          noOpt(origdefn)
          setDone(name, forwarder(name, baildefn).getOrElse(baildefn))
          setDone(origname, baildefn)
          markDenylisted(name)
          markDenylisted(origname)
      }
    }

  /** A definition of the duplicate `name` that calls `target`, the method it is
   *  a duplicate of. A duplicate that failed to optimize needs one: the methods
   *  visited in the meantime may call it already. None if the arguments of the
   *  duplicate can not be passed to `target` as they are.
   */
  private def forwarder(
      name: nir.Global.Member,
      target: nir.Defn.Define
  ): Option[nir.Defn.Define] = {
    val argtys = argumentTypes(name)
    val nir.Type.Function(targetArgtys, retty) = target.ty
    def conforms = argtys.zip(targetArgtys).forall {
      case (argty, targetArgty) => Sub.is(argty, targetArgty)
    }
    if (name == target.name || !conforms) None
    else {
      implicit val pos: nir.SourcePosition = target.pos
      implicit val scopeId: nir.ScopeId = nir.ScopeId.TopLevel
      val fresh = nir.Fresh()
      val params = argtys.map(nir.Val.Local(fresh(), _))
      val result = nir.Val.Local(fresh(), retty)
      val call = nir.Inst.Let(
        result.id,
        nir.Op.Call(
          target.ty,
          nir.Val.Global(target.name, nir.Type.Ptr),
          params
        ),
        nir.Next.None
      )
      val exit = retty match {
        case nir.Type.Nothing => nir.Inst.Unreachable(nir.Next.None)
        case nir.Type.Unit    => nir.Inst.Ret(nir.Val.Unit)
        case _                => nir.Inst.Ret(result)
      }
      Some(
        nir.Defn.Define(
          target.attrs,
          name,
          nir.Type.Function(argtys, retty),
          Seq(nir.Inst.Label(fresh(), params), call, exit)
        )
      )
    }
  }

  def originalName(name: nir.Global.Member): nir.Global.Member = name match {
    case nir.Global.Member(owner, sig) if sig.isDuplicate =>
      val nir.Sig.Duplicate(origSig, argtys) = sig.unmangled: @unchecked
      originalName(nir.Global.Member(owner, origSig))
    case _ =>
      name
  }

  def duplicateName(
      name: nir.Global.Member,
      argtys: Seq[nir.Type]
  ): nir.Global.Member = {
    val orig = originalName(name)
    if (!shallDuplicate(orig, argtys)) orig
    else {
      val origargtys = argumentTypes(name)
      val dupargtys = argtys.zip(origargtys).map {
        case (argty, origty) =>
          // Duplicate argument type should not be
          // less specific than the original declare type.
          val tpe =
            if (Sub.is(argty, origty) || isUnboxedArg(argty, origty)) argty
            else origty
          // Lift Unit to BoxedUnit, only in that form it can be passed as a function argument
          // It would be better to eliminate void arguments, but currently generates lots of problmes
          if (tpe == nir.Type.Unit) nir.Rt.BoxedUnit
          else tpe
      }
      val nir.Global.Member(top, sig) = orig
      nir.Global.Member(top, nir.Sig.Duplicate(sig, dupargtys))
    }
  }

  // Methods whose duplicates do not take boxes by value
  private val unboxedArgsDeniedFor =
    scala.collection.mutable.Set.empty[nir.Global.Member]
  private def unboxedArgsDenied(name: nir.Global.Member): Boolean =
    unboxedArgsDeniedFor.synchronized(unboxedArgsDeniedFor.contains(name))
  private def denyUnboxedArgs(name: nir.Global.Member): Unit =
    unboxedArgsDeniedFor.synchronized(unboxedArgsDeniedFor += name)

  /** Boxes that can be passed to a duplicate by value: the primitive type
   *  identifies the class of the box, so the callee can box it again if it
   *  needs an object. Unsigned, size and pointer boxes are left out, their
   *  primitive type is shared by many box classes.
   */
  private val unboxedArgClasses: Map[nir.Type, nir.Type.Ref] =
    Seq(
      nir.Type.Bool -> "java.lang.Boolean",
      nir.Type.Char -> "java.lang.Character",
      nir.Type.Byte -> "java.lang.Byte",
      nir.Type.Short -> "java.lang.Short",
      nir.Type.Int -> "java.lang.Integer",
      nir.Type.Long -> "java.lang.Long",
      nir.Type.Float -> "java.lang.Float",
      nir.Type.Double -> "java.lang.Double"
    ).map {
      case (ty, cls) => (ty: nir.Type) -> nir.Type.Ref(nir.Global.Top(cls))
    }.toMap

  /** The class of a box passed by value as an argument of type `argty` to a
   *  duplicate of a method declaring a parameter of the type `origty`.
   */
  def unboxedArgClass(
      argty: nir.Type,
      origty: nir.Type
  ): Option[nir.Type.Ref] =
    origty match {
      case _: nir.Type.RefKind =>
        unboxedArgClasses.get(argty).filter(Sub.is(_, origty))
      case _ =>
        None
    }

  def isUnboxedArg(argty: nir.Type, origty: nir.Type): Boolean =
    unboxedArgClass(argty, origty).isDefined

  /** Does the duplicate allocate a box of an argument passed by value? The
   *  caller still holds the box and may allocate it later as well, a single
   *  boxing would then yield two objects. The box has to be allocated once, by
   *  the caller, also not to be allocated by each callee it is passed through.
   */
  private def allocatesUnboxedArgs(defn: nir.Defn.Define): Boolean =
    defn.name.sig.isDuplicate && {
      val origname = originalName(defn.name)
      val nir.Inst.Label(_, params) = defn.insts.head: @unchecked
      val unboxed = params
        .zip(argumentTypes(origname))
        .collect {
          case (param, origty) if isUnboxedArg(param.ty, origty) => param.id
        }
        .toSet
      unboxed.nonEmpty && !comparesBoxes(origname) && {
        // The values of the boxes, also once merged with other values
        val values = scala.collection.mutable.Set.empty[nir.Local] ++= unboxed
        val labels = defn.insts.collect {
          case nir.Inst.Label(id, params) => id -> params
        }.toMap
        val jumps =
          scala.collection.mutable.UnrolledBuffer.empty[nir.Next.Label]
        new nir.Traverse {
          override def onNext(next: nir.Next): Unit = next match {
            case next: nir.Next.Label => jumps += next
            case _                    => super.onNext(next)
          }
        }.onInsts(defn.insts)
        var changed = true
        while (changed) {
          changed = false
          jumps.foreach {
            case nir.Next.Label(id, args) =>
              labels(id).zip(args).foreach {
                case (param, nir.Val.Local(arg, _)) if values.contains(arg) =>
                  changed ||= values.add(param.id)
                case _ => ()
              }
          }
        }
        defn.insts.exists {
          case nir.Inst.Let(_, nir.Op.Box(_, nir.Val.Local(id, _)), _) =>
            values.contains(id)
          case _ =>
            false
        }
      }
    }

  /** The equality tests of `BoxesRunTime` allocate a box only to pass it to
   *  `equals` of the other operand when that is not a box of a primitive, where
   *  its identity does not matter.
   */
  private def comparesBoxes(name: nir.Global.Member): Boolean = {
    val nir.Global.Top(owner) = name.owner
    (owner == "scala.runtime.BoxesRunTime" ||
      owner == "scala.runtime.BoxesRunTime$") &&
      (name.sig.unmangled match {
        case nir.Sig.Method(id, _, _) => id.startsWith("equals")
        case _                        => false
      })
  }

  /** The types of the arguments in the signature of a duplicate: an exact class
   *  of a virtual allocation, or a primitive type when the argument is a box
   *  that was not allocated yet and can be passed by value. A box the callee
   *  could reach also through another argument has to stay the same object as
   *  there.
   */
  def duplicateArgumentTypes(
      values: Seq[nir.Val]
  )(implicit state: State): Seq[nir.Type] = {
    def shared(idx: Int, addr: Addr): Boolean = {
      val others = values.patch(idx, Nil, 1)
      others.exists(_.isInstanceOf[nir.Val.Virtual]) &&
        state.heapClosure(others).contains(addr)
    }
    values.zipWithIndex.map {
      case (value @ nir.Val.Virtual(addr), idx) =>
        value match {
          case UnboxedArg(_, primty) if !shared(idx, addr) => primty
          case VirtualRef(_, cls, _)                       => cls.ty
          case DelayedRef(op)                              => op.resty
          case _                                           => value.ty
        }
      case (value, _) =>
        value.ty
    }
  }

  /** The value of a box that can be passed by value, and its type */
  object UnboxedArg {
    def unapply(
        value: nir.Val
    )(implicit state: State): Option[(nir.Val, nir.Type)] =
      value match {
        case VirtualRef(BoxKind, cls, Array(prim)) =>
          val primty = prim match {
            case InstanceRef(ty) => ty
            case _               => prim.ty
          }
          if (unboxedArgClasses.get(primty).exists(_.name == cls.name))
            Some((prim, primty))
          else None
        case _ =>
          None
      }
  }

  def argumentTypes(name: nir.Global.Member): Seq[nir.Type] = name match {
    case nir.Global.Member(_, sig) if sig.isDuplicate =>
      val nir.Sig.Duplicate(_, argtys) = sig.unmangled: @unchecked
      argtys
    case _ =>
      val nir.Type.Function(argtys, _) =
        analysis.infos(name).asInstanceOf[Method].ty: @unchecked
      argtys
  }

  def originalFunctionType(name: nir.Global.Member): nir.Type.Function =
    name match {
      case nir.Global.Member(owner, sig) if sig.isDuplicate =>
        val nir.Sig.Duplicate(base, _) = sig.unmangled: @unchecked
        originalFunctionType(nir.Global.Member(owner, base))
      case _ =>
        analysis.infos(name).asInstanceOf[Method].ty
    }

}
