// scalafmt: { maxColumn = 120 }
package scala.scalanative.codegen.llvm.ir

import scala.collection.mutable

import Checks.fail

/** An LLVM constant, interned in the [[ConstTable]] of a module. Elements and operands that are constants or globals
 *  are [[Value]]s.
 */
private[scalanative] sealed trait Constant {
  def ty: TypeId
}
private[scalanative] object Constant {

  /** An integer of up to 64 bits, sign-extended to a Long. */
  final case class Int(ty: TypeId, value: Long) extends Constant

  /** An integer wider than 64 bits: two's complement words, least significant first. */
  final case class WideInt(ty: TypeId, words: Array[Long]) extends Constant

  /** A floating point value, the raw bits in the format of its type. */
  final case class FloatingPoint(ty: TypeId, bits: Long) extends Constant

  final case class Null(ty: TypeId) extends Constant
  final case class Undef(ty: TypeId) extends Constant
  final case class Poison(ty: TypeId) extends Constant

  /** `zeroinitializer`. */
  final case class ZeroInitializer(ty: TypeId) extends Constant

  /** A struct, array or vector of constants and globals. */
  final case class Aggregate(ty: TypeId, elems: Values) extends Constant

  /** An array of bytes, `c"..."` in text. */
  final case class DataArray(ty: TypeId, bytes: Array[Byte]) extends Constant

  /** A constant expression. `srcTy` is the source element type of a `getelementptr`, void otherwise. */
  final case class Expr(op: ExprOp, ty: TypeId, operands: Values, flags: InstFlags, srcTy: TypeId) extends Constant

  /** An inline assembler snippet: the callee of a call, of type `ptr`. */
  final case class InlineAsm(
      ty: TypeId,
      fnTy: TypeId,
      asm: String,
      constraints: String,
      sideEffect: Boolean,
      alignStack: Boolean,
      intelDialect: Boolean,
      canThrow: Boolean
  ) extends Constant
}

/** The operators of constant expressions LLVM 17 and later still accept. */
private[scalanative] sealed abstract class ExprOp(val name: String)
private[scalanative] object ExprOp {
  final case class Cast(op: CastOp) extends ExprOp(op.name)
  final case class Binary(op: BinaryOp) extends ExprOp(op.name)
  case object GetElementPtr extends ExprOp("getelementptr")
}

/** The constants of a module, each stored once. Small integers of the common widths are found without a lookup. */
private[scalanative] final class ConstTable(val types: TypeTable) {
  import ConstTable._

  private val consts = mutable.ArrayBuffer.empty[Constant]

  // The probe of a lookup
  private var probeKind: Kind = 0
  private var probeTy = 0
  private var probeA = 0L
  private var probeB = 0
  private var probeObj: AnyRef = null

  private val set = new IdHashSet(1024) {
    protected def hashOf(id: Int): Int = hashOfConst(consts(id))
    protected def matchesProbe(id: Int): Boolean = matches(consts(id))
  }

  private def hash(kind: Kind, ty: Int, a: Long, b: Int, obj: AnyRef): Int = {
    val h = Hash.mix(Hash.mix(Hash.mix(Hash.mix(Hash.Seed, kind), ty), a), b)
    obj match {
      case null            => h
      case a: Array[Int]   => Hash.ints(h, a)
      case a: Array[Long]  => Hash.mix(h, java.util.Arrays.hashCode(a))
      case a: Array[Byte]  => Hash.mix(h, java.util.Arrays.hashCode(a))
      case s: InlineAsmKey => Hash.mix(h, s.hashCode)
      case other           => Hash.mix(h, other.hashCode)
    }
  }

  private def hashOfConst(c: Constant): Int = c match {
    case Constant.Int(ty, v)              => hash(Kind.Int, ty.raw, v, 0, null)
    case Constant.WideInt(ty, words)      => hash(Kind.Wide, ty.raw, 0, 0, words)
    case Constant.FloatingPoint(ty, bits) =>
      hash(Kind.FloatingPoint, ty.raw, bits, 0, null)
    case Constant.Null(ty)            => hash(Kind.Null, ty.raw, 0, 0, null)
    case Constant.Undef(ty)           => hash(Kind.Undef, ty.raw, 0, 0, null)
    case Constant.Poison(ty)          => hash(Kind.Poison, ty.raw, 0, 0, null)
    case Constant.ZeroInitializer(ty) =>
      hash(Kind.ZeroInitializer, ty.raw, 0, 0, null)
    case Constant.Aggregate(ty, vs) =>
      hash(Kind.Aggregate, ty.raw, 0, 0, vs.raw)
    case Constant.DataArray(ty, bytes) =>
      hash(Kind.DataArray, ty.raw, 0, 0, bytes)
    // Without the operator: `expr` looks up with the same hash, and compares the operators
    case Constant.Expr(_, ty, vs, flags, src) =>
      hash(Kind.Expr, ty.raw, flags.bits, src.raw, vs.raw)
    case c: Constant.InlineAsm =>
      hash(Kind.Asm, c.ty.raw, 0, c.fnTy.raw, InlineAsmKey(c))
  }

  private def matches(c: Constant): Boolean = c match {
    case Constant.Int(ty, v) =>
      probeKind == Kind.Int && probeTy == ty.raw && probeA == v
    case Constant.WideInt(ty, words) =>
      probeKind == Kind.Wide && probeTy == ty.raw &&
        java.util.Arrays.equals(probeObj.asInstanceOf[Array[Long]], words)
    case Constant.FloatingPoint(ty, bits) =>
      probeKind == Kind.FloatingPoint && probeTy == ty.raw && probeA == bits
    case Constant.Null(ty)            => probeKind == Kind.Null && probeTy == ty.raw
    case Constant.Undef(ty)           => probeKind == Kind.Undef && probeTy == ty.raw
    case Constant.Poison(ty)          => probeKind == Kind.Poison && probeTy == ty.raw
    case Constant.ZeroInitializer(ty) =>
      probeKind == Kind.ZeroInitializer && probeTy == ty.raw
    case Constant.Aggregate(ty, vs) =>
      probeKind == Kind.Aggregate && probeTy == ty.raw &&
        java.util.Arrays.equals(probeObj.asInstanceOf[Array[Int]], vs.raw)
    case Constant.DataArray(ty, bytes) =>
      probeKind == Kind.DataArray && probeTy == ty.raw &&
        java.util.Arrays.equals(probeObj.asInstanceOf[Array[Byte]], bytes)
    case Constant.Expr(op, ty, vs, flags, src) =>
      probeKind == Kind.Expr && probeTy == ty.raw && probeA == flags.bits &&
        probeB == src.raw && probeExprOp == op &&
        java.util.Arrays.equals(probeObj.asInstanceOf[Array[Int]], vs.raw)
    case c: Constant.InlineAsm =>
      probeKind == Kind.Asm && probeTy == c.ty.raw && probeB == c.fnTy.raw &&
        probeObj == InlineAsmKey(c)
  }
  private var probeExprOp: ExprOp = null

  /** The id of the probe, created by `make` if new. The frequent constants call [[find]] and [[add]] instead: the
   *  by-name `make` allocates a closure even when the constant is known.
   */
  private def intern(kind: Kind, ty: TypeId, a: Long, b: Int, obj: AnyRef)(make: => Constant): ConstId = {
    val found = find(kind, ty, a, b, obj)
    if (found >= 0) ConstId(found) else add(make)
  }

  // The hash of the last probe, for `add`
  private var probeHash = 0

  /** The constant equal to the probe, -1 if none: then [[add]] it. */
  private def find(kind: Kind, ty: TypeId, a: Long, b: Int, obj: AnyRef): scala.Int = {
    probeKind = kind
    probeTy = ty.raw
    probeA = a
    probeB = b
    probeObj = obj
    probeHash = hash(kind, ty.raw, a, b, obj)
    val found = set.find(probeHash)
    probeObj = null
    found
  }

  /** Adds `c`, the probe [[find]] did not find. */
  private def add(c: Constant): ConstId = {
    val id = consts.size
    consts += c
    set.add(probeHash, id)
    ConstId(id)
  }

  // Small integers of widths 1, 8, 16, 32 and 64, by width and value, -1
  // until interned
  private final val NoSlot = -1
  private val small = Array.fill(5)(Array.fill(SmallMax - SmallMin + 1)(-1))
  private def smallSlot(ty: TypeId): scala.Int = ty match {
    case types.i32 => 3
    case types.i64 => 4
    case types.i8  => 1
    case types.i1  => 0
    case types.i16 => 2
    case _         => NoSlot
  }

  /** The integer `value` of type `ty`, truncated to its width. */
  def int(ty: TypeId, value: Long): ConstId = {
    val bits = types.integerWidth(ty)
    if (bits > 64) fail(s"use wideInt for i$bits")
    val v = signExtend(value, bits)
    val slot = smallSlot(ty)
    if (slot != NoSlot && v >= SmallMin && v <= SmallMax) {
      val cache = small(slot)
      val i = (v - SmallMin).toInt
      if (cache(i) < 0)
        cache(i) = intern(Kind.Int, ty, v, 0, null)(Constant.Int(ty, v)).raw
      ConstId(cache(i))
    } else {
      val found = find(Kind.Int, ty, v, 0, null)
      if (found >= 0) ConstId(found) else add(Constant.Int(ty, v))
    }
  }

  def bool(value: Boolean): ConstId = int(types.i1, if (value) 1 else 0)

  /** An integer of any width from its two's complement words, least significant first. */
  def wideInt(ty: TypeId, words: Array[Long]): ConstId = {
    val bits = types.integerWidth(ty)
    if (bits <= 64) int(ty, words(0))
    else {
      val n = (bits + 63) / 64
      val ws = java.util.Arrays.copyOf(words, n)
      // Sign-extend from the words given, then truncate to the width
      if (words.length < n && words.nonEmpty && words(words.length - 1) < 0)
        java.util.Arrays.fill(ws, words.length, n, -1L)
      val top = bits % 64
      if (top != 0) ws(n - 1) = signExtend(ws(n - 1), top)
      intern(Kind.Wide, ty, 0, 0, ws)(Constant.WideInt(ty, ws))
    }
  }

  def float(value: scala.Float): ConstId =
    fp(types.float, java.lang.Float.floatToRawIntBits(value) & 0xffffffffL)
  def double(value: scala.Double): ConstId =
    fp(types.double, java.lang.Double.doubleToRawLongBits(value))

  /** A floating point value from the raw bits of its format. */
  def fp(ty: TypeId, bits: Long): ConstId = {
    require(types.isFloatingPoint(ty))
    val found = find(Kind.FloatingPoint, ty, bits, 0, null)
    if (found >= 0) ConstId(found) else add(Constant.FloatingPoint(ty, bits))
  }

  def nullOf(ty: TypeId): ConstId = {
    if (!types.isPointer(ty)) fail(s"null of non-pointer ${types.show(ty)}")
    val found = find(Kind.Null, ty, 0, 0, null)
    if (found >= 0) ConstId(found) else add(Constant.Null(ty))
  }
  def undef(ty: TypeId): ConstId =
    intern(Kind.Undef, ty, 0, 0, null)(Constant.Undef(ty))
  def poison(ty: TypeId): ConstId =
    intern(Kind.Poison, ty, 0, 0, null)(Constant.Poison(ty))
  def zero(ty: TypeId): ConstId = {
    val found = find(Kind.ZeroInitializer, ty, 0, 0, null)
    if (found >= 0) ConstId(found) else add(Constant.ZeroInitializer(ty))
  }

  /** A struct, array or vector. The array is not copied: it must not be changed. Elements are constants or globals,
   *  checked by the builder.
   */
  def aggregate(ty: TypeId, elems: Values): ConstId =
    intern(Kind.Aggregate, ty, 0, 0, elems.raw)(Constant.Aggregate(ty, elems))

  /** A byte array. The array is not copied: it must not be changed. */
  def data(ty: TypeId, bytes: Array[Byte]): ConstId = {
    types(ty) match {
      case Type.ArrayOf(n, elem) if n == bytes.length && elem == types.i8 => ()
      case _                                                              =>
        throw new IllegalArgumentException(s"${types.show(ty)} is not an array of ${bytes.length} bytes")
    }
    intern(Kind.DataArray, ty, 0, 0, bytes)(Constant.DataArray(ty, bytes))
  }

  def expr(op: ExprOp, ty: TypeId, operands: Values, flags: InstFlags, srcTy: TypeId): ConstId = {
    probeExprOp = op
    try
      intern(Kind.Expr, ty, flags.bits, srcTy.raw, operands.raw)(Constant.Expr(op, ty, operands, flags, srcTy))
    finally probeExprOp = null
  }

  def inlineAsm(
      fnTy: TypeId,
      asm: String,
      constraints: String,
      sideEffect: Boolean,
      alignStack: Boolean = false,
      intelDialect: Boolean = false,
      canThrow: Boolean = false
  ): ConstId = {
    require(types.isFunction(fnTy))
    val c = Constant.InlineAsm(types.ptr, fnTy, asm, constraints, sideEffect, alignStack, intelDialect, canThrow)
    intern(Kind.Asm, types.ptr, 0, fnTy.raw, InlineAsmKey(c))(c)
  }

  def apply(id: ConstId): Constant = consts(id.raw)
  def typeOf(id: ConstId): TypeId = consts(id.raw).ty
  def size: scala.Int = consts.size
}

private object ConstTable {

  /** What a constant is, the first key of its hash */
  type Kind = scala.Int
  object Kind {
    final val Int = 1
    final val Wide = 2
    final val FloatingPoint = 3
    final val Null = 4
    final val Undef = 5
    final val Poison = 6
    final val ZeroInitializer = 7
    final val Aggregate = 8
    final val DataArray = 9
    final val Expr = 10
    final val Asm = 11
  }

  final val SmallMin = -128
  final val SmallMax = 1023

  def signExtend(v: Long, bits: Int): Long =
    if (bits >= 64) v else (v << (64 - bits)) >> (64 - bits)

  final case class InlineAsmKey(
      asm: String,
      constraints: String,
      sideEffect: Boolean,
      alignStack: Boolean,
      intelDialect: Boolean,
      canThrow: Boolean
  )
  object InlineAsmKey {
    def apply(c: Constant.InlineAsm): InlineAsmKey =
      InlineAsmKey(c.asm, c.constraints, c.sideEffect, c.alignStack, c.intelDialect, c.canThrow)
  }
}
