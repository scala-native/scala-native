package scala.scalanative
package linker

/** Synthesizes classes implementing `nir.Op.Lambda`, see docs/contrib/nir.md */
private[scalanative] object LambdaClasses {

  /** Whether each implementation gets a subclass of its shape class: embedding
   *  it when optimizing for speed, calling it for debuggers otherwise.
   */
  def isSpecializing(config: build.Config): Boolean =
    embedsImplementation(config) ||
      config.compilerConfig.sourceLevelDebuggingConfig.enabled

  def embedsImplementation(config: build.Config): Boolean =
    config.compilerConfig.mode match {
      case build.Mode.ReleaseFast | build.Mode.ReleaseFull => true
      case _                                               => false
    }

  /** Only generic classes call the implementation through the `fn` field */
  def usesImplField(cls: Class): Boolean =
    cls.lambdaDescriptor.exists(_.genericClassName == cls.name)

  /** Class instantiated by `Op.Lambda`, specialized for `impl` if available */
  def classOf(
      analysis: ReachabilityAnalysis.Result,
      desc: nir.LambdaDescriptor,
      impl: nir.Global
  ): Class = {
    // Interflow evaluates a lambda many times, its class name is built once
    val cached = analysis.lambdaClasses.lookup(impl)
    if (cached != null && hasShapeOf(cached, desc)) cached
    else {
      val cls = resolveClass(analysis, desc, impl)
      analysis.lambdaClasses.update(impl, cls)
      cls
    }
  }

  private def hasShapeOf(cls: Class, desc: nir.LambdaDescriptor): Boolean =
    cls.lambdaDescriptor.exists(_.shape == desc.shape)

  private def resolveClass(
      analysis: ReachabilityAnalysis.Result,
      desc: nir.LambdaDescriptor,
      impl: nir.Global
  ): Class = {
    // Only classes Reach synthesized for this descriptor and implementation
    def synthesized(name: nir.Global.Top, implOf: Class => Boolean) =
      analysis.infos.get(name) match {
        case Some(cls: Class) if hasShapeOf(cls, desc) && implOf(cls) =>
          Some(cls)
        case _ => None
      }
    val specialized = impl match {
      case impl: nir.Global.Member =>
        synthesized(
          desc.specializedClassName(impl),
          _.lambdaImpl.contains(impl)
        )
      case _ => None
    }
    specialized
      .orElse(synthesized(desc.genericClassName, _.lambdaImpl.isEmpty))
      .getOrElse(
        throw new LinkingException(
          s"No class for lambda ${desc.className.show}"
        )
      )
  }

  /** Abstract class of the shape holding the captures */
  def synthesize(desc: nir.LambdaDescriptor): Seq[nir.Defn] = {
    implicit val pos: nir.SourcePosition = nir.SourcePosition.NoPosition
    val cls = nir.Defn.Class(
      attrs = nir.Attrs.None.withIsAbstract(true),
      name = desc.className,
      parent = Some(nir.Rt.Object.name),
      traits = desc.traits
    )
    val captureFields = desc.captureTypes.zip(desc.captureFields).map {
      case (ty, fld) => nir.Defn.Var(nir.Attrs.None, fld, ty, nir.Val.Zero(ty))
    }
    cls +: captureFields
  }

  /** Subclass of the shape class calling implementations through `fn` */
  def synthesizeGeneric(desc: nir.LambdaDescriptor): Seq[nir.Defn] = {
    implicit val pos: nir.SourcePosition = nir.SourcePosition.NoPosition
    implicit val scopeId: nir.ScopeId = nir.ScopeId.TopLevel
    val name = desc.genericClassName
    val cls = nir.Defn.Class(
      attrs = nir.Attrs.None,
      name = name,
      parent = Some(desc.className),
      traits = Nil
    )
    val implField =
      nir.Defn.Var(nir.Attrs.None, desc.implField, nir.Type.Ptr, nir.Val.Null)
    val methods = (desc.sam +: desc.bridges).map { sig =>
      bridgeMethod(desc, name, sig) { (buf, self, args) =>
        val impl =
          buf.fieldload(nir.Type.Ptr, self, desc.implField, nir.Next.None)
        callImpl(buf, desc, impl, self, args)
      }
    }
    cls +: implField +: methods
  }

  /** Subclass of the shape class calling (or embedding) `impl` directly */
  def synthesizeSpecialized(
      desc: nir.LambdaDescriptor,
      impl: nir.Global.Member,
      implDefn: Option[nir.Defn.Define],
      embed: Boolean
  )(implicit pos: nir.SourcePosition): Seq[nir.Defn] = {
    implicit val scopeId: nir.ScopeId = nir.ScopeId.TopLevel
    val name = desc.specializedClassName(impl)
    val cls = nir.Defn.Class(
      attrs = nir.Attrs.None,
      name = name,
      parent = Some(desc.className),
      traits = Nil
    )

    implicit val fresh: nir.Fresh = nir.Fresh()
    val buf = new nir.InstructionBuilder()
    val selfTy = nir.Type.Ref(name)
    val self = nir.Val.Local(fresh(), selfTy)
    val params = desc.samParamTypes.map(nir.Val.Local(fresh(), _))
    buf.label(fresh(), self +: params)
    val implVal = nir.Val.Global(impl, nir.Type.Ptr)
    def callDirect(
        b: nir.InstructionBuilder,
        self: nir.Val,
        args: Seq[nir.Val]
    ) =
      callImpl(b, desc, implVal, self, args)
    val embedded =
      implDefn.filter(d => embed && !d.attrs.isExtern && d.insts.nonEmpty)
    val debugInfo = embedded match {
      case Some(defn) =>
        val captures = loadCaptures(buf, desc, self)
        val offset = fresh().id + 1
        val nir.Inst.Label(implEntry, implParams) = defn.insts.head: @unchecked
        val entryIsJumpTarget =
          nir.ControlFlow.Graph(defn.insts).entry.inEdges.nonEmpty
        if (entryIsJumpTarget) {
          buf.jump(
            nir.Next.Label(nir.Local(implEntry.id + offset), captures ++ params)
          )
          buf ++= shiftLocals(defn.insts, offset, nir.LocalMap.empty)
        } else {
          // Merge entry block of the implementation into the SAM entry block,
          // avoids jumps which might be treated as potential loops
          val subst = nir.LocalMap.empty[nir.Val]
          val values = (captures ++ params).iterator
          implParams.foreach { p =>
            subst(nir.Local(p.id.id + offset)) = values.next()
          }
          buf ++= shiftLocals(defn.insts.tail, offset, subst)
        }
        defn.debugInfo.copy(localNames = defn.debugInfo.localNames.map {
          case (local, name) => nir.Local(local.id + offset) -> name
        })
      case None =>
        buf.ret(callDirect(buf, self, params))
        nir.Defn.Define.DebugInfo.empty
    }
    val attrs = embedded.fold(nir.Attrs.None) { defn =>
      nir.Attrs.None
        .withIsLinktimeResolved(defn.attrs.isLinktimeResolved)
        .withIsUsingIntrinsics(defn.attrs.isUsingIntrinsics)
    }
    val sam = nir.Defn.Define(
      attrs = attrs,
      name = name.member(desc.sam),
      ty = nir.Type.Function(selfTy +: desc.samParamTypes, desc.samResultType),
      insts = buf.toSeq,
      debugInfo = debugInfo
    )
    val bridges = (desc.bridges ++ desc.reflectiveSig)
      .map(bridgeMethod(desc, name, _)(callDirect))
    cls +: sam +: bridges
  }

  private def callImpl(
      buf: nir.InstructionBuilder,
      desc: nir.LambdaDescriptor,
      impl: nir.Val,
      self: nir.Val,
      args: Seq[nir.Val]
  )(implicit pos: nir.SourcePosition, scopeId: nir.ScopeId): nir.Val =
    buf.call(
      desc.implType,
      impl,
      loadCaptures(buf, desc, self) ++ args,
      nir.Next.None
    )

  private def loadCaptures(
      buf: nir.InstructionBuilder,
      desc: nir.LambdaDescriptor,
      self: nir.Val
  )(implicit pos: nir.SourcePosition, scopeId: nir.ScopeId): Seq[nir.Val] =
    desc.captureTypes.zip(desc.captureFields).map {
      case (ty, fld) => buf.fieldload(ty, self, fld, nir.Next.None)
    }

  /** Method `sig` of `owner` adapting arguments and result of `callImpl` */
  private def bridgeMethod(
      desc: nir.LambdaDescriptor,
      owner: nir.Global.Top,
      sig: nir.Sig
  )(
      callImpl: (nir.InstructionBuilder, nir.Val, Seq[nir.Val]) => nir.Val
  )(implicit pos: nir.SourcePosition): nir.Defn.Define = {
    implicit val scopeId: nir.ScopeId = nir.ScopeId.TopLevel
    implicit val fresh: nir.Fresh = nir.Fresh()
    val buf = new nir.InstructionBuilder()
    val (paramTypes, resultType) = nir.LambdaDescriptor.methodTypes(sig)
    val selfTy = nir.Type.Ref(owner)
    val self = nir.Val.Local(fresh(), selfTy)
    val params = paramTypes.map(nir.Val.Local(fresh(), _))
    buf.label(fresh(), self +: params)
    val args = params.zip(desc.samParamTypes).map {
      case (param, ty) => adapt(buf, param, ty)
    }
    buf.ret(adapt(buf, callImpl(buf, self, args), resultType))
    nir.Defn.Define(
      attrs = nir.Attrs.None.withInlineHint(nir.Attr.AlwaysInline),
      name = owner.member(sig),
      ty = nir.Type.Function(selfTy +: paramTypes, resultType),
      insts = buf.toSeq
    )
  }

  private def adapt(buf: nir.InstructionBuilder, value: nir.Val, to: nir.Type)(
      implicit
      pos: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): nir.Val = (value.ty, to) match {
    case (from, _) if from == to => value
    // Unit is a reference, boxed when lowered if a reference is expected
    case (_, nir.Type.Unit) | (nir.Type.Unit, _)    => nir.Val.Unit
    case (_: nir.Type.RefKind, _: nir.Type.RefKind) =>
      if (to == nir.Rt.Object) value else buf.as(to, value, nir.Next.None)
    case (from, _: nir.Type.RefKind) =>
      buf.box(nir.LambdaDescriptor.boxTypes(from), value, nir.Next.None)
    case (_, prim) =>
      buf.unbox(nir.LambdaDescriptor.boxTypes(prim), value, nir.Next.None)
  }

  /** Adds `offset` to all locals, then replaces those in `subst` */
  private def shiftLocals(
      insts: Seq[nir.Inst],
      offset: Long,
      subst: nir.LocalMap[nir.Val]
  ): Seq[nir.Inst] = {
    def shift(local: nir.Local) = nir.Local(local.id + offset)
    def shiftVal(v: nir.Val.Local) = nir.Val.Local(shift(v.id), v.ty)
    val transform = new nir.Transform {
      override def onVal(value: nir.Val): nir.Val = value match {
        case v: nir.Val.Local =>
          val shifted = shift(v.id)
          val replaced = subst.getOrNull(shifted)
          if (replaced != null) replaced else nir.Val.Local(shifted, v.ty)
        case _ => super.onVal(value)
      }
      override def onNext(next: nir.Next): nir.Next = next match {
        case nir.Next.Label(id, args) =>
          nir.Next.Label(shift(id), args.map(onVal))
        case nir.Next.Unwind(exc, next) =>
          nir.Next.Unwind(shiftVal(exc), onNext(next))
        case nir.Next.Case(value, next) =>
          nir.Next.Case(onVal(value), onNext(next))
        case other => other
      }
    }
    insts.map {
      case inst @ nir.Inst.Label(id, params) =>
        nir.Inst.Label(shift(id), params.map(shiftVal))(inst.pos)
      case inst @ nir.Inst.Let(id, op, unwind) =>
        nir.Inst.Let(shift(id), transform.onOp(op), transform.onNext(unwind))(
          inst.pos,
          inst.scopeId
        )
      case inst => transform.onInst(inst)
    }
  }
}
