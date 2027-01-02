package scala.scalanative.nscplugin

import dotty.tools._
import dotty.tools.dotc._
import dotty.tools.dotc.ast.tpd._
import dotty.tools.dotc.plugins.PluginPhase
import dotty.tools.dotc.transform.{SeqLiterals, ValueClasses}

import scala.scalanative.nscplugin.CompilerCompat.SymUtils.{
  isScalaStatic, isVolatile, setter
}

import NirGenUtil.ContextCached

/** This phase does:
 *    - handle TypeApply -> Apply conversion for intrinsic methods
 */
object PostInlineNativeInterop {
  val name = "scalanative-prepareInterop-postinline"
  private val LayoutEvidence =
    new dotc.util.Property.Key[Map[dotc.core.Types.Type, dotc.ast.tpd.Tree]]
}

class PostInlineNativeInterop
    extends PluginPhase
    with VarHandleInterop
    with AtomicInterop {

  import core.Constants._
  import core.Contexts._
  import core.Definitions
  import core.Flags._
  import core.NameOps._
  import core.Names._
  import core.StdNames._
  import core.Symbols._
  import core.Types._

  override val runsAfter = Set(transform.Inlining.name, PrepNativeInterop.name)
  override val runsBefore = Set(transform.FirstTransform.name)
  override def allowsImplicitSearch: Boolean = true
  val phaseName = PostInlineNativeInterop.name
  override def description: String = "prepare ASTs for Native interop"

  override def prepareForApply(tree: Apply)(using Context): Context =
    tree match {
      case Apply(TypeApply(fun, List(layoutType, _)), List(tag, _))
          if fun.symbol == defnNir.IntrinsicsInternal_withLayoutTag =>
        val evidence = ctx
          .property(PostInlineNativeInterop.LayoutEvidence)
          .getOrElse(Map.empty)
        ctx.fresh.setProperty(
          PostInlineNativeInterop.LayoutEvidence,
          evidence.updated(layoutType.tpe, tag)
        )
      case _ => ctx
    }

  override def prepareForBlock(tree: Block)(using Context): Context = {
    tree.stats.foreach(discardVarHandleResult)
    layoutScope(tree.stats)
  }

  override def prepareForDefDef(tree: DefDef)(using Context): Context =
    layoutScope(tree.paramss.flatten)

  override def prepareForInlined(tree: Inlined)(using Context): Context =
    layoutScope(tree.bindings)

  private def layoutScope(trees: List[Tree])(using Context): Context = {
    // Post-typer traversal retains owners and imports, but not local implicit scopes.
    val scope = core.Scopes.newScope
    trees.foreach {
      case tree: DefTree if tree.symbol.exists => scope.enter(tree.symbol)
      case _                                   => ()
    }
    ctx.fresh.setScope(scope)
  }

  private def tagLayout(tpe: Type, member: String, tree: Tree)(using
      Context
  ): Tree = {
    val tagClass = requiredClass("scala.scalanative.unsafe.Tag")
    val expected = tagClass.typeRef.appliedTo(tpe)
    // Mini-phase transform hooks execute in the next phase's context.
    val searchCtx = ctx.withPhase(this)
    val evidence = ctx
      .property(PostInlineNativeInterop.LayoutEvidence)
      .flatMap(_.get(tpe))
      .getOrElse(
        searchCtx.typer.inferImplicitArg(expected, tree.span)(using searchCtx)
      )
    if (evidence.tpe.isError) {
      report.error(
        s"Cannot determine native layout of ${tpe.show}: an implicit ${expected.show} is required",
        tree.srcPos
      )
      tree
    } else {
      // This phase runs after inlining; newly resolved inline givens still need expansion.
      val inliner = new TreeMap {
        override def transform(tree: Tree)(using Context): Tree = {
          val transformed = super.transform(tree)
          if (inlines.Inlines.needsInlining(transformed))
            inlines.Inlines.inlineCall(transformed)
          else transformed
        }
      }
      val expandedEvidence = transformAllDeep(
        inliner.transform(evidence)(using ctx.withPhase(ctx.base.inliningPhase))
      )
      ref(defnNir.Intrinsics_castIntToRawSizeUnsigned)
        .appliedTo(expandedEvidence.select(termName(member)))
        .withSpan(tree.span)
    }
  }

  override def prepareForUnit(tree: Tree)(using Context): Context = {
    new AtomicEscapeCheck().traverse(tree)
    ctx
  }

  override def transformSelect(tree: Select)(using Context): Tree =
    if (!isAtomicVariable(tree) || inlines.Inlines.inInlineMethod) tree
    else rewriteAtomicVariable(tree)

  override def transformApply(tree: Apply)(using Context): Tree = {
    // Inline definitions are also visited when compiling their defining library.
    // Resolve their layout only after expansion at a call site.
    if (inlines.Inlines.inInlineMethod) return tree
    val defnNir = this.defnNir
    if (tree.fun.symbol == defnNir.IntrinsicsInternal_withLayoutTag)
      return tree.args(1)
    def dealiasTypeMapper = DealiasTypeMapper()

    // Attach exact type information to the AST to preserve the type information
    // during the type erase phase and refer to it in the NIR generation phase.
    tree match
      case app @ Apply(fun, args)
          if defnNir.VarHandleAvailable && fun.symbol == defnNir.MethodHandlesLookup_findVarHandle =>
        rewriteVarHandleLookup(app, args, isStatic = false)

      case app @ Apply(fun, args)
          if defnNir.VarHandleAvailable && fun.symbol == defnNir.MethodHandlesLookup_findStaticVarHandle =>
        rewriteVarHandleLookup(app, args, isStatic = true)

      case app @ Apply(fun, args)
          if defnNir.VarHandleAvailable && fun.symbol.exists && fun.symbol.owner == defnNir.VarHandleClass =>
        rewriteVarHandleAccess(
          app,
          fun.symbol,
          args
        )

      case app @ Apply(fun, args)
          if fun.symbol == defnNir.AtomicIntegerFieldUpdater_newUpdater =>
        rewriteAtomicFieldUpdater(
          app = app,
          args = args,
          factory = defnNir.AtomicFieldUpdater_createIntegerFieldUpdater,
          expectedPrimitiveType = Some(defn.IntType)
        )

      case app @ Apply(fun, args)
          if fun.symbol == defnNir.AtomicLongFieldUpdater_newUpdater =>
        rewriteAtomicFieldUpdater(
          app = app,
          args = args,
          factory = defnNir.AtomicFieldUpdater_createLongFieldUpdater,
          expectedPrimitiveType = Some(defn.LongType)
        )

      case app @ Apply(fun, args)
          if fun.symbol == defnNir.AtomicReferenceFieldUpdater_newUpdater =>
        rewriteAtomicFieldUpdater(
          app = app,
          args = args,
          factory = defnNir.AtomicFieldUpdater_createReferenceFieldUpdater,
          expectedPrimitiveType = None
        )

      case app @ Apply(TypeApply(fun, tArgs), args)
          if fun.symbol.exists && fun.symbol.owner == defnNir.GenericSimdIntrinsicsClass =>
        rewriteSimdIntrinsic(app, fun.symbol, tArgs.map(_.tpe), args)

      case app @ Apply(TypeApply(fun, tArgs), List(lambda))
          if defnNir.CFuncPtr_fromScalaFunction.contains(fun.symbol) =>
        val tys = tArgs.map(t => dealiasTypeMapper(t.tpe))
        lambda
          .foreachSubTree {
            case tree @ Select(This(_), _)
                if !tree.symbol.owner.isStaticOwner =>
              report.error(
                s"CFuncPtr lambda can only refer to statically reachable symbols, but it's using ${tree.symbol.showLocated}",
                tree.srcPos
              )
            case _ => ()
          }

        app.withAttachment(NirDefinitions.NonErasedTypes, tys)

      case Apply(fun, args) if defnNir.CFuncPtr_apply.contains(fun.symbol) =>
        val paramTypes =
          args.map(a => dealiasTypeMapper(a.tpe)) :+
            dealiasTypeMapper(tree.tpe.finalResultType)
        fun match {
          case Select(Inlined(_, _, ext), _) =>
            // Apply(Select(Inlined(_,_,_),_),_) would not preserve the attachment, use the receiver as a carrier
            fun.putAttachment(NirDefinitions.NonErasedTypes, paramTypes)
            tree
          case _ => ()
        }
        tree.withAttachment(NirDefinitions.NonErasedTypes, paramTypes)

      case Apply(fun, args)
          if defnNir.Intrinsics_stackallocAlts.contains(fun.symbol) =>
        val originalType = fun.asInstanceOf[TypeApply].args.head.tpe
        val layoutType = dealiasTypeMapper(originalType)
        if (layoutType.isAny || layoutType.isNothingType || layoutType.isNullType) {
          report.error(
            s"Stackalloc requires concrete type but ${layoutType.show} found",
            tree.srcPos
          )
          return tree
        }
        if (!hasLayout(layoutType)) {
          val elemSize = tagLayout(originalType, "size", tree)
          if (elemSize eq tree) return tree
          val count = args.headOption.getOrElse(
            ref(defnNir.Intrinsics_castIntToRawSizeUnsigned).appliedTo(
              Literal(Constant(1))
            )
          )
          // Equivalent to the:
          // q"""{
          //   val nativeElements = $count
          //   val nativeByteCount = Intrinsics.castLongToRawSize(
          //     Intrinsics.castRawSizeToLongUnsigned($elemSize) *
          //       Intrinsics.castRawSizeToLongUnsigned(nativeElements)
          //   )
          //   Intrinsics.stackalloc[Byte](nativeByteCount)
          // }"""
          // format: off
          val toLong = defnNir.IntrinsicsModule.requiredMethod("castRawSizeToLongUnsigned")
          val elements = newSymbol(ctx.owner, termName("nativeElements"), Synthetic, count.tpe.widen).asTerm
          val bytes = ref(toLong).appliedTo(elemSize).select(defn.Long_*).appliedTo(ref(toLong).appliedTo(ref(elements)))
          val rawBytes = ref(defnNir.IntrinsicsModule.requiredMethod("castLongToRawSize")).appliedTo(bytes)
          val byteCount = newSymbol(ctx.owner, termName("nativeByteCount"), Synthetic, rawBytes.tpe).asTerm
          val allocation = ref(defnNir.Intrinsics_stackallocAlts.find(_.info.paramInfoss.flatten.nonEmpty).get)
            .appliedToType(defn.ByteType).appliedTo(ref(byteCount))
            .withAttachment(NirDefinitions.NonErasedType, defn.ByteType).withSpan(tree.span)
          return Block(List(ValDef(elements, count), ValDef(byteCount, rawBytes)), allocation).withSpan(tree.span)
          // format: on
        }
        val tpe = fun match {
          case TypeApply(_, Seq(argTpe)) => dealiasTypeMapper(argTpe.tpe)
        }
        tree.withAttachment(NirDefinitions.NonErasedType, tpe)

      case Apply(fun, args)
          if fun.symbol.isExtern && fun.symbol.usesVariadicArgs =>
        args
          .collectFirst {
            case SeqLiteral(args, _)           => args
            case Typed(SeqLiteral(args, _), _) => args
          }
          .toList
          .flatten
          .foreach { varArg =>
            varArg.pushAttachment(
              NirDefinitions.VarArgType,
              dealiasTypeMapper(varArg.typeOpt.widenDealias)
            )
          }
        tree

      case _ => tree

  }

  override def transformDefDef(tree: DefDef)(using Context): Tree = {
    checkVectorShape(tree)
    tree
  }

  override def transformValDef(tree: ValDef)(using Context): Tree = {
    checkVectorShape(tree)
    tree
  }

  /** Reports vectors that would be represented by an object. Some versions of
   *  the compiler accept shapes that are not supported.
   */
  private def checkVectorShape(tree: ValOrDefDef)(using Context): Unit = {
    val tpe = tree.tpt.tpe
    if (defnNir.hasUnknownShape(tpe) &&
        !tree.symbol.ownersIterator.exists(_.is(Inline)))
      report.error(SimdOps.Messages.unknownShape(tpe.show), tree.srcPos)
  }

  /** Replaces a call of an operation on vectors of any shape with the method of
   *  `runtime.SimdIntrinsics` or `runtime.SimdFunctions` for the shape known
   *  after inlining. Types are not erased yet, so neither vectors nor lanes are
   *  passed as objects.
   */
  private def rewriteSimdIntrinsic(
      app: Apply,
      sym: Symbol,
      tArgs: List[Type],
      args: List[Tree]
  )(using Context): Tree = {
    val classes = tArgs.map(defnNir.simdClass)
    tArgs.zip(classes).collectFirst {
      case (tpe, None) if defnNir.isSimdType(tpe) => tpe
    } match {
      case Some(tpe) =>
        report.error(SimdOps.Messages.unknownShape(tpe.show), app.srcPos)
        app
      case None => selectSimdIntrinsic(app, sym, classes, args)
    }
  }

  /** @param classes
   *    value class of each type argument, if it is a vector
   */
  private def selectSimdIntrinsic(
      app: Apply,
      sym: Symbol,
      classes: List[Option[ClassSymbol]],
      args: List[Tree]
  )(using Context): Tree = {
    def shape(cls: ClassSymbol) =
      cls.name.toString.stripPrefix(SimdOps.BoxedPrefix)
    def variadic(tree: Tree): List[Tree] = strip(tree) match {
      case SeqLiteral(elems, _) => elems
      case _                    => tree :: Nil
    }

    val op = sym.name.toString
    val known = classes.flatten
    val MethodTpe(_, paramTypes, _) = sym.info.resultType: @unchecked
    // Arguments, underlying values of the ones that are vectors
    val operands = args.zip(paramTypes).flatMap {
      case (arg, tpe: TypeParamRef) =>
        classes(tpe.paramNum) match {
          case Some(cls) =>
            val underlying = ValueClasses.valueClassUnbox(cls)
            arg.asInstance(cls.typeRef).select(underlying) :: Nil
          case None => arg :: Nil
        }
      case (arg, tpe) if tpe.isRepeatedParam => variadic(arg)
      case (arg, _)                          => arg :: Nil
    }
    def isRaw(tpe: Type) =
      defnNir.RawSimdTypes.contains(tpe.widenDealias.typeSymbol)
    // Functions come first, they use intrinsics where these are good enough
    def find(name: String): Option[Symbol] =
      List(defnNir.SimdFunctionsClass, defnNir.SimdIntrinsicsClass)
        .flatMap(_.info.decl(termName(name)).alternatives)
        .map(_.symbol)
        .find(_.info.firstParamTypes.zip(operands).forall { (param, arg) =>
          !isRaw(arg.tpe) ||
          param.typeSymbol == arg.tpe.widenDealias.typeSymbol
        })

    if (op == "reinterpret" && known.distinct.size == 1)
      args.head.asInstance(app.tpe)
    else
      // Operations that types of parameters do not tell apart have the shape of
      // the result in their names
      find(op).orElse(
        known.lastOption.flatMap(cls => find(op + shape(cls)))
      ) match {
        case Some(target)
            if target.info.firstParamTypes.size == operands.size =>
          val adapted =
            operands.zip(target.info.firstParamTypes).map { (arg, param) =>
              if (arg.tpe <:< param) arg
              else arg.asInstance(param)
            }
          val result = ref(target).appliedToTermArgs(adapted).withSpan(app.span)
          defnNir.SimdClassOf.get(result.tpe.widenDealias.typeSymbol) match {
            case Some(cls) =>
              New(cls.typeRef, result :: Nil)
                .withSpan(app.span)
                .asInstance(app.tpe)
            case None => result.asInstance(app.tpe)
          }
        case Some(target) =>
          val lanes = target.info.firstParamTypes.count(_ =:= defn.IntType)
          report.error(
            SimdOps.Messages.wrongNumberOfLanes(shape(known.head), lanes),
            app.srcPos
          )
          app
        case None =>
          report.error(
            SimdOps.Messages.unsupportedOperation(op, known.map(shape)),
            app.srcPos
          )
          app
      }
  }

  /* Rewrites generic java.util.concurrent.atomic.Atomic*FieldUpdater.newUpdater to call the intrinsic implementation:
   * scala.scalanative.runtime.AtomicFieldUpdater.createIntegerFieldUpdater[T]((atomicFieldTarget: AnyRef) =>
   *   Intrinsics.classFieldRawPtr[Test](atomicFieldTarget.asInstanceOf[Test], "x"))
   * using NativeVarHandle.FieldBinding so the SAM returns an unboxed RawPtr instead of a boxed Ptr.
   */
  private def rewriteAtomicFieldUpdater(
      app: Apply,
      args: List[Tree],
      factory: Symbol,
      expectedPrimitiveType: Option[Type]
  )(using Context): Tree = {
    def fail(message: String, tree: Tree = app): Tree = {
      report.error(message, tree.srcPos)
      app
    }
    def stripNullType(tpe: Type): Type = tpe.dealias match {
      case bounds: TypeBounds              => bounds
      case OrType(t1, t2) if t1.isNullType => stripNullType(t2)
      case OrType(t1, t2) if t2.isNullType => stripNullType(t1)
      case other                           =>
        other.widenDealias match {
          case OrType(t1, t2) if t1.isNullType => stripNullType(t2)
          case OrType(t1, t2) if t2.isNullType => stripNullType(t1)
          case widened                         => widened
        }
    }
    val getClass = defn.ObjectClass.requiredMethod(nme.getClass_)
    def classLiteral(tree: Tree, allowGetClass: Boolean): Option[Type] =
      tree match {
        // classOf[T]
        case Literal(c) if c.tag == ClazzTag =>
          Some(stripNullType(c.typeValue))
        // classOf[T]
        case TypeApply(fun, List(tpe)) if fun.symbol == defn.Predef_classOf =>
          Some(stripNullType(tpe.tpe))
        // receiver.getClass
        case Apply(TypeApply(Select(receiver, _), _), Nil)
            if tree.symbol == getClass =>
          val receiverType = stripNullType(receiver.tpe)
          if allowGetClass || receiverType.typeSymbol.is(Final) then
            Some(receiverType)
          else None
        // classOf[T].asInstanceOf[Class[...]] or receiver.getClass (with compiler-inserted $asInstanceOf$)
        case TypeApply(Select(inner, selName), List(castTpt))
            if (tree.symbol == defn.Any_asInstanceOf || selName.toString == "$asInstanceOf$") &&
              stripNullType(castTpt.tpe).derivesFrom(defn.ClassClass) =>
          classLiteral(inner, allowGetClass)
        // (classOf[T]: Class[_]) or (receiver.getClass: Class[_])
        case Typed(inner, _)     => classLiteral(inner, allowGetClass)
        case Inlined(_, _, body) => classLiteral(body, allowGetClass)
        case Block(_, expr)      => classLiteral(expr, allowGetClass)
        // Any other expression is not statically resolvable.
        case _ => None
      }
    def isPureClassToken(tree: Tree): Boolean = tree match {
      case Literal(c) if c.tag == ClazzTag =>
        true
      case TypeApply(fun, List(_)) if fun.symbol == defn.Predef_classOf =>
        isPurePath(fun)
      case Apply(TypeApply(Select(receiver, _), _), Nil)
          if tree.symbol == getClass =>
        receiver match {
          case _: This | _: Super => true
          case _                  => false
        }
      case TypeApply(Select(inner, selName), List(castTpt))
          if (tree.symbol == defn.Any_asInstanceOf || selName.toString == "$asInstanceOf$") &&
            stripNullType(castTpt.tpe).derivesFrom(defn.ClassClass) =>
        isPureClassToken(inner)
      case Typed(inner, _) =>
        isPureClassToken(inner)
      case Inlined(_, bindings, expansion) =>
        bindings.isEmpty && isPureClassToken(expansion)
      case _ =>
        false
    }
    // A cast that only restates the static type of its class token, e.g.
    // classOf[Node[?]].asInstanceOf[Class[Node[?]]], promises nothing beyond
    // the uncast token, so it does not enable the stricter bounds check.
    // Neither does the cast the compiler itself inserts around getClass calls.
    def isGetClassCall(tree: Tree): Boolean = tree match {
      case Apply(TypeApply(Select(_, _), _), Nil) => tree.symbol == getClass
      case _                                      => false
    }
    def hasClassCast(tree: Tree): Boolean = tree match {
      case TypeApply(Select(inner, selName), List(castTpt))
          if (tree.symbol == defn.Any_asInstanceOf || selName.toString == "$asInstanceOf$") &&
            stripNullType(castTpt.tpe).derivesFrom(defn.ClassClass) =>
        val compilerInserted =
          selName.toString == "$asInstanceOf$" && isGetClassCall(inner)
        val restatesType =
          stripNullType(castTpt.tpe) =:= stripNullType(inner.tpe)
        (!compilerInserted && !restatesType) || hasClassCast(inner)
      case Typed(inner, _)     => hasClassCast(inner)
      case Inlined(_, _, body) => hasClassCast(body)
      case Block(_, expr)      => hasClassCast(expr)
      case _                   => false
    }
    def castsGetClass(tree: Tree): Boolean = tree match {
      case TypeApply(Select(inner, _), _) => castsGetClass(inner)
      case Typed(inner, _)                => castsGetClass(inner)
      case _                              => isGetClassCall(tree)
    }

    def matchesName(symbol: Symbol, name: String) =
      symbol.name.mangledString == name || symbol.name.toString == name ||
        symbol.name.unexpandedName.toString == name

    val fieldName = args.lastOption.flatMap {
      case Literal(c) if c.tag == StringTag => Some(c.stringValue)
      case _                                => None
    }.match {
      case Some(name) => name
      case None       =>
        return fail(
          "Atomic field updater field name must be a literal string",
          args.last
        )
    }
    val targetType = args.headOption
      .flatMap(classLiteral(_, allowGetClass = true))
      .match {
        case Some(tpe) => tpe
        case None      =>
          return fail(
            "Atomic field updater class must be a literal classOf[T] expression or getClass on a statically typed value",
            args.head
          )
      }
    if core.TypeErasure
          .erasure(targetType)
          .typeSymbol
          .isPrimitiveValueClass then
      return fail(
        s"Atomic field updater target class must be a reference type, got ${targetType.show}",
        args.head
      )
    val members = targetType.baseClasses.flatMap(_.asClass.info.decls.toList) ++
      targetType.typeSymbol.companionModule.info.decls.toList
    val field = targetType.baseClasses
      .flatMap(base => targetType.baseType(base).fields)
      .find(field => matchesName(field.symbol, fieldName))
      .orElse(members.collectFirst {
        case field if !field.is(Method) && matchesName(field, fieldName) =>
          field.asSymDenotation
      })
      .orElse(members.collectFirst {
        case accessor
            if accessor.is(Accessor) && matchesName(accessor, fieldName) =>
          accessor.asSymDenotation.underlyingSymbol.asSymDenotation
      })
      .match {
        case Some(field) => field
        case None        =>
          return fail(
            s"${targetType.typeSymbol.show} does not contain field $fieldName"
          )
      }

    val fieldSym = field.symbol
    if fieldSym.is(JavaStatic) || fieldSym.isScalaStatic then
      return fail(s"Atomic field updater cannot target static field $fieldName")
    if !targetType.derivesFrom(fieldSym.owner) then
      return fail(
        s"${targetType.typeSymbol.show} does not contain field $fieldName"
      )
    if !fieldSym.is(Mutable) || !fieldSym.isVolatile then
      return fail(
        s"Atomic field updater requires a volatile mutable field $fieldName"
      )
    val expectedType = expectedPrimitiveType
      .orElse(args.lift(1).flatMap(classLiteral(_, allowGetClass = false)))
      .match {
        case Some(tpe) => tpe
        case None      =>
          return fail(
            "Atomic reference field updater value class must be a literal classOf[T] expression",
            args(1)
          )
      }
    val fieldType =
      fieldSym.info.resultType
        .asSeenFrom(targetType, fieldSym.owner)
        .widenDealias
    val erasedFieldType = core.TypeErasure.erasure(fieldType)
    val erasedExpectedType = core.TypeErasure.erasure(expectedType)
    if expectedPrimitiveType.isEmpty &&
        (erasedExpectedType.typeSymbol.isPrimitiveValueClass ||
        erasedFieldType.typeSymbol.isPrimitiveValueClass) then
      return fail(
        s"Atomic reference field updater requires a reference type for field $fieldName, got ${expectedType.show}",
        args(1)
      )
    // The field stores the underlying value, while the updater would read and
    // write it boxed. `isDerivedValueClass` is not a member of symbols in every
    // supported version of the compiler.
    val expectedClass = expectedType.typeSymbol
    if expectedPrimitiveType.isEmpty && expectedClass.isValueClass &&
        !expectedClass.isPrimitiveValueClass &&
        expectedClass != defn.AnyValClass then
      return fail(
        s"Atomic reference field updater can not use value class ${expectedType.show} for field $fieldName",
        args(1)
      )
    if !(erasedFieldType =:= erasedExpectedType) then
      return fail(
        s"Atomic field updater type does not match field $fieldName, expected ${expectedType.show} but got ${fieldType.show}"
      )

    val classTokenArgs =
      if expectedPrimitiveType.isDefined then args.take(1)
      else args.take(2)
    val erasedTargetType = core.TypeErasure.erasure(targetType)
    def boundsOf(arg: Type): (Type, Type) = stripNullType(arg) match {
      case TypeBounds(lo, hi) => (stripNullType(lo), stripNullType(hi))
      case ref: TypeRef
          if ref.prefix.isInstanceOf[SkolemType] ||
            (ref.prefix match {
              case AppliedType(_, targs) =>
                targs.exists(_.isInstanceOf[TypeBounds])
              case _ => false
            }) =>
        ref.info match {
          case TypeBounds(lo, hi) => (stripNullType(lo), stripNullType(hi))
          case _                  => (ref, ref)
        }
      case other =>
        (other, other)
    }
    def erasedConforms(lhs: Type, rhs: Type): Boolean =
      (lhs <:< rhs)(using ctx.withPhase(ctx.base.erasurePhase.next))
    // Every reference field reads as Object, including one typed Any, AnyVal or
    // Int | String, which erases to Object without conforming to it.
    def readsAs(field: Type, value: Type): Boolean =
      value.typeSymbol == defn.ObjectClass || field <:< value
    val promisedUpdaterType =
      stripNullType(app.tpe).baseType(stripNullType(app.tpe).typeSymbol)
    promisedUpdaterType match {
      case AppliedType(_, promisedTarget :: rest) =>
        val (targetLo, targetHi) = boundsOf(promisedTarget)
        val targetLoOk =
          targetLo.isNothingType ||
            erasedConforms(core.TypeErasure.erasure(targetLo), erasedTargetType)
        val targetHiOk =
          erasedConforms(core.TypeErasure.erasure(targetHi), erasedTargetType)
        if !targetLoOk || !targetHiOk then
          return fail(
            s"Atomic field updater target type ${promisedTarget.show} does not conform to ${targetType.show}",
            args.head
          )
        // An uncast class literal has the erasure of the field and the updater
        // has exactly its type, like on the JVM. It often can not name the field
        // type itself, e.g. classOf[Node[Any]] for Node[A] or classOf[Array[T]]
        // for IArray[T]. Only casts can promise more than the literals, except
        // for a cast of getClass, which names the receiver type.
        val usesCastToken = expectedPrimitiveType.isEmpty &&
          (hasClassCast(args(1)) ||
          (hasClassCast(args.head) && !castsGetClass(args.head)))
        if usesCastToken then
          rest match {
            case promisedValue :: _ =>
              val promisedFieldType =
                fieldSym.info.resultType.asSeenFrom(targetHi, fieldSym.owner)
              val (fieldLo, fieldHi) = boundsOf(promisedFieldType)
              val (valueLo, valueHi) = boundsOf(promisedValue)
              val writeOk =
                valueLo.isNothingType ||
                  (erasedConforms(
                    core.TypeErasure.erasure(valueLo),
                    erasedFieldType
                  ) && valueLo <:< fieldLo)
              if !writeOk || !readsAs(fieldHi, valueHi) then
                return fail(
                  s"Atomic field updater type does not match field $fieldName, expected ${promisedValue.show} but got ${promisedFieldType.show}",
                  args(1)
                )
            case Nil => ()
          }
      case _ => ()
    }

    val accessors = members.filter(member =>
      member.is(Accessor) && matchesName(member, fieldName)
    )
    def accessible(symbol: Symbol): Boolean =
      !symbol.is(Private) || symbol.owner == ctx.owner.enclosingClass
    if !accessible(fieldSym) && !accessors.exists(accessible) then
      return fail(
        s"Atomic field updater cannot access field $fieldName: it is private to ${fieldSym.owner.show} but used from ${ctx.owner.enclosingClass.show}"
      )

    val bindingType = defnNir.FieldBindingClass.typeRef
    val lambdaType = MethodType(List(termName("atomicFieldTarget")))(
      _ => List(defn.ObjectType),
      _ => defnNir.RawPtrClass.typeRef
    )
    val method = newAnonFun(ctx.owner, lambdaType)
    val lambda = Closure(
      method,
      params =>
        Apply(
          TypeApply(
            ref(defnNir.Intrinsics_classFieldRawPtr),
            List(TypeTree(targetType))
          ),
          List(
            TypeApply(
              Select(params.head.head, nme.asInstanceOf_),
              List(TypeTree(targetType))
            ),
            Literal(Constant(fieldName))
          )
        ).withAttachment(VarHandleInterop.ResolvedField, fieldSym)
          .changeOwner(ctx.owner, method),
      targetType = bindingType
    )
    val factoryTypeArgs =
      if expectedPrimitiveType.isDefined then List(targetType)
      else List(targetType, expectedType)
    val updater = Apply(
      TypeApply(ref(factory), factoryTypeArgs.map(TypeTree(_))),
      List(lambda)
    ).withSpan(app.span)
    val typedUpdater =
      if updater.tpe <:< app.tpe then updater
      else
        TypeApply(
          Select(updater, nme.asInstanceOf_),
          List(TypeTree(app.tpe))
        ).withSpan(app.span)
    val evalStats = classTokenArgs.filterNot(isPureClassToken)
    if evalStats.isEmpty then typedUpdater
    else Block(evalStats, typedUpdater).withSpan(app.span)
  }

  override def transformTypeApply(tree: TypeApply)(using Context): Tree = {
    if (inlines.Inlines.inInlineMethod) return tree
    val TypeApply(fun, tArgs) = tree
    val defnNir = this.defnNir
    def dealiasTypeMapper = DealiasTypeMapper()

    // sizeOf[T] -> sizeOf(classOf[T])
    fun.symbol match
      case defnNir.Intrinsics_sizeOf =>
        val tpe = dealiasTypeMapper(tArgs.head.tpe)
        if (!hasLayout(tpe)) return tagLayout(tArgs.head.tpe, "size", tree)
        cpy
          .Apply(tree)(
            ref(defnNir.IntrinsicsInternal_sizeOf),
            List(Literal(Constant(tpe)))
          )
          .withAttachment(NirDefinitions.NonErasedType, tpe)

      // alignmentOf[T] -> alignmentOf(classOf[T])
      case defnNir.Intrinsics_alignmentOf =>
        val tpe = dealiasTypeMapper(tArgs.head.tpe)
        if (!hasLayout(tpe)) return tagLayout(tArgs.head.tpe, "alignment", tree)
        cpy
          .Apply(tree)(
            ref(defnNir.IntrinsicsInternal_alignmentOf),
            List(Literal(Constant(tpe)))
          )
          .withAttachment(NirDefinitions.NonErasedType, tpe)

      case _ => tree
  }

}
