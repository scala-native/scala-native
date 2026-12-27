package scala.scalanative.nscplugin

import dotty.tools.dotc.ast.tpd._
import dotty.tools.dotc.core.Contexts._
import dotty.tools.dotc.core.Flags._
import dotty.tools.dotc.core.StdNames.nme
import dotty.tools.dotc.core.Symbols._
import dotty.tools.dotc.core.Types._
import dotty.tools.dotc.report

import scala.scalanative.nscplugin.CompilerCompat.SymUtils._

object AtomicInterop {
  val NotFollowedByOperation =
    "`.atomic` must be directly followed by an operation on a variable, e.g. `x.atomic.load()`: " +
      "it cannot be stored or passed. Named arguments have to be in order"
}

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
trait AtomicInterop { self: NativeInteropUtil =>

  /** Whether it is an operation on `variable.atomic` */
  protected def isAtomicOperation(fun: Tree)(using Context): Boolean = fun match {
    case Select(receiver, _) =>
      val sym = strip(receiver).symbol
      sym.name.toString == "atomic" && defnNir.AtomicVariables.contains(sym)
    case _ => false
  }

  protected def rewriteAtomicOperation(app: Apply)(using Context): Tree = {
    val Apply(fun @ Select(atomic, _), args) = app: @unchecked
    val atomicTree = strip(atomic)
    val Select(conversion, _) = atomicTree: @unchecked
    strip(conversion) match {
      case Apply(convert, List(variable)) if convert.symbol.owner == defnNir.AtomicModule.moduleClass =>
        val expectedType = convert.tpe.widen.paramInfoss.head.head
        address(stripCasts(variable), expectedType) match {
          case Right(address) =>
            New(atomicTree.tpe.widenDealias, List(address))
              .withSpan(atomic.span)
              .select(fun.symbol)
              .appliedToArgs(args)
              .withSpan(app.span)
          case Left(message) =>
            report.error(message, variable.srcPos)
            // Not reported again
            ref(defn.Predef_undefined).withSpan(app.span)
        }
      case _ => app
    }
  }

  private def strip(tree: Tree): Tree = tree match {
    case Inlined(_, Nil, expr) => strip(expr)
    case Typed(expr, _)        => strip(expr)
    case Block(Nil, expr)      => strip(expr)
    case _                     => tree
  }

  /** Also the casts to a captured wildcard, the types are compared later */
  private def stripCasts(tree: Tree)(using Context): Tree = strip(tree) match {
    case TypeApply(Select(expr, nme.asInstanceOf_ | nme.asInstanceOfPM), _) => stripCasts(expr)
    case tree                                                               => tree
  }

  private def address(variable: Tree, expectedType: Type)(using Context): Either[String, Tree] = {
    val sym = variable.symbol
    val tpe = variable.tpe.widen
    // The one of the primitive for an opaque type bounded by it
    val cls = {
      val cls = tpe.widenDealias.typeSymbol
      val expected = expectedType.typeSymbol
      if cls.is(Opaque) && expected.isPrimitiveValueClass then expected else cls
    }
    def name = sym.name.show
    lazy val isBoxed = isBoxedInMemory(cls)

    def exactly(address: => Tree): Either[String, Tree] =
      // The type of the operations is inferred, and could be a wider one
      if cls.isPrimitiveValueClass || expectedType <:< tpe then Right(address)
      else Left(s"Atomic operations of ${expectedType.show} on a variable of type ${tpe.show}")

    variable match {
      case Apply(Select(array, _), List(index)) if sym == defn.Array_apply =>
        if isBoxed || cls == defnNir.RawPtrClass || cls == defnNir.RawSizeClass
        then Left(boxed(tpe, "an element of an array"))
        else
          runtimeArray(cls) match {
            case Some(arrayClass) =>
              exactly(
                array
                  .select(nme.asInstanceOf_)
                  .appliedToType(arrayClass.typeRef)
                  .select(arrayClass.requiredMethod("atRaw"))
                  .appliedTo(index)
              )
            case None => Left(s"Atomic operations need the type of the elements, but found an Array[${tpe.show}]")
          }

      case Apply(Select(ptr, _), _) if sym == defnNir.Ptr_load =>
        val pointee = ptr.tpe.widenDealias.baseType(defnNir.PtrClass).argInfos.head
        if isRef(expectedType) && (isBoxed || !cls.isClass)
        then Left(s"Atomic operations are not supported on the value of a ${ptr.tpe.widen.show}")
        else exactly(ref(defnNir.RuntimePackage_toRawPtr).appliedToType(pointee).appliedTo(ptr))

      case _: Ident | _: Select if sym.exists && sym.owner.isClass && !sym.is(Method) =>
        if !sym.is(Mutable) then Left(s"Atomic operations need a variable, but $name is immutable")
        else if sym.owner.is(Trait) || sym.is(Deferred) then
          Left(s"Atomic operations need a field of a class, but $name is a member of ${sym.owner.show}")
        else if sym.is(JavaDefined) || sym.isExtern then
          Left(s"Atomic operations need a field of a Scala class, use a pointer to $name")
        else if isBoxed then Left(boxed(tpe, "a field"))
        else exactly(ref(fieldRawPtr(cls)).appliedTo(variable))

      case _: Ident if sym.is(Mutable) =>
        Left(s"Atomic operations are not supported on the local variable $name, use a field or a pointer")

      case _ =>
        Left("Atomic operations need a variable: a `var` of a class or an object, an element of an array or `!ptr`")
    }
  }

  private def isRef(tpe: Type)(using Context): Boolean =
    !tpe.widenDealias.typeSymbol.isPrimitiveValueClass && !atomicOfNative(tpe)

  private def atomicOfNative(tpe: Type)(using Context): Boolean = {
    val cls = tpe.widenDealias.typeSymbol
    cls == defnNir.PtrClass || isNativeNumber(cls)
  }

  private def isNativeNumber(cls: Symbol)(using Context): Boolean =
    cls == defnNir.SizeClass || cls == defnNir.UByteClass || cls == defnNir.UShortClass ||
      cls == defnNir.UIntClass || cls == defnNir.ULongClass || cls == defnNir.USizeClass

  /** Objects in fields and arrays, but not in the memory of a pointer */
  private def isBoxedInMemory(cls: Symbol)(using Context): Boolean =
    cls.isClass && (cls == defnNir.PtrClass || isNativeNumber(cls) || cls.derivesFrom(defnNir.CFuncPtrClass) ||
    cls.derivesFrom(defnNir.CArrayClass) || defnNir.CStructClasses.contains(cls))

  private def boxed(tpe: Type, where: String)(using Context): String =
    s"Atomic operations are not supported on a ${tpe.show} in $where: it is boxed there. " +
      "Use a primitive type and convert, or native memory"

  private def fieldRawPtr(cls: Symbol)(using Context): Symbol = {
    def of(cls: Symbol) = defnNir.IntrinsicsInternal_fieldRawPtr
      .find(_.info.paramInfoss.head.head.typeSymbol == cls)
    of(cls).orElse(of(defn.ObjectClass)).get
  }

  private def runtimeArray(cls: Symbol)(using Context): Option[ClassSymbol] = {
    val name =
      if cls.isPrimitiveValueClass then Some(cls.name.show)
      // Of a type bounded by AnyRef, or the operations would not be found
      else if cls.exists then Some("Object")
      else None
    name.map(name => requiredClass(s"scala.scalanative.runtime.${name}Array"))
  }
}
