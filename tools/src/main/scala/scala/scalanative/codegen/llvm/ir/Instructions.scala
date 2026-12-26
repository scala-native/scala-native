// scalafmt: { maxColumn = 120 }
package scala.scalanative.codegen.llvm.ir

import scala.scalanative.codegen.llvm.ir.{BitcodeCodes => Code}

/* Opcodes and enumerations carry their name in text and their code in bitcode ([[BitcodeCodes]]). */

private[scalanative] sealed abstract class BinaryOp(val name: String, val code: Int, val isFloat: Boolean)
private[scalanative] object BinaryOp {
  case object Add extends BinaryOp("add", Code.Binop.Add, false)
  case object Sub extends BinaryOp("sub", Code.Binop.Sub, false)
  case object Mul extends BinaryOp("mul", Code.Binop.Mul, false)
  case object UDiv extends BinaryOp("udiv", Code.Binop.UDiv, false)
  case object SDiv extends BinaryOp("sdiv", Code.Binop.SDiv, false)
  case object URem extends BinaryOp("urem", Code.Binop.URem, false)
  case object SRem extends BinaryOp("srem", Code.Binop.SRem, false)
  case object Shl extends BinaryOp("shl", Code.Binop.Shl, false)
  case object LShr extends BinaryOp("lshr", Code.Binop.LShr, false)
  case object AShr extends BinaryOp("ashr", Code.Binop.AShr, false)
  case object And extends BinaryOp("and", Code.Binop.And, false)
  case object Or extends BinaryOp("or", Code.Binop.Or, false)
  case object Xor extends BinaryOp("xor", Code.Binop.Xor, false)
  case object FAdd extends BinaryOp("fadd", Code.Binop.Add, true)
  case object FSub extends BinaryOp("fsub", Code.Binop.Sub, true)
  case object FMul extends BinaryOp("fmul", Code.Binop.Mul, true)
  case object FDiv extends BinaryOp("fdiv", Code.Binop.SDiv, true)
  case object FRem extends BinaryOp("frem", Code.Binop.SRem, true)
}

private[scalanative] sealed abstract class CastOp(val name: String, val code: Int)
private[scalanative] object CastOp {
  case object Trunc extends CastOp("trunc", Code.Cast.Trunc)
  case object ZExt extends CastOp("zext", Code.Cast.ZExt)
  case object SExt extends CastOp("sext", Code.Cast.SExt)
  case object FPToUI extends CastOp("fptoui", Code.Cast.FPToUI)
  case object FPToSI extends CastOp("fptosi", Code.Cast.FPToSI)
  case object UIToFP extends CastOp("uitofp", Code.Cast.UIToFP)
  case object SIToFP extends CastOp("sitofp", Code.Cast.SIToFP)
  case object FPTrunc extends CastOp("fptrunc", Code.Cast.FPTrunc)
  case object FPExt extends CastOp("fpext", Code.Cast.FPExt)
  case object PtrToInt extends CastOp("ptrtoint", Code.Cast.PtrToInt)
  case object IntToPtr extends CastOp("inttoptr", Code.Cast.IntToPtr)
  case object BitCast extends CastOp("bitcast", Code.Cast.BitCast)
  case object AddrSpaceCast extends CastOp("addrspacecast", Code.Cast.AddrSpaceCast)
}

private[scalanative] sealed abstract class IntPredicate(val name: String, val code: Int)
private[scalanative] object IntPredicate {
  case object Eq extends IntPredicate("eq", Code.Predicate.IntEq)
  case object Ne extends IntPredicate("ne", Code.Predicate.IntNe)
  case object Ugt extends IntPredicate("ugt", Code.Predicate.IntUgt)
  case object Uge extends IntPredicate("uge", Code.Predicate.IntUge)
  case object Ult extends IntPredicate("ult", Code.Predicate.IntUlt)
  case object Ule extends IntPredicate("ule", Code.Predicate.IntUle)
  case object Sgt extends IntPredicate("sgt", Code.Predicate.IntSgt)
  case object Sge extends IntPredicate("sge", Code.Predicate.IntSge)
  case object Slt extends IntPredicate("slt", Code.Predicate.IntSlt)
  case object Sle extends IntPredicate("sle", Code.Predicate.IntSle)
}

private[scalanative] sealed abstract class FloatPredicate(val name: String, val code: Int)
private[scalanative] object FloatPredicate {
  case object False extends FloatPredicate("false", Code.Predicate.FloatFalse)
  case object Oeq extends FloatPredicate("oeq", Code.Predicate.FloatOeq)
  case object Ogt extends FloatPredicate("ogt", Code.Predicate.FloatOgt)
  case object Oge extends FloatPredicate("oge", Code.Predicate.FloatOge)
  case object Olt extends FloatPredicate("olt", Code.Predicate.FloatOlt)
  case object Ole extends FloatPredicate("ole", Code.Predicate.FloatOle)
  case object One extends FloatPredicate("one", Code.Predicate.FloatOne)
  case object Ord extends FloatPredicate("ord", Code.Predicate.FloatOrd)
  case object Uno extends FloatPredicate("uno", Code.Predicate.FloatUno)
  case object Ueq extends FloatPredicate("ueq", Code.Predicate.FloatUeq)
  case object Ugt extends FloatPredicate("ugt", Code.Predicate.FloatUgt)
  case object Uge extends FloatPredicate("uge", Code.Predicate.FloatUge)
  case object Ult extends FloatPredicate("ult", Code.Predicate.FloatUlt)
  case object Ule extends FloatPredicate("ule", Code.Predicate.FloatUle)
  case object Une extends FloatPredicate("une", Code.Predicate.FloatUne)
  case object True extends FloatPredicate("true", Code.Predicate.FloatTrue)
}

private[scalanative] sealed abstract class AtomicRMWOp(val name: String, val code: Int)
private[scalanative] object AtomicRMWOp {
  case object Xchg extends AtomicRMWOp("xchg", Code.AtomicRMW.Xchg)
  case object Add extends AtomicRMWOp("add", Code.AtomicRMW.Add)
  case object Sub extends AtomicRMWOp("sub", Code.AtomicRMW.Sub)
  case object And extends AtomicRMWOp("and", Code.AtomicRMW.And)
  case object Nand extends AtomicRMWOp("nand", Code.AtomicRMW.Nand)
  case object Or extends AtomicRMWOp("or", Code.AtomicRMW.Or)
  case object Xor extends AtomicRMWOp("xor", Code.AtomicRMW.Xor)
  case object Max extends AtomicRMWOp("max", Code.AtomicRMW.Max)
  case object Min extends AtomicRMWOp("min", Code.AtomicRMW.Min)
  case object UMax extends AtomicRMWOp("umax", Code.AtomicRMW.UMax)
  case object UMin extends AtomicRMWOp("umin", Code.AtomicRMW.UMin)
  case object FAdd extends AtomicRMWOp("fadd", Code.AtomicRMW.FAdd)
  case object FSub extends AtomicRMWOp("fsub", Code.AtomicRMW.FSub)
  case object FMax extends AtomicRMWOp("fmax", Code.AtomicRMW.FMax)
  case object FMin extends AtomicRMWOp("fmin", Code.AtomicRMW.FMin)
}

private[scalanative] sealed abstract class AtomicOrdering(val name: String, val code: Int)
private[scalanative] object AtomicOrdering {
  case object NotAtomic extends AtomicOrdering("", Code.AtomicOrdering.NotAtomic)
  case object Unordered extends AtomicOrdering("unordered", Code.AtomicOrdering.Unordered)
  case object Monotonic extends AtomicOrdering("monotonic", Code.AtomicOrdering.Monotonic)
  case object Acquire extends AtomicOrdering("acquire", Code.AtomicOrdering.Acquire)
  case object Release extends AtomicOrdering("release", Code.AtomicOrdering.Release)
  case object AcqRel extends AtomicOrdering("acq_rel", Code.AtomicOrdering.AcqRel)
  case object SeqCst extends AtomicOrdering("seq_cst", Code.AtomicOrdering.SeqCst)
}

private[scalanative] sealed abstract class SyncScope(val name: String)
private[scalanative] object SyncScope {
  case object System extends SyncScope("")
  case object SingleThread extends SyncScope("singlethread")
}

/** A calling convention, by its number in LLVM. */
private[scalanative] final case class CallingConv(code: Int) extends AnyVal
private[scalanative] object CallingConv {
  final val C = CallingConv(0)
  final val Fast = CallingConv(8)
  final val Cold = CallingConv(9)
  final val PreserveMost = CallingConv(14)
  final val Tail = CallingConv(18)
}

private[scalanative] sealed abstract class TailCallKind(val name: String)
private[scalanative] object TailCallKind {
  case object None extends TailCallKind("")
  case object Tail extends TailCallKind("tail")
  case object MustTail extends TailCallKind("musttail")
  case object NoTail extends TailCallKind("notail")
}

/** The flags of an instruction or a constant expression: one bitset, each instruction using the bits that apply to it.
 */
private[scalanative] final case class InstFlags(bits: Int) extends AnyVal {
  def |(other: InstFlags): InstFlags = InstFlags(bits | other.bits)

  /** Whether all the flags of `other` are set */
  def contains(other: InstFlags): Boolean = (bits & other.bits) == other.bits
  def isEmpty: Boolean = bits == 0
}
private[scalanative] object InstFlags {
  val None = InstFlags(0)
  // add, sub, mul, shl, trunc
  val NUW = InstFlags(1 << 0)
  val NSW = InstFlags(1 << 1)
  // udiv, sdiv, lshr, ashr
  val Exact = InstFlags(1 << 2)
  // or (LLVM 18)
  val Disjoint = InstFlags(1 << 3)
  // zext, uitofp (LLVM 18)
  val NNeg = InstFlags(1 << 4)
  // icmp (LLVM 20)
  val SameSign = InstFlags(1 << 5)
  // getelementptr; nusw and nuw since LLVM 19
  val Inbounds = InstFlags(1 << 6)
  val GepNUSW = InstFlags(1 << 7)
  val GepNUW = InstFlags(1 << 8)
  // fast-math flags of floating point operations, calls, phi and select
  val Reassoc = InstFlags(1 << 10)
  val NoNaNs = InstFlags(1 << 11)
  val NoInfs = InstFlags(1 << 12)
  val NoSignedZeros = InstFlags(1 << 13)
  val AllowReciprocal = InstFlags(1 << 14)
  val AllowContract = InstFlags(1 << 15)
  val ApproxFunc = InstFlags(1 << 16)
  val Fast = Reassoc | NoNaNs | NoInfs | NoSignedZeros | AllowReciprocal |
    AllowContract | ApproxFunc
}

/** The kinds of metadata attached to instructions, with the fixed ids LLVM gives them. */
private[scalanative] final class MetadataKind private (val name: String, val id: Int) {
  override def toString: String = name
}
private[scalanative] object MetadataKind {
  val Dbg = new MetadataKind("dbg", 0)
  val Tbaa = new MetadataKind("tbaa", 1)
  val Prof = new MetadataKind("prof", 2)
  val Range = new MetadataKind("range", 4)
  val InvariantLoad = new MetadataKind("invariant.load", 6)
  val AliasScope = new MetadataKind("alias.scope", 7)
  val NoAlias = new MetadataKind("noalias", 8)
  val NonNull = new MetadataKind("nonnull", 11)
  val Dereferenceable = new MetadataKind("dereferenceable", 12)
  val DereferenceableOrNull = new MetadataKind("dereferenceable_or_null", 13)
  val Loop = new MetadataKind("llvm.loop", 18)
  val NoUndef = new MetadataKind("noundef", 29)

  val all: Array[MetadataKind] = Array(
    Dbg,
    Tbaa,
    Prof,
    Range,
    InvariantLoad,
    AliasScope,
    NoAlias,
    NonNull,
    Dereferenceable,
    DereferenceableOrNull,
    Loop,
    NoUndef
  )
  private val byIds: Array[MetadataKind] = {
    val a = new Array[MetadataKind](all.map(_.id).max + 1)
    var i = 0
    while (i < all.length) { a(all(i).id) = all(i); i += 1 }
    a
  }
  def byId(id: Int): MetadataKind = {
    val k = if (id >= 0 && id < byIds.length) byIds(id) else null
    if (k == null) throw new NoSuchElementException(s"metadata kind $id")
    k
  }
}

/** An instruction. Operands are [[Value]]s; results, debug locations and metadata attachments are kept by the
 *  [[Block]].
 */
private[scalanative] sealed trait Inst
private[scalanative] object Inst {
  final case class Binary(op: BinaryOp, lhs: Value, rhs: Value, flags: InstFlags) extends Inst
  final case class FNeg(v: Value, flags: InstFlags) extends Inst
  final case class Cast(op: CastOp, v: Value, to: TypeId, flags: InstFlags) extends Inst
  final case class ICmp(pred: IntPredicate, lhs: Value, rhs: Value, flags: InstFlags) extends Inst
  final case class FCmp(pred: FloatPredicate, lhs: Value, rhs: Value, flags: InstFlags) extends Inst
  final case class Select(cond: Value, ifTrue: Value, ifFalse: Value, flags: InstFlags) extends Inst
  final case class ExtractValue(agg: Value, indices: Array[Int]) extends Inst
  final case class InsertValue(agg: Value, v: Value, indices: Array[Int]) extends Inst
  final case class ExtractElement(vec: Value, idx: Value) extends Inst
  final case class InsertElement(vec: Value, v: Value, idx: Value) extends Inst

  /** An element of `mask` is [[ShuffleVector.PoisonElement]] for `poison`. */
  final case class ShuffleVector(a: Value, b: Value, mask: Array[Int]) extends Inst
  object ShuffleVector {
    final val PoisonElement = -1
  }

  /** `count` is [[Value.None]] for one element. */
  final case class Alloca(ty: TypeId, count: Value, align: Alignment, addrSpace: AddressSpace) extends Inst
  final case class Load(
      ty: TypeId,
      ptr: Value,
      align: Alignment,
      volatile: Boolean,
      ordering: AtomicOrdering,
      scope: SyncScope
  ) extends Inst
  final case class Store(
      v: Value,
      ptr: Value,
      align: Alignment,
      volatile: Boolean,
      ordering: AtomicOrdering,
      scope: SyncScope
  ) extends Inst
  final case class Fence(ordering: AtomicOrdering, scope: SyncScope) extends Inst
  final case class CmpXchg(
      ptr: Value,
      cmp: Value,
      newValue: Value,
      align: Alignment,
      volatile: Boolean,
      weak: Boolean,
      success: AtomicOrdering,
      failure: AtomicOrdering,
      scope: SyncScope
  ) extends Inst
  final case class AtomicRMW(
      op: AtomicRMWOp,
      ptr: Value,
      v: Value,
      align: Alignment,
      volatile: Boolean,
      ordering: AtomicOrdering,
      scope: SyncScope
  ) extends Inst
  final case class GetElementPtr(source: TypeId, base: Value, indices: Values, flags: InstFlags) extends Inst
  final case class Phi(ty: TypeId, values: Values, from: BlockIds, flags: InstFlags) extends Inst
  final case class Call(
      fnTy: TypeId,
      callee: Value,
      args: Values,
      callingConv: CallingConv,
      attrs: AttributeListId,
      tail: TailCallKind,
      flags: InstFlags
  ) extends Inst
  final case class Invoke(
      fnTy: TypeId,
      callee: Value,
      args: Values,
      callingConv: CallingConv,
      attrs: AttributeListId,
      normal: BlockId,
      unwind: BlockId
  ) extends Inst

  /** Each clause is a `catch`, or a `filter` where `filters` says so. */
  final case class LandingPad(ty: TypeId, cleanup: Boolean, clauses: Values, filters: Array[Boolean]) extends Inst

  /** `parent` is [[Value.None]] for `none`, `unwind` [[BlockId.None]] to unwind to the caller. */
  final case class CatchSwitch(parent: Value, handlers: BlockIds, unwind: BlockId) extends Inst
  final case class CatchPad(catchSwitch: Value, args: Values) extends Inst
  final case class CleanupPad(parent: Value, args: Values) extends Inst
  final case class CatchRet(pad: Value, to: BlockId) extends Inst
  final case class CleanupRet(pad: Value, unwind: BlockId) extends Inst
  final case class Resume(v: Value) extends Inst
  final case class VAArg(list: Value, ty: TypeId) extends Inst
  final case class Freeze(v: Value) extends Inst

  /** `v` is [[Value.None]] for `ret void`. */
  final case class Ret(v: Value) extends Inst
  final case class Branch(to: BlockId) extends Inst
  final case class CondBranch(cond: Value, ifTrue: BlockId, ifFalse: BlockId) extends Inst
  final case class Switch(cond: Value, default: BlockId, cases: Values, targets: BlockIds) extends Inst
  case object Unreachable extends Inst

  /** Whether the instruction produces a value, which text numbers even if unused. */
  def producesValue(inst: Inst, types: TypeTable): Boolean = inst match {
    case c: Call   => types.functionType(c.fnTy).ret != types.void
    case i: Invoke => types.functionType(i.fnTy).ret != types.void
    case _: Store | _: Fence | _: Ret | _: Branch | _: CondBranch | _: Switch | Unreachable | _: Resume | _: CatchRet |
        _: CleanupRet =>
      false
    case _ => true
  }

  def isTerminator(inst: Inst): Boolean = inst match {
    case _: Ret | _: Branch | _: CondBranch | _: Switch | Unreachable | _: Invoke | _: Resume | _: CatchSwitch |
        _: CatchRet | _: CleanupRet =>
      true
    case _ => false
  }
}

/** A basic block: the instructions of its function from `start` until `end`, see [[FunctionBody]]. */
private[scalanative] final class Block(val name: Name, val start: Int, val end: Int)
