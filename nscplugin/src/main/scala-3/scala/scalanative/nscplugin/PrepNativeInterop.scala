package scala.scalanative.nscplugin

import dotty.tools._
import dotty.tools.dotc._
import dotty.tools.dotc.ast.tpd._
import dotty.tools.dotc.config.*
import dotty.tools.dotc.plugins.PluginPhase

import scala.scalanative.nscplugin.CompilerCompat.SymUtils.*

/** This phase does:
 *    - Rewrite calls to scala.Enumeration.Value (include name string) (Ported
 *      from ScalaJS and Scala 2 Native compiler plugin)
 */
object PrepNativeInterop {
  val name = "scalanative-prepareInterop"
}

class PrepNativeInterop extends PluginPhase with NativeInteropUtil {

  import core.Constants.Constant
  import core.Contexts._
  import core.Definitions
  import core.Flags._
  import core.Names._
  import core.StdNames._
  import core.Symbols._
  import core.Types._

  import NirGenUtil.ContextCached

  override val runsAfter = Set(transform.PostTyper.name)
  override val runsBefore = Set(transform.Pickler.name)
  override def allowsImplicitSearch: Boolean = true
  val phaseName = PrepNativeInterop.name
  override def description: String = "prepare ASTs for Native interop"

  private val exportTargets = collection.mutable.Map.empty[Symbol, Symbol]
  override def runOn(
      units: List[CompilationUnit]
  )(using Context): List[CompilationUnit] = {
    // Collect information about exported method dependencies with run
    val traverser = new TreeTraverser {
      override def traverse(tree: Tree)(using Context): Unit = tree match {
        case dd: DefDef =>
          val sym = dd.symbol
          if sym.is(Exported)
          then exportTargets.update(sym, dd.rhs.symbol)
        case tree => traverseChildren(tree)
      }
    }
    for unit <- units
    do traverser.traverse(unit.tpdTree)

    // Execute standard run
    try super.runOn(units)
    finally exportTargets.clear()
  }

  override def transformDefDef(dd: DefDef)(using Context): Tree = {
    val sym = dd.symbol
    // Set `@extern` annotation for top-level extern functions
    if (isTopLevelExtern(dd) && !sym.hasAnnotation(defnNir.ExternClass)) {
      sym.addAnnotation(defnNir.ExternClass)
    }

    if (sym.owner.isExternType) {
      def isImplicitClassCtor = sym.paramInfo.stripPoly.stripped match {
        case core.Types.MethodTpe(_, _, resultTpe) =>
          resultTpe.typeSymbol.isClass && resultTpe.typeSymbol.is(Implicit) &&
            resultTpe.typeSymbol.fullName.toSimpleName == sym.fullName.toSimpleName
        case _ => false
      }
      val isExtension = sym.is(Extension)
      if isExtension || isImplicitClassCtor || isExternOverload(dd)
      then
        sym.addAnnotation(defnNir.NonExternClass)
        if isExtension &&
            dd.rhs.existsSubTree(_.symbol == defnNir.UnsafePackage_extern)
        then
          report.error(
            "Extensions cannot be defined as extern methods",
            dd.rhs.srcPos
          )
    }

    if sym.is(Inline) then
      if sym.isExtern then
        report.error("Extern method cannot be inlined", dd.srcPos)
      else if sym.isExported then
        report.error("Exported method cannot be inlined", dd.srcPos)
      else if sym.hasAnnotation(defnNir.TargetFeaturesClass) then
        report.error(TargetFeatures.Messages.InlineDef, dd.srcPos)

    lazy val exportTarget = finalExportTarget(dd.rhs.symbol)
    if sym.is(Exported) && sym.usesVariadicArgs && exportTarget.isExtern
    then
      // Externs with varargs need to be called directly, replace proxy
      // with redifintion of extern method
      // from: <exported> def foo(args: Any*): Unit = origin.foo(args)
      // into: <exported> def foo(args: Any*): Unit = extern
      sym.addAnnotation(defnNir.ExternClass)
      cpy.DefDef(dd)(rhs = ref(defnNir.UnsafePackage_extern))
    else if (sym.is(Inline)) preserveLayoutEvidence(dd)
    else dd
  }

  /** A method of an extern type implemented by a call of another extern method
   *  of the same extern name and a different erased signature. It is a Scala
   *  method, and has to be known as one before pickling for other compilation
   *  units to call it. With the erased signature of its target it is an alias
   *  of the extern, whatever its Scala types are.
   */
  private def isExternOverload(dd: DefDef)(using Context): Boolean = {
    def externName(sym: Symbol): String = sym
      .getAnnotation(defnNir.NameClass)
      .flatMap(_.argumentConstantString(0))
      .getOrElse(sym.name.decode.toString)
    dd.rhs match {
      case app: Apply =>
        val sym = dd.symbol
        val target = app.symbol
        // An export forwarder stays an alias of its extern target
        !sym.is(Exported) &&
          target.exists && target != sym && target.owner.isExternType &&
          !target.hasAnnotation(defnNir.NonExternClass) &&
          externName(target) == externName(sym) &&
          sym.signature != target.signature
      case _ => false
    }
  }

  private def preserveLayoutEvidence(dd: DefDef)(using Context): DefDef = {
    val tagClass = requiredClass("scala.scalanative.unsafe.Tag")
    val parameters = dd.paramss.flatten.collect {
      case p: ValDef if p.symbol.is(Given) || p.symbol.is(Implicit) => p
    }
    if (!parameters.exists(_.tpt.tpe.typeSymbol == tagClass)) return dd
    val scope = core.Scopes.newScope
    dd.paramss.flatten.foreach(p => scope.enter(p.symbol))
    val searchCtx = ctx.withPhase(this).fresh.setScope(scope)
    val mapper = new TreeMap {
      override def transform(tree: Tree)(using Context): Tree = {
        val transformed = super.transform(tree)
        val application = tree match {
          case Apply(fun: TypeApply, _) => Some(fun)
          case fun: TypeApply
              if !defnNir.LayoutStackallocMethods.contains(fun.symbol) =>
            Some(fun)
          case _ => None
        }
        application match {
          case Some(TypeApply(fun, List(arg)))
              if defnNir.LayoutMethods.contains(fun.symbol) &&
                !hasLayout(new DealiasTypeMapper()(arg.tpe)) =>
            val expected = tagClass.typeRef.appliedTo(arg.tpe)
            val evidence =
              searchCtx.typer.inferImplicitArg(expected, tree.span)(using
                searchCtx
              )
            if (evidence.tpe.isError) transformed
            else
              ref(defnNir.IntrinsicsInternal_withLayoutTag)
                .appliedToTypes(List(arg.tpe, transformed.tpe))
                .appliedToArgs(List(evidence, transformed))
                .withSpan(tree.span)
          case _ => transformed
        }
      }
    }
    val body = inlines.Inlines.bodyToInline(dd.symbol.denot)
    if (!body.isEmpty)
      dd.symbol.updateAnnotation(
        new core.Annotations.ConcreteBodyAnnotation(mapper.transform(body))
      )
    cpy.DefDef(dd)(rhs = mapper.transform(dd.rhs))
  }

  private def finalExportTarget(sym: Symbol): Symbol = {
    var current = sym
    while exportTargets
      .get(current)
      .match
        case Some(target) if target ne NoSymbol =>
          current = target; true // continue search
        case _ => false // final target found
    do ()
    current
  }

  override def transformValDef(vd: ValDef)(using Context): Tree = {
    val enumsCtx = EnumerationsContext.get
    import enumsCtx._
    val sym = vd.symbol
    vd match {
      case ValDef(_, tpt, ScalaEnumValue.NoName(optIntParam)) =>
        val nrhs = scalaEnumValName(sym.owner.asClass, sym, optIntParam)
        cpy.ValDef(vd)(tpt = transformAllDeep(tpt), rhs = nrhs)

      case ValDef(_, tpt, ScalaEnumValue.NullName(optIntParam)) =>
        val nrhs = scalaEnumValName(sym.owner.asClass, sym, optIntParam)
        cpy.ValDef(vd)(tpt = transformAllDeep(tpt), rhs = nrhs)

      case _ =>
        // Set `@extern` annotation for top-level extern variables
        if (isTopLevelExtern(vd) &&
            !sym.hasAnnotation(defnNir.ExternClass)) {
          sym.addAnnotation(defnNir.ExternClass)
          if (vd.symbol.is(Mutable)) {
            sym.setter.addAnnotation(defnNir.ExternClass)
          }
        }

        if sym.is(Inline) && sym.isExported
        then report.error("Exported field cannot be inlined", vd.srcPos)

        vd
    }
  }

  private object EnumerationsContext {
    private val cached = ContextCached(EnumerationsContext())
    def get(using Context): EnumerationsContext = cached.get
  }
  private class EnumerationsContext(using Context) {
    private val compilerUsesExplicitNulls = ScalaVersion.current match {
      case SpecificScalaVersion(3, minor, _, _) => minor >= 8
      case _                                    => false
    }
    abstract class ScalaEnumFctExtractors(
        owner: ClassSymbol,
        methodName: TermName
    ) {
      private def resolve(argTypes: Type*)(owner: ClassSymbol): Symbol = {
        val res = owner.denot.info
          .member(methodName)
          .filterWithPredicate(
            _.info.paramInfoss.flatten.corresponds(argTypes)(_ =:= _)
          )
          .symbol
        assert(res.exists, "tried to resolve NoSymbol")
        res
      }

      private val ValueNameType =
        if compilerUsesExplicitNulls then
          OrType(defn.StringType, defn.NullType, soft = false)
        else defn.StringType

      private val noArgDef = resolve()(_)
      private val nameArgDef = resolve(ValueNameType)(_)
      private val intArgDef = resolve(defn.IntType)(_)
      private val fullMethDef = resolve(defn.IntType, ValueNameType)(_)

      val NoArg = noArgDef(owner)
      def noArg(owner: ClassSymbol) = noArgDef(owner)

      val NameArg = nameArgDef(owner)
      def nameArg(owner: ClassSymbol) = nameArgDef(owner)

      val IntArg = intArgDef(owner)
      def intArg(owner: ClassSymbol) = intArgDef(owner)

      val FullMethod = fullMethDef(owner)
      def fullMethod(owner: ClassSymbol) = fullMethDef(owner)

      /** Extractor object for calls to the targeted symbol that do not have an
       *  explicit name in the parameters
       *
       *  Extracts:
       *    - `sel: Select` where sel.symbol is targeted symbol (no arg)
       *    - Apply(meth, List(param)) where meth.symbol is targeted symbol (i:
       *      Int)
       */
      object NoName {
        def unapply(tree: LazyTree): Option[Option[Tree]] =
          tree.asInstanceOf[Tree] match {
            case t: RefTree if t.symbol == NoArg => Some(None)
            case Apply(method, List(param)) if method.symbol == IntArg =>
              Some(Some(param))
            case _ => None
          }
      }

      object NullName {
        def unapply(tree: LazyTree): Option[Option[Tree]] =
          tree.asInstanceOf[Tree] match {
            case Apply(meth, List(Literal(Constant(null))))
                if meth.symbol == NameArg =>
              Some(None)
            case Apply(meth, List(param, Literal(Constant(null))))
                if meth.symbol == FullMethod =>
              Some(Some(param))
            case _ => None
          }
      }
    }

    object ScalaEnumValue
        extends ScalaEnumFctExtractors(
          owner = defnNative.EnumerationClass,
          methodName = nmeNative.Value
        )

    object ScalaEnumVal
        extends ScalaEnumFctExtractors(
          owner = defnNative.EnumerationClass.requiredClass(nmeNative.Val),
          methodName = nme.CONSTRUCTOR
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
    def scalaEnumValName(
        thisSym: ClassSymbol,
        nameOrig: Symbol,
        intParam: Option[Tree]
    )(using Context) = {
      val defaultName: String = nameOrig.asTerm.accessedFieldOrGetter.name.show

      // Construct the following tree
      //
      //   if (nextName != null && nextName.hasNext)
      //     nextName.next()
      //   else
      //     <defaultName>
      //
      val nextNameTree = Select(This(thisSym), nmeNative.nextName)
      val nullCompTree =
        Apply(Select(nextNameTree, nme.NE), Literal(Constant(null)) :: Nil)
      val hasNextTree = Select(nextNameTree, nmeNative.hasNext)
      val condTree = Apply(Select(nullCompTree, nme.ZAND), hasNextTree :: Nil)
      val nameTree = If(
        condTree,
        Apply(Select(nextNameTree, nmeNative.next), Nil),
        Literal(Constant(defaultName))
      )
      val (method, params) = intParam match {
        case Some(int) =>
          ScalaEnumValue.fullMethod(thisSym) -> List(int, nameTree)
        case _ => ScalaEnumValue.nameArg(thisSym) -> List(nameTree)
      }

      ctx.typer.typed {
        Apply(Ident(method.namedType), params)
      }
    }

    private object defnNative {
      val EnumerationClass = requiredClassRef(
        "scala.Enumeration"
      ).symbol.asClass
    }

    private object nmeNative {
      val hasNext = termName("hasNext")
      val next = termName("next")
      val nextName = termName("nextName")
      val Value = termName("Value")
      val Val = termName("Val")
    }
  }

}
