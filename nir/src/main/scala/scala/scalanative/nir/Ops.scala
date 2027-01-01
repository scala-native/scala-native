package scala.scalanative
package nir

import scala.annotation.nowarn
import scala.runtime.{AbstractFunction3, AbstractFunction4}
import scala.util.hashing.MurmurHash3

import util.unreachable

sealed abstract class Op {
  self: Product =>
  override lazy val hashCode = MurmurHash3.productHash(self): @nowarn

  final def resty: Type = this match {
    case Op.Call(Type.Function(_, ret), _, _) => ret
    case Op.Load(ty, _, _, _, _)              => ty
    case Op.Store(_, _, _, _, _, _)           => Type.Unit
    case Op.Elem(_, _, _)                     => Type.Ptr
    case Op.Extract(aggr, indexes) => aggr.ty.elemty(indexes.map(Val.Int(_)))
    case Op.Insert(aggr, _, _)     => aggr.ty
    case Op.Stackalloc(ty, _)      => Type.Ptr
    case Op.Bin(_, ty, _, _)       => ty
    case Op.Comp(_, ty, _, _)      =>
      ty match {
        case Type.Vector(_, lanes) => Type.Vector(Type.Bool, lanes)
        case _                     => Type.Bool
      }
    case Op.Conv(_, ty, _)                => ty
    case Op.Fence(_)                      => Type.Unit
    case Op.AtomicLoad(ty, _, _)          => ty
    case Op.AtomicStore(_, _, _, _)       => Type.Unit
    case Op.AtomicUpdate(_, ty, _, _, _)  => ty
    case Op.CmpXchg(ty, _, _, _, _, _, _) =>
      Type.StructValue(Seq(ty, Type.Bool))
    case Op.AtomicFence(_, _)         => Type.Unit
    case Op.VectorExtract(vec, _)     => Type.laneType(vec.ty)
    case Op.VectorInsert(vec, _, _)   => vec.ty
    case Op.VectorShuffle(l, _, mask) =>
      Type.Vector(Type.laneType(l.ty), mask.length)

    case Op.Classalloc(n, _)    => Type.Ref(n, exact = true, nullable = false)
    case Op.Lambda(desc, _, _)  => desc.resultType
    case Op.Fieldload(ty, _, _) => ty
    case Op.Fieldstore(ty, _, _, _) => Type.Unit
    case Op.Field(_, _)             => Type.Ptr
    case Op.Method(_, _)            => Type.Ptr
    case Op.Dynmethod(_, _)         => Type.Ptr
    case Op.Module(n) => Type.Ref(n, exact = true, nullable = false)
    case Op.As(ty, _) => ty
    case Op.Is(_, _)  => Type.Bool
    case Op.Copy(v)   => v.ty
    case Op.SizeOf(_) | Op.AlignmentOf(_) => Type.Size
    case Op.Box(refty: Type.RefKind, _)   =>
      val nullable = Type.isPtrBox(refty)
      Type.Ref(refty.className, exact = true, nullable = nullable)
    case Op.Unbox(ty, _)           => Type.unbox(ty)
    case Op.Var(ty)                => Type.Var(ty)
    case Op.Varload(slot)          => val Type.Var(ty) = slot.ty: @unchecked; ty
    case Op.Varstore(slot, _)      => Type.Unit
    case Op.Arrayalloc(ty, _, _)   => Type.Array(ty, nullable = false)
    case Op.Arrayload(ty, _, _)    => ty
    case Op.Arraystore(_, _, _, _) => Type.Unit
    case Op.Arraylength(_)         => Type.Int
    case _                         =>
      throw new Exception(s"nir/Ops#resty ${this} not in set of expected Ops.")
  }

  final def show: String = nir.Show(this)

  /** Op is pure if it doesn't have any side-effects, including:
   *
   *  * doesn't throw exceptions * doesn't perform any unsafe reads or writes
   *  from the memory * doesn't call foreign code
   *
   *  Recomputing pure op will always yield to the same result.
   */
  final def isPure: Boolean = this match {
    case _: Op.Elem | _: Op.Extract | _: Op.Insert | _: Op.Comp | _: Op.Conv |
        _: Op.Is | _: Op.Copy | _: Op.SizeOf | _: Op.Vector =>
      true
    // Division and modulo on integers is only pure if
    // divisor is a canonical non-zero value.
    case Op.Bin(Bin.Sdiv | Bin.Udiv | Bin.Srem | Bin.Urem, _: Type.I, _, div) =>
      if (div.isCanonical && !div.isZero) {
        true
      } else {
        false
      }
    case _: Op.Bin =>
      true
    case _ =>
      false
  }

  /** Op is idempotent if re-evaluation of the operation with the same arguments
   *  is going to produce the same results, without any extra side effects as
   *  long as previous evaluation did not throw.
   */
  final def isIdempotent: Boolean = this match {
    case op if op.isPure =>
      true
    // Division and modulo are non-pure but idempotent.
    case op: Op.Bin =>
      true
    case _: Op.Field | _: Op.Method | _: Op.Dynmethod | _: Op.Module |
        _: Op.Box | _: Op.Unbox | _: Op.Arraylength =>
      true
    case _ =>
      false
  }

  final def isCommutative: Boolean = this match {
    case Op.Bin(bin, _, _, _) =>
      import Bin._
      bin match {
        case Iadd | Imul | And | Or | Xor | Fadd | Fmul =>
          true
        case Isub | Fsub | Sdiv | Udiv | Fdiv | Srem | Urem | Frem | Shl |
            Lshr | Ashr =>
          false
      }
    case Op.Comp(comp, _, _, _) =>
      import Comp._
      comp match {
        case Ieq | Ine => true
        case _         => false
      }
    case _ =>
      false
  }
}
object Op {
  // low-level
  final case class Call(ty: Type.Function, ptr: Val, args: Seq[Val]) extends Op

  // `access` and `alignment` were added within the 0.5.x series. The overloads
  // of `this`, `apply` and `copy` without them, and the function types of the
  // companions, keep code compiled against older versions linking. An explicit
  // `copy` disables the synthetic one, so both have to be defined.

  /** @param alignment
   *    Alignment of `ptr` in bytes, None for the one of `ty`, at most a word.
   */
  final case class Load(
      ty: Type,
      ptr: Val,
      memoryOrder: Option[MemoryOrder] = None,
      access: MemoryAccess = MemoryAccess.Raw,
      alignment: Option[Int] = None
  ) extends Op {
    def this(ty: Type, ptr: Val, memoryOrder: Option[MemoryOrder]) =
      this(ty, ptr, memoryOrder, MemoryAccess.Raw, None)

    def copy(
        ty: Type = this.ty,
        ptr: Val = this.ptr,
        memoryOrder: Option[MemoryOrder] = this.memoryOrder,
        access: MemoryAccess = this.access,
        alignment: Option[Int] = this.alignment
    ): Load = new Load(ty, ptr, memoryOrder, access, alignment)

    def copy(ty: Type, ptr: Val, memoryOrder: Option[MemoryOrder]): Load =
      new Load(ty, ptr, memoryOrder, this.access, this.alignment)
  }
  object Load extends AbstractFunction3[Type, Val, Option[MemoryOrder], Load] {
    def apply(ty: Type, ptr: Val, memoryOrder: Option[MemoryOrder]): Load =
      new Load(ty, ptr, memoryOrder, MemoryAccess.Raw, None)
  }

  /** @param alignment
   *    Alignment of `ptr` in bytes, None for the one of `ty`, at most a word.
   */
  final case class Store(
      ty: Type,
      ptr: Val,
      value: Val,
      memoryOrder: Option[MemoryOrder] = None,
      access: MemoryAccess = MemoryAccess.Raw,
      alignment: Option[Int] = None
  ) extends Op {
    def this(
        ty: Type,
        ptr: Val,
        value: Val,
        memoryOrder: Option[MemoryOrder]
    ) = this(ty, ptr, value, memoryOrder, MemoryAccess.Raw, None)

    def copy(
        ty: Type = this.ty,
        ptr: Val = this.ptr,
        value: Val = this.value,
        memoryOrder: Option[MemoryOrder] = this.memoryOrder,
        access: MemoryAccess = this.access,
        alignment: Option[Int] = this.alignment
    ): Store = new Store(ty, ptr, value, memoryOrder, access, alignment)

    def copy(
        ty: Type,
        ptr: Val,
        value: Val,
        memoryOrder: Option[MemoryOrder]
    ): Store =
      new Store(ty, ptr, value, memoryOrder, this.access, this.alignment)
  }
  object Store
      extends AbstractFunction4[Type, Val, Val, Option[MemoryOrder], Store] {
    def apply(
        ty: Type,
        ptr: Val,
        value: Val,
        memoryOrder: Option[MemoryOrder]
    ): Store = new Store(ty, ptr, value, memoryOrder, MemoryAccess.Raw, None)
  }
  final case class Elem(ty: Type, ptr: Val, indexes: Seq[Val]) extends Op
  final case class Extract(aggr: Val, indexes: Seq[Int]) extends Op
  final case class Insert(aggr: Val, value: Val, indexes: Seq[Int]) extends Op
  final case class Stackalloc(ty: Type, n: Val) extends Op
  final case class Bin(bin: nir.Bin, ty: Type, l: Val, r: Val) extends Op
  final case class Comp(comp: nir.Comp, ty: Type, l: Val, r: Val) extends Op
  final case class Conv(conv: nir.Conv, ty: Type, value: Val) extends Op
  final case class Fence(memoryOrder: MemoryOrder) extends Op

  /** Atomics, whose order may not be constant, a MemoryOrder.Value. Lowering
   *  switches on one that is not.
   */
  sealed abstract class Atomic extends Op {
    self: Product =>
    def ty: Type
    def vals: Seq[Val]
    def mapVals(f: Val => Val): Atomic
  }
  final case class AtomicLoad(ty: Type, ptr: Val, order: Val) extends Atomic {
    def vals: Seq[Val] = Seq(ptr, order)
    def mapVals(f: Val => Val): Atomic = copy(ptr = f(ptr), order = f(order))
  }
  final case class AtomicStore(ty: Type, ptr: Val, value: Val, order: Val)
      extends Atomic {
    def vals: Seq[Val] = Seq(ptr, value, order)
    def mapVals(f: Val => Val): Atomic =
      copy(ptr = f(ptr), value = f(value), order = f(order))
  }

  /** Yields the previous value. */
  final case class AtomicUpdate(
      update: nir.AtomicUpdate,
      ty: Type,
      ptr: Val,
      value: Val,
      order: Val
  ) extends Atomic {
    def vals: Seq[Val] = Seq(ptr, value, order)
    def mapVals(f: Val => Val): Atomic =
      copy(ptr = f(ptr), value = f(value), order = f(order))
  }

  /** Yields the previous value and whether it was replaced, as LLVM. */
  final case class CmpXchg(
      ty: Type,
      ptr: Val,
      expected: Val,
      desired: Val,
      weak: Boolean,
      success: Val,
      failure: Val
  ) extends Atomic {
    def vals: Seq[Val] = Seq(ptr, expected, desired, success, failure)
    def mapVals(f: Val => Val): Atomic = copy(
      ptr = f(ptr),
      expected = f(expected),
      desired = f(desired),
      success = f(success),
      failure = f(failure)
    )
  }

  /** `atomic_thread_fence`, or `atomic_signal_fence` if `singleThread`. */
  final case class AtomicFence(order: Val, singleThread: Boolean)
      extends Atomic {
    def ty: Type = Type.Unit
    def vals: Seq[Val] = Seq(order)
    def mapVals(f: Val => Val): Atomic = copy(order = f(order))
  }

  /** Operations on lanes of vectors. */
  sealed abstract class Vector extends Op {
    self: Product =>
    def vals: Seq[Val]
    def mapVals(f: Val => Val): Vector
  }

  /** Reads a lane of a vector. The result is undefined if `idx`, an `Int`, is
   *  not an index of a lane. Unlike the path of `Extract`, it can be computed
   *  at run time.
   */
  final case class VectorExtract(vec: Val, idx: Val) extends Vector {
    def vals: Seq[Val] = Seq(vec, idx)
    def mapVals(f: Val => Val): Vector = copy(vec = f(vec), idx = f(idx))
  }

  /** Copy of a vector with a lane replaced. The result is undefined if `idx`,
   *  an `Int`, is not an index of a lane.
   */
  final case class VectorInsert(vec: Val, value: Val, idx: Val) extends Vector {
    def vals: Seq[Val] = Seq(vec, value, idx)
    def mapVals(f: Val => Val): Vector =
      copy(vec = f(vec), value = f(value), idx = f(idx))
  }

  /** Vector of the lanes of `l` and `r` selected by `mask`, which indexes the
   *  lanes of `l` followed by the lanes of `r`.
   */
  final case class VectorShuffle(l: Val, r: Val, mask: Seq[Int])
      extends Vector {
    def vals: Seq[Val] = Seq(l, r)
    def mapVals(f: Val => Val): Vector = copy(l = f(l), r = f(r))
  }

  // high-level
  final case class Classalloc(name: Global.Top, zone: Option[Val]) extends Op
  final case class Fieldload(ty: Type, obj: Val, name: Global.Member) extends Op
  final case class Fieldstore(
      ty: Type,
      obj: Val,
      name: Global.Member,
      value: Val
  ) extends Op
  final case class Field(obj: Val, name: Global.Member) extends Op
  final case class Method(obj: Val, sig: Sig) extends Op
  final case class Dynmethod(obj: Val, sig: Sig) extends Op
  final case class Module(name: Global.Top) extends Op
  final case class As(ty: Type, obj: Val) extends Op
  final case class Is(ty: Type, obj: Val) extends Op
  final case class Copy(value: Val) extends Op
  final case class SizeOf(ty: Type) extends Op
  final case class AlignmentOf(ty: Type) extends Op
  final case class Box(ty: Type, obj: Val) extends Op
  final case class Unbox(ty: Type, obj: Val) extends Op
  final case class Var(ty: Type) extends Op
  final case class Varload(slot: Val) extends Op
  final case class Varstore(slot: Val, value: Val) extends Op
  final case class Arrayalloc(ty: Type, init: Val, zone: Option[Val]) extends Op
  final case class Arrayload(ty: Type, arr: Val, idx: Val) extends Op
  final case class Arraystore(ty: Type, arr: Val, idx: Val, value: Val)
      extends Op
  final case class Arraylength(arr: Val) extends Op

  /** Allocates a lambda of shape `desc` whose SAM calls static `impl` with
   *  `captures` prepended to its arguments.
   */
  final case class Lambda(
      desc: LambdaDescriptor,
      impl: Val.Global,
      captures: Seq[Val]
  ) extends Op
}
