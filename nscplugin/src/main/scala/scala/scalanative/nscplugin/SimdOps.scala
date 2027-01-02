package scala.scalanative
package nscplugin

/** Translates `scala.scalanative.runtime.SimdIntrinsics` to NIR, for both Scala
 *  2 and Scala 3.
 */
private[nscplugin] object SimdOps {
  import nir.Type.{bitWidth, bitsType}
  import nir.{Bin, Comp, Conv, Type, Val}

  /** Names of the types in `scala.scalanative.simd`, their underlying types in
   *  `scala.scalanative.runtime` are prefixed with `Raw`. Lanes of masks have
   *  either all bits set or none.
   */
  val Types: Seq[(String, Type.Vector)] = for {
    (bits, lane) <- Seq(
      8 -> Type.Byte,
      16 -> Type.Short,
      32 -> Type.Int,
      64 -> Type.Long,
      32 -> Type.Float,
      64 -> Type.Double
    )
    width <- Seq(64, 128, 256, 512)
    lanes = width / bits
    if lanes > 1
    kind <-
      if (lane.isInstanceOf[Type.F]) Seq("Float")
      else Seq("Int", "UInt", "Mask")
  } yield s"$kind${bits}x$lanes" -> Type.Vector(lane, lanes)

  final val RawPrefix = "Raw"

  /** Prefix of value classes that stand for vectors in Scala 3. */
  final val BoxedPrefix = "Boxed"

  /** Whether vectors of the given name have a type in NIR that belongs first of
   *  all to another one, with signed lanes.
   */
  private def sharesType(name: String): Boolean =
    name.startsWith("UInt") || name.startsWith("Mask")

  /** Suffix for the name of a method with parameters of the given underlying
   *  types of vectors, needed only when their types in NIR are not enough to
   *  tell it from other methods.
   */
  def nameSuffix(rawVectors: Seq[String]): String = {
    val names = rawVectors.map(_.stripPrefix(RawPrefix))
    if (names.exists(sharesType)) names.mkString("$", "_", "")
    else ""
  }

  /** Whether an operation with the given underlying types of parameters and of
   *  the result is on unsigned lanes.
   */
  def isUnsigned(rawVectors: Seq[String]): Boolean =
    rawVectors.exists(_.startsWith(RawPrefix + "UInt"))

  final val ShuffleName = "shuffle"

  object Messages {
    final val AmbiguousConstructor =
      "Constructors cannot differ only by signedness of lanes of vectors, or by masks"
    final val VolatileField =
      "Vectors cannot be volatile, the CPU does not access them atomically"
    final val UnknownClass = "Cannot find the class of a vector to box"

    // Usages reported by `unsupportedUsage`
    final val UsedInCFuncPtr = "used in a signature of CFuncPtr"
    final val UsedAsVararg = "a variadic argument"

    def unsupportedUsage(tpe: String, usage: String): String =
      s"$tpe cannot be $usage"

    // Used only in Scala 3, where one type describes vectors of any shape
    def unknownShape(tpe: String): String =
      s"$tpe is not a supported vector. Its type and number of lanes have to be known when compiling, methods generic in any of them have to be inline"
    def wrongNumberOfLanes(vector: String, lanes: Int): String =
      s"Shuffle of $vector has to select $lanes lanes"
    def unsupportedOperation(operation: String, vectors: Seq[String]): String =
      s"There is no operation `$operation` on ${vectors.mkString(" and ")}"
  }

  def isVector(value: Val): Boolean = value.ty.isInstanceOf[Type.Vector]

  /** Fits a vector to the type of its destination, using `box` if it has to be
   *  an object.
   */
  def adapt(value: Val, expected: => Type)(box: => Val): Val =
    value.ty match {
      case _: Type.Vector if expected.isInstanceOf[Type.RefKind] => box
      case Type.Null                                             =>
        expected match {
          case ty: Type.Vector => Val.Zero(ty)
          case _               => value
        }
      case _ => value
    }

  /** Generates the intrinsic of the given name.
   *
   *  @param retty
   *    result type of the intrinsic
   *  @param isUnsigned
   *    whether lanes are unsigned, which their types do not tell
   *  @param onError
   *    reports the reason why the arguments are invalid
   */
  def gen(
      buf: nir.InstructionBuilder,
      name: String,
      args: Seq[Val],
      retty: Type,
      isUnsigned: => Boolean,
      unwind: nir.Next
  )(onError: String => Unit)(implicit
      pos: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): Val = {
    def isFloat(ty: Type) = Type.laneType(ty).isInstanceOf[Type.F]
    def bin(op: Bin): Val =
      buf.bin(op, args.head.ty, args(0), args(1), unwind)
    def binOf(onInt: Bin, onFloat: Bin): Val =
      if (isFloat(args.head.ty)) bin(onFloat)
      else bin(onInt)
    def comp(op: Comp): Val = {
      val lanes = buf.comp(op, args.head.ty, args(0), args(1), unwind)
      buf.conv(Conv.Sext, retty, lanes, unwind)
    }
    def compOf(onInt: Comp, onFloat: Comp): Val =
      if (isFloat(args.head.ty)) comp(onFloat)
      else comp(onInt)
    def invalid(reason: String): Val = {
      onError(reason)
      Val.Zero(retty)
    }
    // Only the lanes that are not constants need instructions
    def make(values: Seq[Val]): Val = {
      val laneType = Type.laneType(retty)
      val zero = Val.Zero(laneType).canonicalize
      val lanes = values.map {
        case Val.True                       => allSet(laneType)
        case Val.False                      => zero
        case value if value.ty == Type.Bool =>
          buf.conv(Conv.Sext, laneType, value, unwind)
        case value => value
      }
      val constants = lanes.map { lane =>
        if (lane.isLiteral) lane
        else zero
      }
      lanes.zipWithIndex
        .filterNot { case (lane, _) => lane.isLiteral }
        .foldLeft[Val](Val.VectorValue(laneType, constants)) {
          case (vec, (lane, idx)) =>
            buf.vectorInsert(vec, lane, Val.Int(idx), unwind)
        }
    }
    def compOrdered(signed: Comp, unsigned: Comp, onFloat: Comp): Val =
      compOf(if (isUnsigned) unsigned else signed, onFloat)
    def bitcast(value: Val, ty: Type): Val =
      SimdOps.bitcast(buf, value, ty, unwind)

    /** Compares bits of a vector joined to a single value. */
    def compBits(join: Bin, op: Comp, value: Long): Val = {
      val bits = joinBits(buf, args(0), join, unwind)
      buf.comp(op, Type.Long, bits, Val.Long(value), unwind)
    }
    def select(mask: Val, ifSet: Val, ifUnset: Val): Val = {
      val ty = mask.ty
      val inverted = buf.bin(Bin.Xor, ty, mask, allSet(ty), unwind)
      val l = buf.bin(Bin.And, ty, mask, bitcast(ifSet, ty), unwind)
      val r = buf.bin(Bin.And, ty, inverted, bitcast(ifUnset, ty), unwind)
      bitcast(buf.bin(Bin.Or, ty, l, r, unwind), ifSet.ty)
    }

    /** Lesser or greater of values of lanes. */
    def extreme(l: Val, r: Val, isMin: Boolean): Val = {
      val ty = l.ty
      val bits = bitsType(ty)
      def test(op: Comp, l: Val, r: Val): Val =
        buf.conv(Conv.Sext, bits, buf.comp(op, ty, l, r, unwind), unwind)
      if (isFloat(ty)) {
        val (precedes, join) =
          if (isMin) (Comp.Flt, Bin.Or)
          else (Comp.Fgt, Bin.And)
        // Equal values have the same bits, except for zeros of different signs
        val same =
          buf.bin(join, bits, bitcast(l, bits), bitcast(r, bits), unwind)
        val orSame = select(test(Comp.Feq, l, r), bitcast(same, ty), r)
        val isLeft = buf.bin(
          Bin.Or,
          bits,
          test(precedes, l, r),
          test(Comp.Fne, l, l), // is NaN
          unwind
        )
        select(isLeft, l, orSame)
      } else {
        val precedes =
          if (isMin) if (isUnsigned) Comp.Ult else Comp.Slt
          else if (isUnsigned) Comp.Ugt
          else Comp.Sgt
        select(test(precedes, l, r), l, r)
      }
    }

    /** Joins the first half of lanes with the second one until one is left. */
    def reduce(wide: Val)(join: (Val, Val) => Val): Val = {
      val vec = joinHalves(buf, wide, unwind)(join)
      val lanes = lanesOf(vec)
      val result = Iterator
        .iterate(lanes / 2)(_ / 2)
        .takeWhile(_ > 0)
        .foldLeft(vec) { (vec, half) =>
          val second = (0 until lanes).map(i => (i + half) % lanes)
          join(vec, buf.vectorShuffle(vec, vec, second, unwind))
        }
      buf.vectorExtract(result, Val.Int(0), unwind)
    }

    // Memory of elements has the alignment that every 32-bit target gives them
    def alignment(ty: Type) =
      if (name.contains("Aligned")) bitWidth(ty) / 8
      else bitWidth(Type.laneType(ty)) / 8 min 4

    name match {
      case "add"     => binOf(Bin.Iadd, Bin.Fadd)
      case "sub"     => binOf(Bin.Isub, Bin.Fsub)
      case "mul"     => binOf(Bin.Imul, Bin.Fmul)
      case "div"     => bin(Bin.Fdiv)
      case "and"     => bin(Bin.And)
      case "or"      => bin(Bin.Or)
      case "xor"     => bin(Bin.Xor)
      case "shl"     => bin(Bin.Shl)
      case "shr"     => bin(if (isUnsigned) Bin.Lshr else Bin.Ashr)
      case "ushr"    => bin(Bin.Lshr)
      case "cmpEq"   => compOf(Comp.Ieq, Comp.Feq)
      case "cmpNe"   => compOf(Comp.Ine, Comp.Fne)
      case "cmpLt"   => compOrdered(Comp.Slt, Comp.Ult, Comp.Flt)
      case "cmpLe"   => compOrdered(Comp.Sle, Comp.Ule, Comp.Fle)
      case "cmpGt"   => compOrdered(Comp.Sgt, Comp.Ugt, Comp.Fgt)
      case "cmpGe"   => compOrdered(Comp.Sge, Comp.Uge, Comp.Fge)
      case "extract" =>
        val lane = buf.vectorExtract(args(0), args(1), unwind)
        if (retty != Type.Bool) lane
        else
          buf.comp(
            Comp.Ine,
            lane.ty,
            lane,
            Val.Zero(lane.ty).canonicalize,
            unwind
          )
      case "insert" => buf.vectorInsert(args(0), args(1), args(2), unwind)
      case "not"    => buf.bin(Bin.Xor, retty, args(0), allSet(retty), unwind)
      case "any"    => compBits(Bin.Or, Comp.Ine, 0L)
      case "all"    => compBits(Bin.And, Comp.Ieq, -1L)
      case "toBitMask" =>
        val Seq(mask) = args: @unchecked
        val lanes = lanesOf(mask)
        val isSet = buf.comp(Comp.Ine, mask.ty, mask, Val.Zero(mask.ty), unwind)
        // There are no integers of less than 8 bits
        val padded =
          if (lanes >= 8) isSet
          else {
            val indices = (0 until 8).map(_ min lanes)
            buf.vectorShuffle(isSet, Val.Zero(isSet.ty), indices, unwind)
          }
        val bitsTy = lanes match {
          case 64 => Type.Long
          case 32 => Type.Int
          case 16 => Type.Short
          case _  => Type.Byte
        }
        val bits = bitcast(padded, bitsTy)
        if (bitsTy == retty) bits
        else buf.conv(Conv.Zext, retty, bits, unwind)
      case "select" =>
        val Seq(mask, ifSet, ifUnset) = args: @unchecked
        select(mask, ifSet, ifUnset)
      case "min" => extreme(args(0), args(1), isMin = true)
      case "max" => extreme(args(0), args(1), isMin = false)
      case "abs" =>
        val Seq(vec) = args: @unchecked
        if (isFloat(vec.ty)) {
          val bits = bitsType(vec.ty)
          val lane = Type.laneType(bits)
          val withoutSign =
            Val.integer(lane, Long.MaxValue >>> (64 - bitWidth(lane)))
          val mask = Val.splat(withoutSign, lanesOf(vec))
          bitcast(
            buf.bin(Bin.And, bits, bitcast(vec, bits), mask, unwind),
            retty
          )
        } else {
          val negated =
            buf.bin(Bin.Isub, retty, Val.Zero(retty), vec, unwind)
          extreme(vec, negated, isMin = false)
        }
      // Integers are joined by `runtime.SimdFunctions`
      case "sum" =>
        reduce(args(0))((l, r) => buf.bin(Bin.Fadd, l.ty, l, r, unwind))
      case "reduceMin" => reduce(args(0))(extreme(_, _, isMin = true))
      case "reduceMax" => reduce(args(0))(extreme(_, _, isMin = false))
      case _ if name.startsWith("splat") =>
        val zero = Val.Zero(retty)
        val lanes = lanesOf(zero)
        if (args(0).isLiteral) make(Seq.fill(lanes)(args(0)))
        else {
          val first = buf.vectorInsert(zero, args(0), Val.Int(0), unwind)
          buf.vectorShuffle(first, first, Seq.fill(lanes)(0), unwind)
        }
      case _ if name.startsWith("make") => make(args)
      case ShuffleName                  =>
        val l +: r +: indices = args: @unchecked
        val lanes = lanesOf(l)
        val mask = indices.collect { case Val.Int(idx) => idx }
        if (mask.size != indices.size)
          invalid("Lanes selected by a shuffle have to be constants")
        else
          mask.find(idx => idx < 0 || idx >= 2 * lanes) match {
            case Some(idx) =>
              invalid(
                s"Shuffle selects lane $idx, but there are ${2 * lanes} lanes in both vectors"
              )
            case None => buf.vectorShuffle(l, r, mask, unwind)
          }
      case "low" =>
        val Seq(vec) = args: @unchecked
        lowHalf(buf, vec, unwind)
      case "high" =>
        val Seq(vec) = args: @unchecked
        highHalf(buf, vec, unwind)
      case "concat" =>
        val Seq(low, high) = args: @unchecked
        val all = 0 until 2 * lanesOf(low)
        buf.vectorShuffle(low, high, all, unwind)
      case "store" | "storeAligned" =>
        val Seq(ptr, value) = args: @unchecked
        val align = Some(alignment(value.ty))
        buf.store(value.ty, ptr, value, unwind, alignment = align)
        Val.Unit
      case _ if name.startsWith("load") =>
        buf.load(retty, args(0), unwind, alignment = Some(alignment(retty)))
      case _ if name.startsWith("zero") => Val.Zero(retty)
      // Signed and unsigned lanes are the same in NIR
      case _ if name.startsWith("reinterpret") => bitcast(args(0), retty)
      case _ if name.startsWith("convert")     =>
        val conv = conversion(args(0).ty, retty, isUnsigned)
        buf.conv(conv, retty, args(0), unwind)
      case _ => invalid(s"Unknown operation on vectors: $name")
    }
  }

  /** An integer, or a vector of integers, with all bits set. */
  private def allSet(ty: Type): Val = ty match {
    case Type.Vector(lane, n) => Val.splat(Val.integer(lane, -1), n)
    case _                    => Val.integer(ty, -1)
  }

  private def lanesOf(vec: Val): Int = vec.ty match {
    case Type.Vector(_, n) => n
    case _                 => 0
  }

  private def conversion(from: Type, to: Type, isUnsigned: Boolean): Conv =
    (Type.laneType(from), Type.laneType(to)) match {
      case (_: Type.F, _: Type.F) =>
        if (bitWidth(from) < bitWidth(to)) Conv.Fpext
        else Conv.Fptrunc
      case (_: Type.F, _) =>
        if (isUnsigned) Conv.Fptoui
        else Conv.Fptosi
      case (_, _: Type.F) =>
        if (isUnsigned) Conv.Uitofp
        else Conv.Sitofp
      case _ =>
        if (bitWidth(from) > bitWidth(to)) Conv.Trunc
        else if (isUnsigned) Conv.Zext
        else Conv.Sext
    }

  private def bitcast(
      buf: nir.InstructionBuilder,
      value: Val,
      ty: Type,
      unwind: nir.Next
  )(implicit pos: nir.SourcePosition, scopeId: nir.ScopeId): Val =
    if (value.ty == ty) value
    else buf.conv(Conv.Bitcast, ty, value, unwind)

  /** Bits of a vector as values of type Long. */
  private def longs(buf: nir.InstructionBuilder, vec: Val, unwind: nir.Next)(
      implicit
      pos: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): Seq[Val] = bitWidth(vec.ty) / 64 match {
    case 1 => Seq(bitcast(buf, vec, Type.Long, unwind))
    case n =>
      val bits = bitcast(buf, vec, Type.Vector(Type.Long, n), unwind)
      (0 until n).map(i => buf.vectorExtract(bits, Val.Int(i), unwind))
  }

  private def lowHalf(buf: nir.InstructionBuilder, vec: Val, unwind: nir.Next)(
      implicit
      pos: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): Val =
    buf.vectorShuffle(vec, vec, 0 until lanesOf(vec) / 2, unwind)

  private def highHalf(buf: nir.InstructionBuilder, vec: Val, unwind: nir.Next)(
      implicit
      pos: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): Val =
    buf.vectorShuffle(vec, vec, lanesOf(vec) / 2 until lanesOf(vec), unwind)

  /** Joins halves of a wide vector until 128 bits are left, a size for which
   *  all CPUs with vector registers have instructions.
   */
  private def joinHalves(
      buf: nir.InstructionBuilder,
      vec: Val,
      unwind: nir.Next
  )(
      join: (Val, Val) => Val
  )(implicit pos: nir.SourcePosition, scopeId: nir.ScopeId): Val =
    if (bitWidth(vec.ty) <= 128) vec
    else {
      val joined = join(lowHalf(buf, vec, unwind), highHalf(buf, vec, unwind))
      joinHalves(buf, joined, unwind)(join)
    }

  /** Bits of a vector joined to a single value of type Long. */
  private def joinBits(
      buf: nir.InstructionBuilder,
      vec: Val,
      op: Bin,
      unwind: nir.Next
  )(implicit pos: nir.SourcePosition, scopeId: nir.ScopeId): Val = {
    val joined = joinHalves(buf, vec, unwind) { (low, high) =>
      buf.bin(op, low.ty, low, high, unwind)
    }
    longs(buf, joined, unwind)
      .reduce[Val](buf.bin(op, Type.Long, _, _, unwind))
  }

  /** Whether all bits of vectors are the same. */
  def genEquals(
      buf: nir.InstructionBuilder,
      l: Val,
      r: Val,
      negated: Boolean,
      unwind: nir.Next
  )(implicit pos: nir.SourcePosition, scopeId: nir.ScopeId): Val = {
    val bits = bitsType(l.ty)
    def bitsOf(vec: Val) = bitcast(buf, vec, bits, unwind)
    val different = buf.bin(Bin.Xor, bits, bitsOf(l), bitsOf(r), unwind)
    val diff = joinBits(buf, different, Bin.Or, unwind)
    val op =
      if (negated) Comp.Ine
      else Comp.Ieq
    buf.comp(op, Type.Long, diff, Val.Long(0), unwind)
  }

  /** Hash code of the bits, consistent with `genEquals`. */
  def genHashCode(buf: nir.InstructionBuilder, vec: Val, unwind: nir.Next)(
      implicit
      pos: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): Val = {
    val sum = longs(buf, vec, unwind).reduce[Val] { (low, high) =>
      val scaled = buf.bin(Bin.Imul, Type.Long, low, Val.Long(31), unwind)
      buf.bin(Bin.Iadd, Type.Long, scaled, high, unwind)
    }
    val upper = buf.bin(Bin.Lshr, Type.Long, sum, Val.Long(32), unwind)
    val folded = buf.bin(Bin.Xor, Type.Long, sum, upper, unwind)
    buf.conv(Conv.Trunc, Type.Int, folded, unwind)
  }
}
