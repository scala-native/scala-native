package scala.scalanative
package nscplugin

import scala.collection.mutable.Buffer
import scala.tools.nsc
import scala.tools.nsc._

/** This phase does:
 *    - Rewrite calls to scala.Enumeration.Value (include name string) (Ported
 *      from ScalaJS)
 *    - Rewrite the body `scala.util.PropertiesTrait.scalaProps` to be
 *      statically determined at compile-time.
 */
abstract class PrepNativeInterop[G <: Global with Singleton](
    override val global: G
) extends NirPhase[G](global)
    with transform.Transform
    with VarHandleInterop[G]
    with AtomicInterop[G] {
  import global._
  import global.definitions._

  import PrepNativeInterop._
  import nirAddons._
  import nirAddons.nirDefinitions._

  val phaseName: String = "scalanative-prepareInterop"
  override def description: String = "prepare ASTs for Native interop"

  override def newPhase(p: nsc.Phase): StdPhase = new NativeInteropPhase(p)

  class NativeInteropPhase(prev: nsc.Phase) extends Phase(prev) {
    override def name: String = phaseName
    override def description: String = PrepNativeInterop.this.description
  }

  override protected def newTransformer(unit: CompilationUnit): Transformer =
    new NativeInteropTransformer(unit)

  private object nativenme {
    val hasNext = newTermName("hasNext")
    val next = newTermName("next")
    val nextName = newTermName("nextName")
    val x = newTermName("x")
    val Value = newTermName("Value")
    val Val = newTermName("Val")
    val scalaProps = newTermName("scalaProps")
    val propFilename = newTermName("propFilename")
    val createIntegerFieldUpdater = newTermName("createIntegerFieldUpdater")
    val createLongFieldUpdater = newTermName("createLongFieldUpdater")
    val createReferenceFieldUpdater = newTermName("createReferenceFieldUpdater")
  }

  private lazy val FieldBindingClass = rootMirror.getRequiredClass(
    "scala.scalanative.runtime.NativeVarHandle.FieldBinding"
  )
  private lazy val AtomicFieldUpdaterFactory = rootMirror.getRequiredModule(
    "scala.scalanative.runtime.AtomicFieldUpdater"
  )
  private def atomicFieldUpdaterFactory(name: TermName): Symbol =
    getDecl(AtomicFieldUpdaterFactory, name).alternatives
      .find { alt =>
        alt.info.paramLists.flatten match {
          case List(param) =>
            param.info.dealiasWiden.typeSymbol == FieldBindingClass
          case _ => false
        }
      }
      .getOrElse(
        abort(s"Missing FieldBinding overload for AtomicFieldUpdater.$name")
      )
  private lazy val AtomicIntegerFieldUpdaterFactory =
    atomicFieldUpdaterFactory(nativenme.createIntegerFieldUpdater)
  private lazy val AtomicLongFieldUpdaterFactory =
    atomicFieldUpdaterFactory(nativenme.createLongFieldUpdater)
  private lazy val AtomicReferenceFieldUpdaterFactory =
    atomicFieldUpdaterFactory(nativenme.createReferenceFieldUpdater)

  private lazy val TagClass =
    rootMirror.getRequiredClass("scala.scalanative.unsafe.Tag")
  private lazy val UnsafePackageCompatClass =
    rootMirror.getRequiredClass("scala.scalanative.unsafe.UnsafePackageCompat")

  // Layout evidence must be resolved before widening abstract types to their bounds.
  private def hasLayout(tpe0: Type): Boolean = {
    val tpe = tpe0.dealiasWiden
    val sym = tpe.typeSymbol
    if (sym == PtrClass || sym == RawPtrClass || sym == CFuncPtrClass ||
        sym.info.parents.exists(_.typeSymbol == CFuncPtrClass)) true
    else if (sym.isAbstractType || tpe.isAny || tpe.isNothing) false
    else if (sym == CArrayClass) tpe.typeArgs match {
      case List(element, length) =>
        hasLayout(element) && hasArrayLength(length)
      case _ => false
    }
    else if (CStructClass.contains(sym))
      tpe.typeArgs.forall(hasLayout)
    else sym.isClass && !sym.isTrait && !sym.isRefinementClass
  }

  private def hasArrayLength(tpe0: Type): Boolean = {
    val tpe = tpe0.dealiasWiden
    NatBaseClass.contains(tpe.typeSymbol) ||
      (NatDigitClass.contains(tpe.typeSymbol) &&
      tpe.typeArgs.forall(t =>
        NatBaseClass.contains(t.dealiasWiden.typeSymbol)
      ))
  }

  private case class LayoutEvidence(tree: Tree, originalType: Type)

  private[nscplugin] lazy val layoutAnalyzerPlugin
      : analyzer.AnalyzerPlugin with analyzer.MacroPlugin =
    new analyzer.AnalyzerPlugin with analyzer.MacroPlugin {
      // Inferred RHS types can be checked while namer is still the current phase.
      // Scala 2.12 calls pluginsTyped then, but gates annotation adaptation on isActive.
      override def isActive(): Boolean =
        global.phase.name == "namer" || global.phase.name == "typer"

      override def pluginsMacroExpand(
          typer: analyzer.Typer,
          expandee: Tree,
          mode: Mode,
          pt: Type
      ): Option[Tree] = {
        if (expandee.symbol.owner != UnsafePackageCompatClass) return None
        val expanded = analyzer.standardMacroExpand(typer, expandee, mode, pt)
        val evidence = expanded.collect {
          case t if t.hasAttachment[LayoutEvidence] =>
            t.attachments.get[LayoutEvidence].get.tree
        }
        if (evidence.nonEmpty) {
          // Scala 2.12 checks unused parameters in the original macro call.
          // Include the layout evidence consumed by its generated implementation.
          val original = expandee.duplicate
          original.removeAttachment[analyzer.MacroExpansionAttachment]
          val usedEvidence =
            Block(evidence, original).setPos(original.pos).setType(expanded.tpe)
          analyzer.linkExpandeeAndExpanded(usedEvidence, expanded)
        }
        Some(expanded)
      }

      override def pluginsTyped(
          tpe: Type,
          typer: analyzer.Typer,
          tree: Tree,
          mode: Mode,
          pt: Type
      ): Type = {
        val argument = tree match {
          case TypeApply(fun, List(arg))
              if fun.symbol == SizeOfMethod || fun.symbol == AlignmentOfMethod =>
            Some(arg)
          case Apply(TypeApply(fun, List(arg)), _)
              if StackallocMethods.contains(fun.symbol) =>
            Some(arg)
          case _ => None
        }
        argument.filter(arg =>
          !hasLayout(arg.tpe) && !arg.tpe.isAny && !arg.tpe.isNothing
        ) match {
          case Some(arg) if !tree.hasAttachment[LayoutEvidence] =>
            val expected =
              appliedType(TagClass.toTypeConstructor, List(arg.tpe))
            val result =
              analyzer.inferImplicitByType(expected, typer.context, tree.pos)
            if (result.isFailure) tpe
            else {
              tree.updateAttachment(LayoutEvidence(result.tree, tpe))
              // Analyzer plugins can replace trees through the annotation-adaptation
              // hook. This temporary type is removed immediately by adaptAnnotations.
              // Annotate the value type: Scala 2.12 moves annotations on nullary
              // method types to their result, bypassing the adaptation hook.
              AnnotatedType(
                List(AnnotationInfo(AnnotationClass.tpe, Nil, Nil)),
                tpe.finalResultType
              )
            }
          case _ => tpe
        }
      }

      override def canAdaptAnnotations(
          tree: Tree,
          typer: analyzer.Typer,
          mode: Mode,
          pt: Type
      ): Boolean = tree.hasAttachment[LayoutEvidence]

      override def adaptAnnotations(
          tree: Tree,
          typer: analyzer.Typer,
          mode: Mode,
          pt: Type
      ): Tree = tree.attachments.get[LayoutEvidence] match {
        case Some(evidence) =>
          tree.setType(evidence.originalType)
          val transformer = new NativeInteropTransformer(
            typer.context.unit,
            Some(typer.context),
            layoutOnly = true
          )
          typer
            .typed(transformer.transform(tree), mode, pt)
            .updateAttachment(evidence)
        case _ => tree
      }
    }

  class NativeInteropTransformer(
      protected val unit: CompilationUnit,
      initialContext: Option[analyzer.Context] = None,
      layoutOnly: Boolean = false
  ) extends Transformer
      with VarHandleTransformer {

    // Reconstruct lexical scopes: an ordinary Transformer does not retain the
    // typer's contexts for local implicits, imports, and method parameters.
    private var interopContext =
      initialContext.getOrElse(analyzer.rootContext(unit))
    private def tagLayout(tpe: Type, member: String, tree: Tree): Tree = {
      val pos = tree.pos
      val expected = appliedType(TagClass.toTypeConstructor, List(tpe))
      val evidence =
        tree.attachments.get[LayoutEvidence].map(_.tree).getOrElse {
          val result =
            analyzer.inferImplicitByType(expected, interopContext, pos)
          if (result.isFailure) EmptyTree else result.tree
        }
      if (evidence == EmptyTree) {
        reporter.error(
          pos,
          s"Cannot determine native layout of $tpe: an implicit $expected is required"
        )
        EmptyTree
      } else {
        analyzer
          .newTyper(interopContext)
          .typed {
            Apply(
              CastIntToRawSizeUnsigned,
              Select(evidence, TermName(member))
            )
          }
          .setPos(pos)
      }
    }

    override def transformStats(
        stats: List[Tree],
        exprOwner: Symbol
    ): List[Tree] =
      stats.flatMap { stat =>
        val result = super.transformStats(List(stat), exprOwner)
        stat match {
          case imp: Import =>
            interopContext = interopContext.make(imp)
          case _ => ()
        }
        result
      }

    override def transformUnit(unit: CompilationUnit): Unit = {
      new AtomicEscapeCheck().traverse(unit.body)
      super.transformUnit(unit)
    }

    override def transform(tree: Tree): Tree = {
      val saved = interopContext
      tree match {
        case dd: DefDef =>
          interopContext = interopContext.makeNewScope(dd, dd.symbol)
          (dd.tparams ++ dd.vparamss.flatten).foreach(p =>
            interopContext.scope.enter(p.symbol)
          )
        case fn: Function =>
          interopContext =
            interopContext.makeNewScope(fn, fn.symbol.orElse(currentOwner))
          fn.vparams.foreach(p => interopContext.scope.enter(p.symbol))
        case block: Block =>
          interopContext = interopContext.makeNewScope(block, currentOwner)
          block.stats.foreach {
            case d: DefTree if d.symbol != NoSymbol =>
              interopContext.scope.enter(d.symbol)
            case _ => ()
          }
        case template: Template =>
          interopContext =
            interopContext.make(template, currentOwner, currentOwner.info.decls)
        case pkg: PackageDef =>
          interopContext =
            interopContext.make(pkg, pkg.symbol, pkg.symbol.info.decls)
        case _ => ()
      }
      try transformInterop(tree)
      finally interopContext = saved
    }

    /** Kind of the directly enclosing (most nested) owner. */
    private var enclosingOwner: OwnerKind = OwnerKind.None

    /** Cumulative kinds of all enclosing owners. */
    private var allEnclosingOwners: OwnerKind = OwnerKind.None

    /** Nicer syntax for `allEnclosingOwners is kind`. */
    private def anyEnclosingOwner: OwnerKind = allEnclosingOwners

    /** Nicer syntax for `allEnclosingOwners isn't kind`. */
    private object noEnclosingOwner {
      @inline def is(kind: OwnerKind): Boolean =
        allEnclosingOwners isnt kind
    }

    private def enterOwner[A](kind: OwnerKind)(body: => A): A = {
      require(kind.isBaseKind, kind)
      val oldEnclosingOwner = enclosingOwner
      val oldAllEnclosingOwners = allEnclosingOwners
      enclosingOwner = kind
      allEnclosingOwners |= kind
      try {
        body
      } finally {
        enclosingOwner = oldEnclosingOwner
        allEnclosingOwners = oldAllEnclosingOwners
      }
    }

    private def transformInterop(tree: Tree): Tree = {
      if (layoutOnly && !(tree match {
            case TypeApply(fun, _) =>
              fun.symbol == SizeOfMethod || fun.symbol == AlignmentOfMethod
            case Apply(fun, _) => StackallocMethods.contains(fun.symbol)
            case _             => false
          })) return super.transform(tree)
      // Recursivly widen and dealias all nested types (compler dealiases only top-level)
      def widenDealiasType(tpe0: Type): Type = {
        val tpe =
          if (tpe0.typeSymbol.isAbstract) tpe0.upperBound
          else tpe0
        val widened = tpe.dealiasWiden.map(_.dealiasWiden)
        if (widened != tpe) widened.map(widenDealiasType(_))
        else widened
      }
      tree match {
        case block @ Block(stats, _) =>
          stats.foreach(discardVarHandleResult)
          super.transform(block)
        case app @ Apply(fun, args)
            if VarHandleClass != NoSymbol && fun.symbol != NoSymbol && fun.symbol.owner == VarHandleLookupClass &&
              (fun.symbol == FindVarHandle || fun.symbol == FindStaticVarHandle) =>
          rewriteVarHandleLookup(app, args, fun.symbol == FindStaticVarHandle)
        case app @ Apply(fun @ Select(receiver, _), args)
            if VarHandleClass != NoSymbol && fun.symbol != NoSymbol && fun.symbol.owner == VarHandleClass =>
          rewriteVarHandleAccess(
            app,
            transform(receiver),
            fun.symbol,
            args.map(transform)
          )
        case app @ Apply(fun, args)
            if fun.symbol == AtomicIntegerFieldUpdater_newUpdater =>
          rewriteAtomicFieldUpdater(
            app,
            args,
            AtomicIntegerFieldUpdaterFactory,
            Some(IntTpe)
          )
        case app @ Apply(fun, args)
            if fun.symbol == AtomicLongFieldUpdater_newUpdater =>
          rewriteAtomicFieldUpdater(
            app,
            args,
            AtomicLongFieldUpdaterFactory,
            Some(LongTpe)
          )
        case app @ Apply(fun, args)
            if fun.symbol == AtomicReferenceFieldUpdater_newUpdater =>
          rewriteAtomicFieldUpdater(
            app,
            args,
            AtomicReferenceFieldUpdaterFactory,
            None
          )

        case atomic: Select if isAtomicVariable(atomic) =>
          rewriteAtomicVariable(atomic) match {
            case `atomic`  => atomic
            case rewritten => super.transform(rewritten)
          }

        // Catch calls to Predef.classOf[T]. These should NEVER reach this phase
        // but unfortunately do. In normal cases, the typer phase replaces these
        // calls by a literal constant of the given type. However, when we compile
        // the scala library itself and Predef.scala is in the sources, this does
        // not happen.
        //
        // The trees reach this phase under the form:
        //
        //   scala.this.Predef.classOf[T]
        //
        // or, as of Scala 2.12.0, as:
        //
        //   scala.Predef.classOf[T]
        //
        // or so it seems, at least.
        case TypeApply(classOfTree @ Select(predef, nme.classOf), List(tpeArg))
            if predef.symbol == PredefModule =>
          // Replace call by literal constant containing type
          if (typer.checkClassTypeOrModule(tpeArg)) {
            val widenedTpe = tpeArg.tpe.dealias.widen
            typer.typed { Literal(Constant(widenedTpe)) }
          } else {
            reporter.error(tpeArg.pos, s"Type ${tpeArg} is not a class type")
            EmptyTree
          }

        // sizeOf[T] -> sizeOf(classOf[T]) + attachment
        case TypeApply(fun, List(tpeArg)) if fun.symbol == SizeOfMethod =>
          if (!hasLayout(tpeArg.tpe))
            return tagLayout(tpeArg.tpe, "size", tree)
          val tpe = widenDealiasType(tpeArg.tpe)
          typer
            .typed {
              Apply(SizeOfInternalMethod, Literal(Constant(tpe)))
            }
            .updateAttachment(NonErasedType(tpe))
            .setPos(tree.pos)

        // alignmentOf[T] -> alignmentOf(classOf[T]) + attachment
        case TypeApply(fun, List(tpeArg)) if fun.symbol == AlignmentOfMethod =>
          if (!hasLayout(tpeArg.tpe))
            return tagLayout(tpeArg.tpe, "alignment", tree)
          val tpe = widenDealiasType(tpeArg.tpe)
          typer
            .typed {
              Apply(AlignmentOfInternalMethod, Literal(Constant(tpe)))
            }
            .updateAttachment(NonErasedType(tpe))
            .setPos(tree.pos)

        case Apply(fun, args) if StackallocMethods.contains(fun.symbol) =>
          val originalType = fun.asInstanceOf[TypeApply].args.head.tpe
          if (originalType.dealiasWiden.isAny || originalType.dealiasWiden.isNothing) {
            reporter.error(
              tree.pos,
              s"Stackalloc requires concrete type, but $originalType found"
            )
            return EmptyTree
          }
          if (!hasLayout(originalType)) {
            val elemSize = tagLayout(originalType, "size", tree)
            if (elemSize == EmptyTree) return EmptyTree
            val localTyper = analyzer.newTyper(interopContext)
            val count = args.headOption
              .map(transform)
              .getOrElse(
                localTyper.typed(
                  Apply(CastIntToRawSizeUnsigned, Literal(Constant(1)))
                )
              )
            val runtime = q"_root_.scala.scalanative.runtime"
            val elements = TermName(unit.fresh.newName("nativeElements"))
            val byteCount = TermName(unit.fresh.newName("nativeByteCount"))
            val byteAlloc = localTyper.typed(
              q"""{
              val $elements = $count
              val $byteCount = $runtime.Intrinsics.castLongToRawSize(
                $runtime.Intrinsics.castRawSizeToLongUnsigned($elemSize) *
                $runtime.Intrinsics.castRawSizeToLongUnsigned($elements))
              $runtime.Intrinsics.stackalloc[Byte]($byteCount)
            }"""
            )
            return transform(byteAlloc).setPos(tree.pos)
          }
          super
            .transform(tree)
            .updateAttachment(NonErasedType(widenDealiasType(originalType)))

        case Apply(fun, _)
            if isExternType(fun.symbol.owner) &&
              fun.tpe.paramss.exists(isScalaVarArgs(_)) =>
          val transformed @ Apply(_, args) = super.transform(tree)
          args.foreach { arg =>
            arg.updateAttachment(VarArgType(widenDealiasType(arg.tpe)))
          }
          transformed

        // Catch the definition of scala.Enumeration itself
        case cldef: ClassDef if cldef.symbol == EnumerationClass =>
          enterOwner(OwnerKind.EnumImpl) { super.transform(cldef) }

        // Catch Scala Enumerations to transform calls to scala.Enumeration.Value
        case idef: ImplDef if isScalaEnum(idef) =>
          val kind =
            if (idef.isInstanceOf[ModuleDef]) OwnerKind.EnumMod
            else OwnerKind.EnumClass
          enterOwner(kind) { super.transform(idef) }

        // Catch (Scala) ClassDefs
        case cldef: ClassDef =>
          enterOwner(OwnerKind.NonEnumScalaClass) { super.transform(cldef) }

        // Catch (Scala) ModuleDefs
        case modDef: ModuleDef =>
          enterOwner(OwnerKind.NonEnumScalaMod) { super.transform(modDef) }

        case dd: DefDef if isExternType(dd.symbol.owner) =>
          val sym = dd.symbol
          val resultType = sym.tpe.finalResultType.typeSymbol
          val isImplicitClassCtor = (sym.isImplicit && sym.isSynthetic) &&
            resultType.isClass && resultType.isImplicit &&
            resultType.name.toTermName == sym.name

          // A method implemented by a call of another extern method of the
          // same extern name and a different erased signature. It is a Scala
          // method, and has to be known as one before pickling for other
          // compilation units to call it. With the erased signature of its
          // target it is an alias of the extern, whatever its Scala types are.
          def erased(sym: Symbol): Type = erasure.erasure(sym)(sym.info)
          def externName(sym: Symbol): String = sym
            .getAnnotation(NameClass)
            .flatMap(_.stringArg(0))
            .getOrElse(sym.decodedName.trim())
          val isExternOverload = dd.rhs match {
            case app: Apply =>
              val target = app.symbol
              target != null && target != NoSymbol && target != sym &&
                isExternType(target.owner) &&
                !target.hasAnnotation(NonExternClass) &&
                externName(target) == externName(sym) &&
                !(erased(sym) =:= erased(target))
            case _ => false
          }

          if (isImplicitClassCtor || isExternOverload)
            sym.addAnnotation(NonExternClass)
          super.transform(tree)

        // ValOrDefDef's that are local to a block must not be transformed
        case vddef: ValOrDefDef if vddef.symbol.isLocalToBlock =>
          super.transform(tree)

        // `ValDef` that initializes `lazy val scalaProps` in trait `PropertiesTrait`
        // We rewrite the body to return a pre-propulated `Properties`.
        // - Scala 2.12
        case vddef @ ValDef(mods, name, tpt, _)
            if vddef.symbol == PropertiesTrait.info.member(
              nativenme.scalaProps
            ) =>
          val nrhs = prepopulatedScalaProperties(vddef, unit.freshTermName)
          treeCopy.ValDef(tree, mods, name, transform(tpt), nrhs)

        // Catch ValDefs in enumerations with simple calls to Value
        case ValDef(mods, name, tpt, ScalaEnumValue.NoName(optPar))
            if anyEnclosingOwner is OwnerKind.Enum =>
          val nrhs = scalaEnumValName(
            tree.symbol.owner,
            tree.symbol,
            optPar.map(transform)
          )
          treeCopy.ValDef(tree, mods, name, transform(tpt), nrhs)

        // Catch Select on Enumeration.Value we couldn't transform but need to
        // we ignore the implementation of scala.Enumeration itself
        case ScalaEnumValue.NoName(_)
            if noEnclosingOwner is OwnerKind.EnumImpl =>
          reporter.warning(
            tree.pos,
            """|Couldn't transform call to Enumeration.Value.
               |The resulting program is unlikely to function properly as this
               |operation requires reflection.""".stripMargin
          )
          super.transform(tree)

        case ScalaEnumValue.NullName()
            if noEnclosingOwner is OwnerKind.EnumImpl =>
          reporter.warning(
            tree.pos,
            """|Passing null as name to Enumeration.Value
               |requires reflection at runtime. The resulting
               |program is unlikely to function properly.""".stripMargin
          )
          super.transform(tree)

        case ScalaEnumVal.NoName(_) if noEnclosingOwner is OwnerKind.EnumImpl =>
          reporter.warning(
            tree.pos,
            """|Calls to the non-string constructors of Enumeration.Val
               |require reflection at runtime. The resulting
               |program is unlikely to function properly.""".stripMargin
          )
          super.transform(tree)

        case ScalaEnumVal.NullName()
            if noEnclosingOwner is OwnerKind.EnumImpl =>
          reporter.warning(
            tree.pos,
            """|Passing null as name to a constructor of Enumeration.Val
               |requires reflection at runtime. The resulting
               |program is unlikely to function properly.""".stripMargin
          )
          super.transform(tree)

        // Attach exact type information to the AST to preserve the type information
        // during the type erase phase and refer to it in the NIR generation phase.
        case Apply(fun, args) if CFuncPtrApplyMethods.contains(fun.symbol) =>
          val paramTypes =
            args.map(t => widenDealiasType(t.tpe)) :+
              widenDealiasType(tree.tpe.finalResultType)
          super.transform(tree).updateAttachment(NonErasedTypes(paramTypes))

        case Apply(fun, List(lambda))
            if CFuncPtrFromFunctionMethods.contains(fun.symbol) =>
          lambda
            .collect {
              case tree @ Select(This(_), _)
                  if !tree.symbol.owner.isStaticOwner =>
                tree
            }
            .foreach { selfRef =>
              reporter.error(
                selfRef.pos,
                s"CFuncPtr lambda can only refer to statically reachable symbols, but it's using ${show(selfRef.symbol)}"
              )
            }
          super.transform(tree)

        case _ =>
          super.transform(tree)
      }
    }

    private def rewriteAtomicFieldUpdater(
        app: Apply,
        args: List[Tree],
        factory: Symbol,
        expectedPrimitiveType: Option[Type]
    ): Tree = {
      // Rewrites to call to Atomic*FieldUpdater.newUpdater with intrinsic implementation that passes a lambda with extractor of given field from instance of object T.
      def fail(message: String, tree: Tree = app): Tree = {
        reporter.error(tree.pos, message)
        app
      }
      def classLiteral(tree: Tree, allowGetClass: Boolean): Option[Type] =
        tree match {
          case Literal(Constant(tpe: Type)) => Some(tpe.dealiasWiden)
          case TypeApply(Select(predef, nme.classOf), List(tpeArg))
              if predef.symbol == PredefModule &&
                typer.checkClassTypeOrModule(tpeArg) =>
            Some(tpeArg.tpe.dealiasWiden)
          case Apply(Select(receiver, _), Nil)
              if tree.symbol == Object_getClass || tree.symbol == Any_getClass =>
            val receiverType = receiver.tpe.dealiasWiden
            if (allowGetClass || receiverType.typeSymbol.isFinal)
              Some(receiverType)
            else None
          case TypeApply(Select(inner, _), List(castTpt))
              if (tree.symbol == Any_asInstanceOf || tree.symbol == Object_asInstanceOf) &&
                castTpt.tpe.dealiasWiden.typeSymbol == ClassClass =>
            classLiteral(inner, allowGetClass)
          case Typed(inner, _) => classLiteral(inner, allowGetClass)
          case Block(_, expr)  => classLiteral(expr, allowGetClass)
          case _               => None
        }
      def isPureClassToken(tree: Tree): Boolean = tree match {
        case Literal(Constant(_: Type)) =>
          true
        case TypeApply(Select(predef, nme.classOf), List(_))
            if predef.symbol == PredefModule =>
          treeInfo.isExprSafeToInline(predef)
        case Apply(Select(receiver, _), Nil)
            if tree.symbol == Object_getClass || tree.symbol == Any_getClass =>
          receiver match {
            case _: This | _: Super => true
            case _                  => false
          }
        case TypeApply(Select(inner, _), List(castTpt))
            if (tree.symbol == Any_asInstanceOf || tree.symbol == Object_asInstanceOf) &&
              castTpt.tpe.dealiasWiden.typeSymbol == ClassClass =>
          isPureClassToken(inner)
        case Typed(inner, _) =>
          isPureClassToken(inner)
        case _ =>
          false
      }
      // A cast that only restates the static type of its class token, e.g.
      // classOf[Node[_]].asInstanceOf[Class[Node[_]]], promises nothing beyond
      // the uncast token, so it does not enable the stricter bounds check.
      def hasClassCast(tree: Tree): Boolean = tree match {
        case TypeApply(Select(inner, _), List(castTpt))
            if (tree.symbol == Any_asInstanceOf || tree.symbol == Object_asInstanceOf) &&
              castTpt.tpe.dealiasWiden.typeSymbol == ClassClass =>
          val restatesType = castTpt.tpe.dealias =:= inner.tpe.dealiasWiden
          !restatesType || hasClassCast(inner)
        case Typed(inner, _) => hasClassCast(inner)
        case Block(_, expr)  => hasClassCast(expr)
        case _               => false
      }
      def castsGetClass(tree: Tree): Boolean = tree match {
        case TypeApply(Select(inner, _), _) => castsGetClass(inner)
        case Typed(inner, _)                => castsGetClass(inner)
        case Apply(_, Nil)                  =>
          tree.symbol == Object_getClass || tree.symbol == Any_getClass
        case _ => false
      }
      val fieldName = args.lastOption match {
        case Some(Literal(Constant(name: String))) => name
        case Some(tree)                            =>
          return fail(
            "Atomic field updater field name must be a literal string",
            tree
          )
        case _ => return app
      }
      val targetType = args.headOption match {
        case Some(tree) =>
          classLiteral(tree, allowGetClass = true).getOrElse(
            return fail(
              "Atomic field updater class must be a literal classOf[T] expression",
              tree
            )
          )
        case None => return app
      }
      if (targetType.erasure.typeSymbol.isPrimitiveValueClass)
        return fail(
          s"Atomic field updater target class must be a reference type, got $targetType",
          args.head
        )
      val field = targetType.members
        .find(sym => sym.isField && sym.nameString == fieldName)
        .getOrElse(
          return fail(
            s"${targetType.typeSymbol} does not contain field $fieldName"
          )
        )
      if (field.isStaticMember && !field.owner.isModuleClass)
        return fail(
          s"Atomic field updater cannot target static field $fieldName"
        )
      if (!field.isVariable || !field.hasAnnotation(VolatileAttr))
        return fail(
          s"Atomic field updater requires a volatile mutable field $fieldName"
        )
      val expectedType = expectedPrimitiveType.getOrElse {
        args.lift(1) match {
          case Some(tree) =>
            classLiteral(tree, allowGetClass = false).getOrElse(
              return fail(
                "Atomic reference field updater value class must be a literal classOf[T] expression",
                tree
              )
            )
          case None => return app
        }
      }
      val fieldType =
        field.tpe.asSeenFrom(targetType, field.owner).finalResultType
      if (expectedPrimitiveType.isEmpty &&
          (expectedType.erasure.typeSymbol.isPrimitiveValueClass ||
          fieldType.erasure.typeSymbol.isPrimitiveValueClass))
        return fail(
          s"Atomic reference field updater requires a reference type for field $fieldName, got $expectedType",
          args(1)
        )
      def isValueClass(tpe: Type) =
        tpe.dealiasWiden.typeSymbol.isDerivedValueClass
      // The field stores the underlying value, while the updater would read and
      // write it boxed.
      if (expectedPrimitiveType.isEmpty && isValueClass(expectedType))
        return fail(
          s"Atomic reference field updater can not use value class $expectedType for field $fieldName",
          args(1)
        )
      if (!(fieldType.erasure =:= expectedType.erasure))
        return fail(
          s"Atomic field updater type does not match field $fieldName, expected ${expectedType.erasure} but got ${fieldType.erasure}"
        )
      val classTokenArgs =
        if (expectedPrimitiveType.isDefined) args.take(1)
        else args.take(2)
      val (qlist, underlyingAppTpe) = app.tpe.dealias match {
        case ExistentialType(qsyms, underlying) => (qsyms, underlying)
        case other                              => (Nil, other)
      }
      val quantified = qlist.toSet
      def boundsOf(arg: Type): (Type, Type) = arg.dealias match {
        case ExistentialType(List(qsym), body)
            if body.dealias.typeSymbol == qsym =>
          qsym.info.bounds match {
            case TypeBounds(lo, hi) => (lo.dealias, hi.dealias)
            case _                  => (arg.dealias, arg.dealias)
          }
        case dealiased =>
          val sym = dealiased.typeSymbol
          if (quantified.contains(sym) || sym.isExistential) {
            sym.info.bounds match {
              case TypeBounds(lo, hi) => (lo.dealias, hi.dealias)
              case _                  => (dealiased, dealiased)
            }
          } else {
            val abstracted = existentialAbstraction(qlist, dealiased)
            (abstracted, abstracted)
          }
      }
      // Every reference field reads as Object, including one typed Any or
      // AnyVal, which erases to Object without conforming to it.
      def readsAs(field: Type, value: Type): Boolean =
        value.typeSymbol == ObjectClass || field <:< value
      val updaterSym = underlyingAppTpe.dealiasWiden.typeSymbol
      underlyingAppTpe.dealiasWiden.baseType(updaterSym).typeArgs match {
        case promisedTarget :: rest =>
          val (targetLo, targetHi) = boundsOf(promisedTarget)
          val targetLoOk =
            targetLo.typeSymbol == NothingClass ||
              (targetLo.erasure <:< targetType.erasure)
          val targetHiOk = targetHi.erasure <:< targetType.erasure
          if (!targetLoOk || !targetHiOk)
            return fail(
              s"Atomic field updater target type ${promisedTarget} does not conform to $targetType",
              args.head
            )
          // An uncast class literal has the erasure of the field and the updater
          // has exactly its type, like on the JVM. It often can not name the
          // field type itself, e.g. classOf[Node[Any]] for Node[A]. Only casts can
          // promise more than the literals, except for a cast of getClass, which
          // names the receiver type.
          val usesCastToken = expectedPrimitiveType.isEmpty &&
            (hasClassCast(args(1)) ||
            (hasClassCast(args.head) && !castsGetClass(args.head)))
          if (usesCastToken) {
            rest match {
              case promisedValue :: _ =>
                val promisedFieldType =
                  field.tpe
                    .asSeenFrom(targetHi, field.owner)
                    .finalResultType
                    .dealias
                val (fieldLo, fieldHi) = boundsOf(promisedFieldType)
                val (valueLo, valueHi) = boundsOf(promisedValue)
                val writeOk =
                  valueLo.typeSymbol == NothingClass ||
                    ((valueLo.erasure <:< fieldType.erasure) &&
                    (valueLo <:< fieldLo))
                val readOk =
                  readsAs(fieldHi, valueHi) && !isValueClass(valueHi)
                if (!writeOk || !readOk)
                  return fail(
                    s"Atomic field updater type does not match field $fieldName, expected ${promisedValue} but got $promisedFieldType",
                    args(1)
                  )
              case Nil => ()
            }
          }
        case _ => ()
      }
      val accessors = targetType.members.filter(member =>
        member.isMethod && member.nameString == fieldName
      )
      def accessible(symbol: Symbol): Boolean =
        !symbol.isPrivate || symbol.owner == currentOwner.enclClass
      if (!accessible(field) && !accessors.exists(accessible))
        return fail(
          s"Atomic field updater cannot access field $fieldName: it is private to ${field.owner.fullName} but used from ${currentOwner.enclClass.fullName}"
        )

      {
        val evalStats =
          classTokenArgs.filterNot(isPureClassToken).map(transform)
        val paramName = unit.freshTermName("atomicFieldTarget")
        val param = ValDef(
          Modifiers(Flag.PARAM),
          paramName,
          TypeTree(ObjectTpe),
          EmptyTree
        )
        val fieldPtr = Apply(
          gen.mkAttributedRef(ClassFieldRawPtrMethod),
          List(
            TypeApply(
              Select(Ident(paramName), nme.asInstanceOf_),
              List(TypeTree(targetType.dealiasWiden))
            ),
            Literal(Constant(fieldName))
          )
        )
        val factoryTypeArgs =
          if (expectedPrimitiveType.isDefined) List(targetType)
          else List(targetType, expectedType)
        // The FieldBinding SAM's concrete RawPtr result avoids erased Function1 boxing.
        val updater = typer
          .atOwner(currentOwner)
          .typedPos(app.pos)(
            Apply(
              TypeApply(
                gen.mkAttributedRef(factory),
                factoryTypeArgs.map(TypeTree(_))
              ),
              List(Function(param :: Nil, fieldPtr))
            )
          )
        val typedUpdater =
          if (updater.tpe <:< app.tpe) updater
          else
            typer
              .atOwner(currentOwner)
              .typedPos(app.pos)(
                TypeApply(
                  Select(updater, nme.asInstanceOf_),
                  List(TypeTree(app.tpe))
                )
              )
        if (evalStats.isEmpty) typedUpdater
        else
          treeCopy
            .Block(app, evalStats, typedUpdater)
            .setType(typedUpdater.tpe)
      }
    }

  }

  protected def isExternType(sym: Symbol): Boolean = {
    sym != null &&
    (sym.isModuleClass || sym.isTraitOrInterface) &&
    sym.annotations.exists(_.symbol == ExternAnnotationClass)
  }

  // Differs from ExternClass defined in NirDefinitions, but points to the same type
  // At the phases of prepNativeInterop the symbol has different name
  private lazy val ExternAnnotationClass = rootMirror.getRequiredClass(
    "scala.scalanative.unsafe.extern"
  )

  private def isScalaEnum(implDef: ImplDef) =
    implDef.symbol.tpe.typeSymbol isSubClass EnumerationClass

  private abstract class ScalaEnumFctExtractors(val methSym: Symbol) {
    protected def resolve(ptpes: Symbol*) = {
      val res = methSym suchThat {
        _.tpe.params.map(_.tpe.typeSymbol) == ptpes.toList
      }
      assert(res != NoSymbol, "tried to resolve NoSymbol")
      res
    }

    protected val noArg = resolve()
    protected val nameArg = resolve(StringClass)
    protected val intArg = resolve(IntClass)
    protected val fullMeth = resolve(IntClass, StringClass)

    /** Extractor object for calls to the targeted symbol that do not have an
     *  explicit name in the parameters
     *
     *  Extracts:
     *    - `sel: Select` where sel.symbol is targeted symbol (no arg)
     *    - Apply(meth, List(param)) where meth.symbol is targeted symbol (i:
     *      Int)
     */
    object NoName {
      def unapply(t: Tree): Option[Option[Tree]] = t match {
        case sel: Select if sel.symbol == noArg =>
          Some(None)
        case Apply(meth, List(param)) if meth.symbol == intArg =>
          Some(Some(param))
        case _ =>
          None
      }
    }

    object NullName {
      def unapply(tree: Tree): Boolean = tree match {
        case Apply(meth, List(Literal(Constant(null)))) =>
          meth.symbol == nameArg
        case Apply(meth, List(_, Literal(Constant(null)))) =>
          meth.symbol == fullMeth
        case _ => false
      }
    }

  }

  private object ScalaEnumValue
      extends ScalaEnumFctExtractors(
        methSym = getMemberMethod(EnumerationClass, nativenme.Value)
      )

  private object ScalaEnumVal
      extends ScalaEnumFctExtractors(
        methSym = {
          val valSym = getMemberClass(EnumerationClass, nativenme.Val)
          valSym.tpe.member(nme.CONSTRUCTOR)
        }
      )

  /** Construct a call to Enumeration.Value
   *  @param thisSym
   *    ClassSymbol of enclosing class
   *  @param nameOrig
   *    Symbol of ValDef where this call will be placed (determines the string
   *    passed to Value)
   *  @param intParam
   *    Optional tree with Int passed to Value
   *  @return
   *    Typed tree with appropriate call to Value
   */
  private def scalaEnumValName(
      thisSym: Symbol,
      nameOrig: Symbol,
      intParam: Option[Tree]
  ) = {

    val defaultName = nameOrig.asTerm.getterName.encoded

    // Construct the following tree
    //
    //   if (nextName != null && nextName.hasNext)
    //     nextName.next()
    //   else
    //     <defaultName>
    //
    val nextNameTree = Select(This(thisSym), nativenme.nextName)
    val nullCompTree =
      Apply(Select(nextNameTree, nme.NE), Literal(Constant(null)) :: Nil)
    val hasNextTree = Select(nextNameTree, nativenme.hasNext)
    val condTree = Apply(Select(nullCompTree, nme.ZAND), hasNextTree :: Nil)
    val nameTree = If(
      condTree,
      Apply(Select(nextNameTree, nativenme.next), Nil),
      Literal(Constant(defaultName))
    )
    val params = intParam.toList :+ nameTree

    typer.typed {
      Apply(Select(This(thisSym), nativenme.Value), params)
    }
  }

  /** Construct a tree that returns an instance of `java.util.Properties` that
   *  is pre-populated with the values of the `scala.util.Properties` at
   *  compile-time.
   *  @param original
   *    The original `DefDef`
   *  @param freshName
   *    A function that generates a fresh name
   *  @return
   *    The new (typed) rhs of the given `DefDef`.
   */
  private def prepopulatedScalaProperties(
      original: ValOrDefDef,
      freshName: String => TermName
  ): Tree = {
    val libraryFileName = "/library.properties"

    // Construct the following tree
    //
    //   val fresh = new java.util.Properties()
    //   fresh.put("firstKey", "firstValue")
    //   // etc.
    //   fresh
    //
    val stream = classOf[Option[_]].getResourceAsStream(libraryFileName)
    val props = new java.util.Properties()
    try props.load(stream)
    finally stream.close()

    val instanceName = freshName("properties")
    val keys = props.stringPropertyNames().iterator()
    val puts = Buffer.empty[Tree]
    while (keys.hasNext()) {
      val key = keys.next()
      val value = props.getProperty(key)
      puts += Apply(
        Select(Ident(instanceName), newTermName("put")),
        List(Literal(Constant(key)), Literal(Constant(value)))
      )
    }
    val bindTree =
      ValDef(Modifiers(), instanceName, TypeTree(), New(JavaProperties))
    val nrhs = Block(bindTree :: puts.toList, Ident(instanceName))

    typer.atOwner(original.symbol).typed(nrhs)
  }

}

object PrepNativeInterop {
  private final class OwnerKind(val baseKinds: Int) extends AnyVal {

    @inline def isBaseKind: Boolean =
      Integer.lowestOneBit(
        baseKinds
      ) == baseKinds && baseKinds != 0 // exactly 1 bit on

    @inline def |(that: OwnerKind): OwnerKind =
      new OwnerKind(this.baseKinds | that.baseKinds)

    @inline def is(that: OwnerKind): Boolean =
      (this.baseKinds & that.baseKinds) != 0

    @inline def isnt(that: OwnerKind): Boolean =
      !this.is(that)
  }

  private object OwnerKind {

    /** No owner, i.e., we are at the top-level. */
    val None = new OwnerKind(0x00)

    // Base kinds - those form a partition of all possible enclosing owners

    /** A Scala class/trait that does not extend Enumeration. */
    val NonEnumScalaClass = new OwnerKind(0x01)

    /** A Scala object that does not extend Enumeration. */
    val NonEnumScalaMod = new OwnerKind(0x02)

    /** A Scala class/trait that extends Enumeration. */
    val EnumClass = new OwnerKind(0x40)

    /** A Scala object that extends Enumeration. */
    val EnumMod = new OwnerKind(0x80)

    /** The Enumeration class itself. */
    val EnumImpl = new OwnerKind(0x100)

    // Compound kinds

    /** A Scala class/trait, possibly Enumeration-related. */
    val ScalaClass = NonEnumScalaClass | EnumClass | EnumImpl

    /** A Scala object, possibly Enumeration-related. */
    val ScalaMod = NonEnumScalaMod | EnumMod

    /** A Scala class, trait or object */
    val ScalaThing = ScalaClass | ScalaMod

    /** A Scala class/trait/object extending Enumeration, but not Enumeration
     *  itself.
     */
    val Enum = EnumClass | EnumMod

  }
}
