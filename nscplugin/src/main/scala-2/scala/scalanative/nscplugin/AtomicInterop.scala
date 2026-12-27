package scala.scalanative
package nscplugin

import scala.tools.nsc.Global

// scalafmt: { maxColumn = 120 }
/** Replaces the variable of `variable.atomic.operation(...)` by its address.
 *
 *  {{{
 *  obj.field.atomic.load()  // new AtomicInt(Intrinsics.internal.fieldRawPtr(obj.field)).load()
 *  array(i).atomic.load()   // new AtomicInt(array.asInstanceOf[IntArray].atRaw(i)).load()
 *  (!ptr).atomic.load()     // new AtomicInt(toRawPtr(ptr)).load()
 *  }}}
 *  `AtomicInt` is a value class, so there are only calls on the address.
 */
private[nscplugin] trait AtomicInterop[G <: Global with Singleton] {
  self: NirPhase[G] =>

  import global._
  import global.definitions._

  import nirAddons._
  import nirAddons.nirDefinitions._

  private lazy val AtomicModuleClass =
    rootMirror.getRequiredModule("scala.scalanative.concurrent.atomic").moduleClass
  private lazy val PtrLoadMethod = getMember(PtrClass, TermName("unary_!").encodedName)
  private lazy val RuntimePackageObject = rootMirror.getRequiredModule("scala.scalanative.runtime.package")
  private lazy val ToRawPtrMethod = getMember(RuntimePackageObject, TermName("toRawPtr"))
  private lazy val NativeNumberClasses =
    Set[Symbol](SizeClass, UByteClass, UShortClass, UIntClass, ULongClass, USizeClass)
  private lazy val BoxedInMemoryClasses =
    NativeNumberClasses.toList ++ List(PtrClass, CFuncPtrClass, CArrayClass) ++ CStructClass

  private val atomicName = TermName("atomic")

  /** `variable.atomic`, whatever it is */
  protected object AtomicVariable {
    def unapply(tree: Tree): Option[Tree] = tree match {
      case Select(conversion, `atomicName`)
          if tree.symbol != null && tree.symbol != NoSymbol && tree.symbol.owner.owner == AtomicModuleClass =>
        strip(conversion) match {
          case Apply(_, List(variable)) => Some(strip(variable))
          case _                        => None
        }
      case Typed(expr, _) => unapply(expr)
      case _              => None
    }
  }

  protected def atomicNotFollowedByOperation(tree: Tree): Unit = reporter.error(
    tree.pos,
    "`.atomic` must be directly followed by an operation on a variable, e.g. `x.atomic.load()`: " +
      "it cannot be stored or passed. Named arguments have to be in order"
  )

  /** `atomic` is the tree of `variable.atomic` */
  protected def rewriteAtomicVariable(atomic: Tree, variable: Tree): Option[Tree] = {
    val Select(conversion, _) = strip(atomic)
    val Apply(convert, _) = strip(conversion)
    val expectedType = convert.tpe.params.head.tpe
    variableAddress(variable, expectedType) match {
      case Right(address) =>
        val tpe = atomic.tpe.dealiasWiden
        val constructor = tpe.typeSymbol.primaryConstructor
        val select = Select(New(TypeTree(tpe)).setType(tpe), constructor)
          .setType(tpe.memberType(constructor))
        Some(atPos(atomic.pos)(Apply(select, List(address)).setType(tpe)))
      case Left(message) =>
        reporter.error(variable.pos, message)
        None
    }
  }

  private def strip(tree: Tree): Tree = tree match {
    case Typed(expr, _)   => strip(expr)
    case Block(Nil, expr) => strip(expr)
    case _                => tree
  }

  /** Unlike the type of the tree, wildcards are not opened to skolems */
  private def declaredType(variable: Tree): Type = variable match {
    case Apply(Select(array, _), _) if variable.symbol == Array_apply =>
      array.tpe.dealiasWiden.baseType(ArrayClass).typeArgs.headOption.getOrElse(variable.tpe)
    case Apply(Select(ptr, _), _) if variable.symbol == PtrLoadMethod =>
      ptr.tpe.dealiasWiden.baseType(PtrClass).typeArgs.headOption.getOrElse(variable.tpe)
    case Select(qualifier, _) if variable.symbol.owner.isClass => qualifier.tpe.memberType(variable.symbol)
    case _: Ident if variable.symbol.owner.isClass             => variable.symbol.tpe
    case _                                                     => variable.tpe
  }

  private def variableAddress(variable: Tree, expectedType: Type): Either[String, Tree] = {
    val sym = variable.symbol
    val tpe = declaredType(variable).finalResultType.widen
    val cls = tpe.dealiasWiden.typeSymbol
    val isBoxed = BoxedInMemoryClasses.exists(cls.isNonBottomSubClass(_))
    def name = sym.nameString

    def exactly(address: => Tree): Either[String, Tree] =
      // The type of the operations is inferred, and could be a wider one
      if (expectedType <:< tpe) Right(address)
      else Left(s"Atomic operations of $expectedType on a variable of type $tpe")

    def isField = variable match {
      case _: Ident | _: Select => sym != null && sym != NoSymbol && sym.owner.isClass
      case _                    => false
    }

    variable match {
      case Apply(Select(array, _), List(index)) if sym == Array_apply =>
        if (isBoxed || cls == RawPtrClass || cls == RawSizeClass) Left(boxed(tpe, "an element of an array"))
        else
          exactly {
            val name = if (isPrimitiveValueClass(cls)) cls.name.toString else "Object"
            val arrayClass = rootMirror.getRequiredClass(s"scala.scalanative.runtime.${name}Array")
            val runtimeArray = gen.mkAttributedCast(array, arrayClass.tpe)
            val atRaw = getMember(arrayClass, TermName("atRaw"))
            Apply(gen.mkAttributedSelect(runtimeArray, atRaw), List(index)).setType(RawPtrClass.tpe)
          }

      case Apply(Select(ptr, _), _) if sym == PtrLoadMethod =>
        if (!isPrimitiveValueClass(cls) && !NativeNumberClasses(cls) && cls != PtrClass && (isBoxed || !cls.isClass))
          Left(s"Atomic operations are not supported on the value of a ${ptr.tpe.widen}")
        else
          exactly {
            val pointee = ptr.tpe.dealiasWiden.baseType(PtrClass).typeArgs.head
            val toRawPtr = gen.mkAttributedSelect(gen.mkAttributedRef(RuntimePackageObject), ToRawPtrMethod)
            val applied = TypeApply(toRawPtr, List(TypeTree(pointee)))
              .setType(toRawPtr.tpe.instantiateTypeParams(ToRawPtrMethod.typeParams, List(pointee)).resultType)
            Apply(applied, List(ptr)).setType(RawPtrClass.tpe)
          }

      case _ if isField && (sym.isGetter || !sym.isMethod) && !sym.isModule =>
        val isVar = if (sym.isGetter) sym.setterIn(sym.owner) != NoSymbol || sym.accessed.isVar else sym.isVar
        if (sym.isLazy || !isVar) Left(s"Atomic operations need a variable, but $name is immutable")
        else if (sym.owner.isTrait || sym.isDeferred)
          Left(s"Atomic operations need a field of a class, but $name is a member of ${sym.owner}")
        else if (sym.isJavaDefined || isExternType(sym.owner))
          Left(s"Atomic operations need a field of a Scala class, use a pointer to $name")
        else if (isBoxed) Left(boxed(tpe, "a field"))
        else
          exactly {
            def of(cls: Symbol) = FieldRawPtrMethods.find(_.tpe.params.head.tpe.typeSymbol == cls)
            val method = of(cls).orElse(of(ObjectClass)).get
            Apply(gen.mkAttributedRef(method), List(variable)).setType(RawPtrClass.tpe)
          }

      case _: Ident if sym != null && sym.isVar =>
        Left(s"Atomic operations are not supported on the local variable $name, use a field or a pointer")

      case _ =>
        Left("Atomic operations need a variable: a `var` of a class or an object, an element of an array or `!ptr`")
    }
  }

  private def boxed(tpe: Type, where: String): String =
    s"Atomic operations are not supported on a $tpe in $where: it is boxed there. " +
      "Use a primitive type and convert, or native memory"

  protected def isExternType(sym: Symbol): Boolean
}
