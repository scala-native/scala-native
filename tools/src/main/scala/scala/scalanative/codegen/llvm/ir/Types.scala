// scalafmt: { maxColumn = 120 }
package scala.scalanative.codegen.llvm.ir

import scala.collection.mutable

import Checks.fail

/** An LLVM type, interned in the [[TypeTable]] of a module. */
private[scalanative] sealed trait Type
private[scalanative] object Type {
  final case class Integer(bits: Int) extends Type {
    if (bits <= 0 || bits > Integer.MaxBits)
      fail(s"invalid integer width $bits")
  }
  object Integer {

    /** `IntegerType::MAX_INT_BITS` */
    final val MaxBits = 1 << 23
  }
  case object Half extends Type
  case object BFloat extends Type
  case object Float extends Type
  case object Double extends Type
  final case class Ptr(addrSpace: AddressSpace) extends Type
  final case class ArrayOf(n: Long, elem: TypeId) extends Type
  final case class VectorOf(n: Int, elem: TypeId, scalable: Boolean) extends Type

  /** A literal struct, interned by its fields. */
  final case class Struct(fields: TypeIds, packed: Boolean) extends Type

  /** An identified struct: its body is set once, see [[TypeTable.setBody]]. */
  final case class Named(name: String) extends Type
  final case class Function(ret: TypeId, params: TypeIds, varargs: Boolean) extends Type
  case object Void extends Type
  case object Label extends Type
  case object Token extends Type
  case object Metadata extends Type
}

/** The types of a module, each stored once. The common ones are interned up front: getting them allocates nothing. */
private[scalanative] final class TypeTable {
  import TypeTable._

  private val types = mutable.ArrayBuffer.empty[Type]
  // Bodies of named structs, by type id
  private val bodies = new java.util.HashMap[Integer, Type.Struct]()
  private val named = new java.util.HashMap[String, Integer]()

  // The probe of a lookup
  private var probeKind: Kind = 0
  private var probeA = 0L
  private var probeB = 0
  private var probeFlag = false
  private var probeInts: Array[Int] = null

  private val set = new IdHashSet(256) {
    protected def hashOf(id: Int): Int = hashOfType(types(id))
    protected def matchesProbe(id: Int): Boolean = matches(types(id))
  }

  private def kindOf(t: Type): Kind = t match {
    case _: Type.Integer  => Kind.Int
    case Type.Half        => Kind.Half
    case Type.BFloat      => Kind.BFloat
    case Type.Float       => Kind.Float
    case Type.Double      => Kind.Double
    case _: Type.Ptr      => Kind.Ptr
    case _: Type.ArrayOf  => Kind.Array
    case _: Type.VectorOf => Kind.Vector
    case _: Type.Struct   => Kind.Struct
    case _: Type.Named    => Kind.Named
    case _: Type.Function => Kind.Function
    case Type.Void        => Kind.Void
    case Type.Label       => Kind.Label
    case Type.Token       => Kind.Token
    case Type.Metadata    => Kind.Metadata
  }

  private def hash(kind: Kind, a: Long, b: Int, flag: Boolean, ints: Array[Int]): Int = {
    var h = Hash.mix(Hash.mix(Hash.mix(Hash.Seed, kind), a), b)
    if (flag) h = Hash.mix(h, 1)
    if (ints != null) h = Hash.ints(h, ints)
    h
  }

  private def hashOfType(t: Type): Int = t match {
    case Type.Integer(bits)         => hash(Kind.Int, bits, 0, false, null)
    case Type.Ptr(as)               => hash(Kind.Ptr, as.number, 0, false, null)
    case Type.ArrayOf(n, elem)      => hash(Kind.Array, n, elem.raw, false, null)
    case Type.VectorOf(n, elem, sc) => hash(Kind.Vector, n, elem.raw, sc, null)
    case Type.Struct(fields, p)     => hash(Kind.Struct, 0, 0, p, fields.raw)
    case Type.Function(r, ps, va)   => hash(Kind.Function, 0, r.raw, va, ps.raw)
    case Type.Named(name)           => name.hashCode
    case other                      => hash(kindOf(other), 0, 0, false, null)
  }

  private def matches(t: Type): Boolean = t match {
    case Type.Integer(bits)    => probeKind == Kind.Int && probeA == bits
    case Type.Ptr(as)          => probeKind == Kind.Ptr && probeA == as.number
    case Type.ArrayOf(n, elem) =>
      probeKind == Kind.Array && probeA == n && probeB == elem.raw
    case Type.VectorOf(n, elem, sc) =>
      probeKind == Kind.Vector && probeA == n && probeB == elem.raw &&
        probeFlag == sc
    case Type.Struct(fields, p) =>
      probeKind == Kind.Struct && probeFlag == p &&
        java.util.Arrays.equals(probeInts, fields.raw)
    case Type.Function(r, ps, va) =>
      probeKind == Kind.Function && probeB == r.raw && probeFlag == va &&
        java.util.Arrays.equals(probeInts, ps.raw)
    case _: Type.Named => false
    case other         => probeKind == kindOf(other)
  }

  /** The id of the probe, created by `make` if new. */
  private def intern(kind: Kind, a: Long, b: Int, flag: Boolean, ints: Array[Int])(make: => Type): TypeId = {
    probeKind = kind
    probeA = a
    probeB = b
    probeFlag = flag
    probeInts = ints
    val h = hash(kind, a, b, flag, ints)
    val found = set.find(h)
    probeInts = null
    if (found >= 0) TypeId(found)
    else {
      val id = types.size
      types += make
      set.add(h, id)
      TypeId(id)
    }
  }

  private def simple(kind: Kind, t: Type): TypeId =
    intern(kind, 0, 0, false, null)(t)

  final val void: TypeId = simple(Kind.Void, Type.Void)
  final val label: TypeId = simple(Kind.Label, Type.Label)
  final val token: TypeId = simple(Kind.Token, Type.Token)
  final val metadata: TypeId = simple(Kind.Metadata, Type.Metadata)
  final val half: TypeId = simple(Kind.Half, Type.Half)
  final val bfloat: TypeId = simple(Kind.BFloat, Type.BFloat)
  final val float: TypeId = simple(Kind.Float, Type.Float)
  final val double: TypeId = simple(Kind.Double, Type.Double)
  final val ptr: TypeId =
    intern(Kind.Ptr, AddressSpace.Default.number, 0, false, null)(Type.Ptr(AddressSpace.Default))

  // The integer types up to i128, by width, -1 until interned
  private val ints = new Array[Int](129)
  java.util.Arrays.fill(ints, -1)

  final val i1: TypeId = int(1)
  final val i8: TypeId = int(8)
  final val i16: TypeId = int(16)
  final val i32: TypeId = int(32)
  final val i64: TypeId = int(64)
  final val i128: TypeId = int(128)

  def int(bits: Int): TypeId =
    if (bits < ints.length && ints(bits) >= 0) TypeId(ints(bits))
    else {
      val id = intern(Kind.Int, bits, 0, false, null)(Type.Integer(bits))
      if (bits < ints.length) ints(bits) = id.raw
      id
    }

  def ptr(addrSpace: AddressSpace): TypeId =
    if (addrSpace.isDefault) ptr
    else intern(Kind.Ptr, addrSpace.number, 0, false, null)(Type.Ptr(addrSpace))

  def array(n: Long, elem: TypeId): TypeId = {
    checkElement(elem)
    intern(Kind.Array, n, elem.raw, false, null)(Type.ArrayOf(n, elem))
  }

  def vector(n: Int, elem: TypeId, scalable: Boolean = false): TypeId = {
    require(isInteger(elem) || isFloatingPoint(elem) || isPointer(elem))
    intern(Kind.Vector, n, elem.raw, scalable, null)(Type.VectorOf(n, elem, scalable))
  }

  /** A literal struct. The array is not copied: it must not be changed. */
  def struct(fields: TypeIds, packed: Boolean): TypeId = {
    var i = 0
    while (i < fields.length) { checkElement(fields(i)); i += 1 }
    intern(Kind.Struct, 0, 0, packed, fields.raw)(Type.Struct(fields, packed))
  }
  def struct(fields: TypeId*): TypeId =
    struct(new TypeIds(fields.map(_.raw).toArray), packed = false)

  /** A function type. The array is not copied: it must not be changed. */
  def function(ret: TypeId, params: TypeIds, varargs: Boolean): TypeId = {
    if (!(ret == void || isFirstClass(ret)))
      fail(s"invalid return type ${show(ret)}")
    var i = 0
    while (i < params.length) {
      if (!isFirstClass(params(i)))
        fail(s"invalid parameter type ${show(params(i))}")
      i += 1
    }
    intern(Kind.Function, 0, ret.raw, varargs, params.raw)(Type.Function(ret, params, varargs))
  }

  /** The identified struct `name`, without a body until [[setBody]]. */
  def named(name: String): TypeId = {
    val known = named.get(name)
    if (known != null) TypeId(known.intValue())
    else {
      val id = types.size
      types += Type.Named(name)
      named.put(name, id)
      TypeId(id)
    }
  }

  def setBody(id: TypeId, fields: TypeIds, packed: Boolean): Unit = {
    apply(id) match {
      case _: Type.Named =>
        if (bodies.containsKey(id.raw))
          fail(s"body of ${show(id)} already set")
        var i = 0
        while (i < fields.length) { checkElement(fields(i)); i += 1 }
        bodies.put(id.raw, Type.Struct(fields, packed))
      case other =>
        throw new IllegalArgumentException(s"not a named struct: $other")
    }
  }

  /** The body of an identified struct, null if opaque. */
  def bodyOf(id: TypeId): Type.Struct = bodies.get(id.raw)

  def apply(id: TypeId): Type = types(id.raw)
  def size: Int = types.size

  def isInteger(id: TypeId): Boolean = apply(id).isInstanceOf[Type.Integer]
  def isInteger(id: TypeId, bits: Int): Boolean = apply(id) match {
    case Type.Integer(b) => b == bits
    case _               => false
  }
  def integerWidth(id: TypeId): Int = apply(id) match {
    case Type.Integer(b) => b
    case other           => throw new IllegalArgumentException(s"not an integer: $other")
  }
  def isFloatingPoint(id: TypeId): Boolean = apply(id) match {
    case Type.Half | Type.BFloat | Type.Float | Type.Double => true
    case _                                                  => false
  }
  def isPointer(id: TypeId): Boolean = apply(id).isInstanceOf[Type.Ptr]
  def isVector(id: TypeId): Boolean = apply(id).isInstanceOf[Type.VectorOf]
  def isAggregate(id: TypeId): Boolean = apply(id) match {
    case _: Type.ArrayOf | _: Type.Struct | _: Type.Named => true
    case _                                                => false
  }
  def isFunction(id: TypeId): Boolean = apply(id).isInstanceOf[Type.Function]

  /** Whether values of the type can be operands and results. */
  def isFirstClass(id: TypeId): Boolean = apply(id) match {
    case Type.Void | Type.Label | _: Type.Function => false
    case _                                         => true
  }

  /** The type of element `index` of the aggregate or vector `id`. */
  def elementType(id: TypeId, index: Long): TypeId = apply(id) match {
    case Type.ArrayOf(_, elem)     => elem
    case Type.VectorOf(_, elem, _) => elem
    case Type.Struct(fields, _)    =>
      if (!(index >= 0 && index < fields.length))
        fail(s"no field $index in ${show(id)}")
      fields(index.toInt)
    case _: Type.Named =>
      val body = bodyOf(id)
      if (body == null) fail(s"opaque struct ${show(id)}")
      if (!(index >= 0 && index < body.fields.length))
        fail(s"no field $index in ${show(id)}")
      body.fields(index.toInt)
    case other =>
      throw new IllegalArgumentException(s"not an aggregate: ${show(id)}")
  }

  def functionType(id: TypeId): Type.Function = apply(id) match {
    case f: Type.Function => f
    case _                =>
      throw new IllegalArgumentException(s"not a function type: ${show(id)}")
  }

  private def checkElement(id: TypeId): Unit = apply(id) match {
    case Type.Void | Type.Label | Type.Metadata | Type.Token | _: Type.Function =>
      throw new IllegalArgumentException(s"invalid element type ${show(id)}")
    case _ => ()
  }

  /** The type as LLVM writes it, for messages. */
  def show(id: TypeId): String = {
    val sb = new java.lang.StringBuilder
    TextWriter.appendType(this, id, sb)
    sb.toString
  }
}

private object TypeTable {

  /** What a type is, the first key of its hash */
  type Kind = scala.Int
  object Kind {
    final val Int = 1
    final val Half = 2
    final val BFloat = 3
    final val Float = 4
    final val Double = 5
    final val Ptr = 6
    final val Array = 7
    final val Vector = 8
    final val Struct = 9
    final val Named = 10
    final val Function = 11
    final val Void = 12
    final val Label = 13
    final val Token = 14
    final val Metadata = 15
  }
}
