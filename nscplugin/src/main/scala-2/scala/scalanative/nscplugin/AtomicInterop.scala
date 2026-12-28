package scala.scalanative
package nscplugin

import scala.tools.nsc.Global

// scalafmt: { maxColumn = 120 }
private[nscplugin] object AtomicInterop {
  val NotVariable =
    "Atomic operations need a variable: a `var` of a class or an object, an element of an array or `!ptr`"
  val Captured =
    "An atomic cannot be captured by a closure, a local method or a class: use the variable there, or a parameter"
  val Boxed = "An atomic cannot be boxed, e.g. to store it in a collection"
  def stored(where: String) = s"An atomic cannot be stored in $where, only in a local val: use the variable there"
  def raw(tpe: String) =
    s"Atomic operations are not supported on a $tpe, an internal primitive: use a pointer to a Ptr or Size"
}

/** Replaces `variable.atomic` by operations on its address.
 *
 *  {{{
 *  obj.field.atomic  // new AtomicInt(Intrinsics.internal.fieldRawPtr(obj.field))
 *  array(i).atomic   // new AtomicInt(array.asInstanceOf[IntArray].atRaw(i))
 *  (!ptr).atomic     // new AtomicInt(toRawPtr(ptr))
 *  }}}
 *  `AtomicInt` is a value class, so there is only the address at runtime.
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

  protected def isAtomicVariable(tree: Select): Boolean =
    tree.name == atomicName && tree.symbol != null && tree.symbol != NoSymbol &&
      tree.symbol.owner.owner == AtomicModuleClass

  /** `atomic` is the tree of `variable.atomic` */
  protected def rewriteAtomicVariable(atomic: Select): Tree = {
    val rewritten = strip(atomic.qualifier) match {
      case Apply(convert, List(variable)) if convert.symbol.owner == AtomicModuleClass =>
        variableAddress(strip(variable), convert.tpe.params.head.tpe)
      case _ => Left(AtomicInterop.NotVariable)
    }
    rewritten match {
      case Right(address) =>
        val tpe = atomic.tpe.finalResultType.dealiasWiden
        val constructor = tpe.typeSymbol.primaryConstructor
        val select = Select(New(TypeTree(tpe)).setType(tpe), constructor)
          .setType(tpe.memberType(constructor))
        atPos(atomic.pos)(Apply(select, List(address)).setType(tpe))
      case Left(message) =>
        reporter.error(atomic.qualifier.pos, message)
        atomic
    }
  }

  private def isAtomic(tpe: Type): Boolean = tpe != null && AtomicClasses.contains(tpe.dealiasWiden.typeSymbol)

  /** Atomics are addresses the GC does not see in the heap, and outlive the memory of a pointer there: keeps them in
   *  the method that takes them. Boxed ones are found in NirGenExpr.
   */
  protected class AtomicEscapeCheck extends Traverser {
    private val definedIn = scala.collection.mutable.Map.empty[Symbol, Tree]
    private var scope: Tree = EmptyTree

    private def inScope(tree: Tree)(body: => Unit): Unit = {
      val saved = scope
      scope = tree
      try body
      finally scope = saved
    }

    override def traverse(tree: Tree): Unit = tree match {
      case ValDef(_, _, tpt, _) =>
        val sym = tree.symbol
        if (isAtomic(tpt.tpe)) {
          if (sym.owner.isClass) reporter.error(tree.pos, AtomicInterop.stored("a field"))
          else if (sym.isLazy) reporter.error(tree.pos, AtomicInterop.stored("a lazy val"))
          else definedIn(sym) = scope
        }
        super.traverse(tree)
      case _: Bind =>
        if (tree.symbol.isTerm && isAtomic(tree.symbol.tpe)) definedIn(tree.symbol) = scope
        super.traverse(tree)
      case _: DefDef | _: Function | _: ImplDef =>
        // Values of traits have only a getter
        val sym = tree.symbol
        if (tree.isInstanceOf[DefDef] && sym.isGetter && sym.owner.isTrait && isAtomic(sym.tpe.finalResultType))
          reporter.error(tree.pos, AtomicInterop.stored("a field"))
        inScope(tree)(super.traverse(tree))
      case _: Ident =>
        if (definedIn.get(tree.symbol).exists(_ ne scope)) reporter.error(tree.pos, AtomicInterop.Captured)
      case Apply(fun, args) if definedIn.nonEmpty =>
        traverse(fun)
        val params = if (fun.tpe == null) Nil else fun.tpe.params
        args.zipAll(params, EmptyTree, NoSymbol).foreach {
          case (arg, param) if param.isByNameParam => inScope(arg)(traverse(arg))
          case (arg, _)                            => traverse(arg)
        }
      case _ => super.traverse(tree)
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
      // Classes to the compiler, would be references
      case _ if cls == RawPtrClass || cls == RawSizeClass =>
        Left(AtomicInterop.raw(tpe.toString))

      case Apply(Select(array, _), List(index)) if sym == Array_apply =>
        if (isBoxed) Left(boxed(tpe, "an element of an array"))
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
        Left(AtomicInterop.NotVariable)
    }
  }

  private def boxed(tpe: Type, where: String): String =
    s"Atomic operations are not supported on a $tpe in $where: it is boxed there. " +
      "Use a primitive type and convert, or native memory"

  protected def isExternType(sym: Symbol): Boolean
}
