package scala.scalanative.nscplugin

import dotty.tools.dotc.ast.tpd._
import dotty.tools.dotc.core.Contexts._
import dotty.tools.dotc.core.Flags._
import dotty.tools.dotc.core.Names.termName
import dotty.tools.dotc.core.StdNames.nme
import dotty.tools.dotc.core.Symbols._
import dotty.tools.dotc.core.TypeErasure
import dotty.tools.dotc.core.Types._
import dotty.tools.dotc.plugins.PluginPhase
import dotty.tools.dotc.report

import scala.scalanative.nscplugin.CompilerCompat.SymUtils._

// scalafmt: { maxColumn = 120 }
object AtomicInterop {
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
trait AtomicInterop { self: PluginPhase & NativeInteropUtil =>
  import AtomicInterop.NotVariable

  private val atomicName = termName("atomic")

  protected def isAtomicVariable(tree: Select)(using Context): Boolean =
    tree.name == atomicName && tree.symbol.maybeOwner.maybeOwner == defnNir.AtomicModule.moduleClass

  /** `atomic` is the tree of `variable.atomic` */
  protected def rewriteAtomicVariable(atomic: Select)(using Context): Tree = {
    val rewritten = strip(atomic.qualifier) match {
      case Apply(convert, List(variable)) if convert.symbol.owner == defnNir.AtomicModule.moduleClass =>
        address(stripCasts(variable), convert.tpe.widen.paramInfoss.head.head)
      case _ => Left(NotVariable)
    }
    val rawPtr = rewritten match {
      case Right(address) => address
      case Left(message)  =>
        report.error(message, atomic.qualifier.srcPos)
        nullLiteral
    }
    New(atomic.tpe.widenDealias, List(rawPtr)).withSpan(atomic.span)
  }

  /** Atomics are addresses the GC does not see in the heap, and outlive the memory of a pointer there: keeps them in
   *  the method that takes them. Boxed ones are found in NirGenExpr.
   */
  protected class AtomicEscapeCheck extends TreeTraverser {
    private val definedIn = scala.collection.mutable.Map.empty[Symbol, Tree]
    private var scope: Tree = EmptyTree

    private def inScope(tree: Tree)(body: => Unit): Unit = {
      val saved = scope
      scope = tree
      try body
      finally scope = saved
    }

    def traverse(tree: Tree)(using Context): Unit = tree match {
      case tree: ValOrDefDef if tree.symbol.is(Inline) && tree.symbol.is(Method) => ()
      case tree: ValDef                                                          =>
        val sym = tree.symbol
        if defnNir.isAtomic(tree.tpt.tpe) then
          if sym.owner.isClass then report.error(AtomicInterop.stored("a field"), tree.srcPos)
          else if sym.is(Lazy) then report.error(AtomicInterop.stored("a lazy val"), tree.srcPos)
          else definedIn(sym) = scope
        traverseChildren(tree)
      case tree: Bind =>
        if tree.symbol.isTerm && defnNir.isAtomic(tree.symbol.info) then definedIn(tree.symbol) = scope
        traverseChildren(tree)
      case _: DefDef | TypeDef(_, _: Template) => inScope(tree)(traverseChildren(tree))
      case tree: Ident                         =>
        if definedIn.nonEmpty && definedIn.get(tree.symbol).exists(_ ne scope) then
          report.error(AtomicInterop.Captured, tree.srcPos)
      case Apply(fun, args) if definedIn.nonEmpty =>
        traverse(fun)
        val params = fun.tpe.widen match {
          case tpe: MethodType => tpe.paramInfos
          case _               => Nil
        }
        args.zipAll(params, EmptyTree, NoType).foreach { (arg, param) =>
          if param.isInstanceOf[ExprType] then inScope(arg)(traverse(arg)) else traverse(arg)
        }
      case _ => traverseChildren(tree)
    }
  }

  protected def strip(tree: Tree): Tree = tree match {
    case Inlined(_, Nil, expr) => strip(expr)
    case Typed(expr, _)        => strip(expr)
    case Block(Nil, expr)      => strip(expr)
    case _                     => tree
  }

  /** Also the casts to a captured wildcard, the types are compared later. Others are checked and need the value. */
  private def stripCasts(tree: Tree)(using Context): Tree = {
    def erased(tpe: Type) = TypeErasure.erasure(tpe.widen)
    strip(tree) match {
      case TypeApply(Select(expr, nme.asInstanceOf_ | nme.asInstanceOfPM), List(tpt))
          if erased(expr.tpe) =:= erased(tpt.tpe) =>
        stripCasts(expr)
      case tree => tree
    }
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
      // Classes to the compiler, would be references
      case _ if cls == defnNir.RawPtrClass || cls == defnNir.RawSizeClass =>
        Left(AtomicInterop.raw(tpe.show))

      case Apply(Select(array, _), List(index)) if sym == defn.Array_apply =>
        if isBoxed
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
        val expected = expectedType.widenDealias.typeSymbol
        if !expected.isPrimitiveValueClass && !isNative(expected) && (isBoxed || !cls.isClass)
        then Left(s"Atomic operations are not supported on the value of a ${ptr.tpe.widen.show}")
        else exactly(ref(defnNir.RuntimePackage_toRawPtr).appliedToType(pointee).appliedTo(ptr))

      case _: Ident | _: Select if sym.exists && sym.owner.isClass && !sym.is(Method) =>
        if !sym.is(Mutable) then Left(s"Atomic operations need a variable, but $name is immutable")
        else if sym.owner.is(Trait) || sym.is(Deferred) then
          Left(s"Atomic operations need a field of a class, but $name is a member of ${sym.owner.show}")
        else if sym.is(JavaDefined) || sym.isExtern then
          Left(s"Atomic operations need a field of a Scala class, use a pointer to $name")
        // An object in a field of a generic type, also of a primitive one, e.g. in Box[Int]
        else if isBoxed || (cls.isPrimitiveValueClass && !isStoredAsPrimitive(sym)) then Left(boxed(tpe, "a field"))
        else exactly(ref(fieldRawPtr(cls)).appliedTo(variable))

      case _: Ident if sym.is(Mutable) =>
        Left(s"Atomic operations are not supported on the local variable $name, use a field or a pointer")

      case _ =>
        Left(NotVariable)
    }
  }

  private def isNative(cls: Symbol)(using Context): Boolean =
    cls == defnNir.PtrClass || cls == defnNir.SizeClass || defnNir.BoxUnsignedMethod.contains(cls)

  /** Objects in fields and arrays, but not in the memory of a pointer */
  private def isBoxedInMemory(cls: Symbol)(using Context): Boolean =
    cls.isClass && (isNative(cls) || cls.derivesFrom(defnNir.CFuncPtrClass) ||
    cls.derivesFrom(defnNir.CArrayClass) || defnNir.CStructClasses.contains(cls))

  private def isStoredAsPrimitive(field: Symbol)(using Context): Boolean =
    TypeErasure.erasure(field.info).typeSymbol.isPrimitiveValueClass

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
