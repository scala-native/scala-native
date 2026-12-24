// scalafmt: { maxColumn = 120 }
package scala.scalanative.codegen.llvm.ir

/* Identifiers of the entries of the module's tables. Each one is a value class
 * over an Int: a field of one of these types is stored as a plain Int.
 */

/** A type in the module's type table. */
private[scalanative] final case class TypeId(raw: Int) extends AnyVal

/** A constant in the module's constant table. */
private[scalanative] final case class ConstId(raw: Int) extends AnyVal

/** A global variable, function or alias of the module. */
private[scalanative] final case class GlobalId(raw: Int) extends AnyVal {
  def isNone: Boolean = raw < 0
}
private[scalanative] object GlobalId {
  final val None = GlobalId(-1)
}

/** A comdat of the module. */
private[scalanative] final case class ComdatId(raw: Int) extends AnyVal {
  def isNone: Boolean = raw < 0
}
private[scalanative] object ComdatId {
  final val None = ComdatId(-1)
}

/** A debug location of a function. */
private[scalanative] final case class DebugLocId(raw: Int) extends AnyVal {
  def isNone: Boolean = raw < 0
}
private[scalanative] object DebugLocId {
  final val None = DebugLocId(-1)
}

/** A set of attributes, of a function, its result or a parameter. */
private[scalanative] final case class AttributeSetId(raw: Int) extends AnyVal {
  def isEmpty: Boolean = raw == 0
}
private[scalanative] object AttributeSetId {
  final val Empty = AttributeSetId(0)
}

/** An argument or an instruction result of a function. */
private[scalanative] final case class LocalId(raw: Int) extends AnyVal {
  def isNone: Boolean = raw < 0
}
private[scalanative] object LocalId {
  final val None = LocalId(-1)
}

/** The alignment of a global or a memory access, in bytes. */
private[scalanative] final case class Alignment(bytes: Int) extends AnyVal {
  def isSpecified: Boolean = bytes > 0
}
private[scalanative] object Alignment {

  /** The ABI alignment of the type */
  val Unspecified = Alignment(0)
}

/** The address space of a pointer. */
private[scalanative] final case class AddressSpace(number: Int) extends AnyVal {
  def isDefault: Boolean = number == 0
}
private[scalanative] object AddressSpace {
  val Default = AddressSpace(0)
}

/** A basic block of a function. */
private[scalanative] final case class BlockId(raw: Int) extends AnyVal {
  def isNone: Boolean = raw < 0
}
private[scalanative] object BlockId {
  final val None = BlockId(-1)
}

/** An attribute list (function, return and parameter attributes). */
private[scalanative] final case class AttributeListId(raw: Int) extends AnyVal
private[scalanative] object AttributeListId {
  final val Empty = AttributeListId(0)
}

/** A metadata node, in the module's partition or, with the high bit set, in the partition of the function that refers
 *  to it.
 */
private[scalanative] final case class MetadataRef(raw: Int) extends AnyVal {
  def isNone: Boolean = raw == MetadataRef.NoneRaw
  def isDefined: Boolean = raw != MetadataRef.NoneRaw
  def isLocal: Boolean = raw < 0 && raw != MetadataRef.NoneRaw
  def index: Int = raw & ~MetadataRef.LocalBit
}
private[scalanative] object MetadataRef {

  /** Set in the references to the partition of a function */
  private final val LocalBit = Int.MinValue
  private final val NoneRaw = -1

  final val None = MetadataRef(NoneRaw)
  def module(index: Int): MetadataRef = MetadataRef(index)
  def local(index: Int): MetadataRef = MetadataRef(index | LocalBit)
}

/** An operand: its [[Value.Kind]] in the low bits, the index of the entry in the table of that kind in the others.
 *  Metadata operands keep the partition of their [[MetadataRef]] as the lowest bit of the index.
 */
private[scalanative] final class Value(val bits: Int) extends AnyVal {
  import Value._
  def kind: Kind = bits & KindMask
  def index: Int = bits >>> KindBits
  def isNone: Boolean = bits == NoneBits
  def isLocal: Boolean = bits != NoneBits && kind == Kind.Local
  def isGlobal: Boolean = bits != NoneBits && kind == Kind.Global
  def isConst: Boolean = bits != NoneBits && kind == Kind.Const
  def isMetadata: Boolean = bits != NoneBits && kind == Kind.Metadata
  def local: LocalId = LocalId(index)
  def global: GlobalId = GlobalId(index)
  def const: ConstId = ConstId(index)
  def metadata: MetadataRef = {
    val i = index
    val ref = i >>> 1
    if ((i & LocalMetadataBit) == 0) MetadataRef.module(ref)
    else MetadataRef.local(ref)
  }
  override def toString: String =
    if (isNone) "Value.None"
    else
      kind match {
        case Kind.Local  => s"Local($index)"
        case Kind.Global => s"Global($index)"
        case Kind.Const  => s"Const($index)"
        case _           => s"Metadata($metadata)"
      }
}
private[scalanative] object Value {

  /** What an operand refers to: an entry of which table */
  type Kind = scala.Int
  object Kind {
    final val Local = 0
    final val Global = 1
    final val Const = 2
    final val Metadata = 3
  }
  private final val KindBits = 2
  private final val KindMask = (1 << KindBits) - 1
  private final val NoneBits = -1

  /** The lowest bit of the index of a metadata operand in a function */
  private final val LocalMetadataBit = 1

  final val None = new Value(NoneBits)

  private def apply(kind: Kind, index: Int): Value =
    new Value(index << KindBits | kind)
  def local(id: LocalId): Value = Value(Kind.Local, id.raw)
  def global(id: GlobalId): Value = Value(Kind.Global, id.raw)
  def const(id: ConstId): Value = Value(Kind.Const, id.raw)
  def metadata(ref: MetadataRef): Value = {
    val partition = if (ref.isLocal) LocalMetadataBit else 0
    Value(Kind.Metadata, ref.index << 1 | partition)
  }
}

/** Read-only view of a list of operands. */
private[scalanative] final class Values(val raw: Array[Int]) extends AnyVal {
  def length: Int = raw.length
  def apply(i: Int): Value = new Value(raw(i))
  def isEmpty: Boolean = raw.length == 0
}
private[scalanative] object Values {
  val empty: Values = new Values(new Array[Int](0))
  // Without the boxing of varargs, for the most frequent counts
  def apply(a: Value): Values = new Values(Array(a.bits))
  def apply(a: Value, b: Value): Values = new Values(Array(a.bits, b.bits))
  def apply(a: Value, b: Value, c: Value): Values = new Values(Array(a.bits, b.bits, c.bits))
  def apply(values: Value*): Values = new Values(values.map(_.bits).toArray)
}

/** Read-only view of a list of types. */
private[scalanative] final class TypeIds(val raw: Array[Int]) extends AnyVal {
  def length: Int = raw.length
  def apply(i: Int): TypeId = TypeId(raw(i))
  def isEmpty: Boolean = raw.length == 0
  @inline def foreach(f: TypeId => Unit): Unit = {
    var i = 0
    while (i < raw.length) { f(TypeId(raw(i))); i += 1 }
  }
}
private[scalanative] object TypeIds {
  val empty: TypeIds = new TypeIds(new Array[Int](0))
  // Without the boxing of varargs, for the most frequent counts
  def apply(a: TypeId): TypeIds = new TypeIds(Array(a.raw))
  def apply(a: TypeId, b: TypeId): TypeIds = new TypeIds(Array(a.raw, b.raw))
  def apply(a: TypeId, b: TypeId, c: TypeId): TypeIds = new TypeIds(Array(a.raw, b.raw, c.raw))
  def apply(types: TypeId*): TypeIds = new TypeIds(types.map(_.raw).toArray)
}

/** Read-only view of a list of blocks. */
private[scalanative] final class BlockIds(val raw: Array[Int]) extends AnyVal {
  def length: Int = raw.length
  def apply(i: Int): BlockId = BlockId(raw(i))
}
private[scalanative] object BlockIds {
  val empty: BlockIds = new BlockIds(new Array[Int](0))
}

/** Read-only view of a list of metadata nodes. */
private[scalanative] final class MetadataRefs(val raw: Array[Int]) extends AnyVal {
  def length: Int = raw.length
  def apply(i: Int): MetadataRef = MetadataRef(raw(i))
  def isEmpty: Boolean = raw.length == 0
  @inline def foreach(f: MetadataRef => Unit): Unit = {
    var i = 0
    while (i < raw.length) { f(MetadataRef(raw(i))); i += 1 }
  }
}
private[scalanative] object MetadataRefs {
  val empty: MetadataRefs = new MetadataRefs(new Array[Int](0))
  def apply(refs: MetadataRef*): MetadataRefs = new MetadataRefs(refs.map(_.raw).toArray)
}

/** The name hint of a local or a block: a prefix, an optional number and a suffix, the strings interned in the module's
 *  [[NameTable]]. `_42`, `_42.0` and `gc.trap` are the names `("_", 42, "")`, `("_", 42, ".0")` and
 *  `("gc.trap", none, "")`. Writing a name allocates nothing, whatever its number.
 *
 *  Packed in a Long: the prefix in [[Name.PrefixShift]] and up, the suffix in [[Name.SuffixShift]] and up, each
 *  [[Name.PartBits]] wide, the number plus one below. [[Name.DefinedBit]] keeps every name non-zero, the top bit stays
 *  clear. As the parts of a module are few, a name with parts unlikely to repeat is a whole string instead, in the low
 *  bits, with [[Name.WholeBit]] set.
 */
private[scalanative] final class Name(val bits: Long) extends AnyVal {
  import Name._
  def isDefined: Boolean = bits != None.bits
  def isWhole: Boolean = (bits & WholeBit) != 0
  def prefix: Int = ((bits >>> PrefixShift) & PartMask).toInt
  def suffix: Int = ((bits >>> SuffixShift) & PartMask).toInt
  def number: Long = (bits & NumberMask) - 1

  /** The index of a whole name in the [[NameTable]] */
  def whole: Int = bits.toInt
}
private[scalanative] object Name {
  final val NumberBits = 39
  final val PartBits = 11
  final val SuffixShift = NumberBits
  final val PrefixShift = SuffixShift + PartBits
  final val DefinedBit = 1L << (PrefixShift + PartBits)
  final val WholeBit = DefinedBit << 1
  private final val NumberMask = (1L << NumberBits) - 1
  private final val PartMask = (1L << PartBits) - 1

  /** Distinct prefixes and suffixes of a module */
  final val MaxParts = 1 << PartBits
  final val NoNumber = -1L
  final val MaxNumber = NumberMask - 1

  val None: Name = new Name(0L)

  def apply(prefix: Int, number: Long, suffix: Int): Name = {
    if (number < NoNumber || number > MaxNumber) Checks.fail(s"name number out of range: $number")
    if (prefix < 0 || prefix >= MaxParts || suffix < 0 || suffix >= MaxParts) Checks.fail("name part out of range")
    new Name(prefix.toLong << PrefixShift | suffix.toLong << SuffixShift | (number + 1) | DefinedBit)
  }

  /** The whole name at `index` of the [[NameTable]]. */
  def whole(index: Int): Name = new Name(index.toLong | WholeBit | DefinedBit)
}

/** Read-only view of a list of names. */
private[scalanative] final class Names(val raw: Array[Long]) extends AnyVal {
  def length: Int = raw.length
  def apply(i: Int): Name = new Name(raw(i))
}
private[scalanative] object Names {
  val empty: Names = new Names(new Array[Long](0))
  def apply(names: Name*): Names = new Names(names.map(_.bits).toArray)
}

/** Interned strings of names: the prefixes and suffixes of [[Name]]s. */
private[scalanative] final class NameTable {
  private val strings = scala.collection.mutable.ArrayBuffer[String]("")
  private val index = new java.util.HashMap[String, Integer]()
  index.put("", 0)

  def intern(s: String): Int = {
    val known = index.get(s)
    if (known != null) known.intValue()
    else {
      val id = strings.size
      assert(id < Name.MaxParts, "too many distinct name parts")
      strings += s
      index.put(s, id)
      id
    }
  }
  def apply(id: Int): String = strings(id)
  def size: Int = strings.size

  /** The name `prefix` `number` `suffix`. */
  def name(prefix: String, number: Long, suffix: String): Name =
    Name(intern(prefix), number, intern(suffix))

  /** The name `s`. */
  def name(s: String): Name = Name(intern(s), Name.NoNumber, 0)

  // Names not split into parts: unbounded, not interned
  private val wholes = scala.collection.mutable.ArrayBuffer.empty[String]

  /** The name `s`, kept whole: for names whose parts would not repeat. */
  def whole(s: String): Name = {
    wholes += s
    Name.whole(wholes.size - 1)
  }
  def wholeName(index: Int): String = wholes(index)

  def show(name: Name): String =
    if (!name.isDefined) ""
    else if (name.isWhole) wholeName(name.whole)
    else {
      val n = name.number
      apply(name.prefix) + (if (n >= 0) n.toString else "") +
        apply(name.suffix)
    }

  private[ir] def copy(): Array[String] = strings.toArray
  private[ir] def copyWholes(): Array[String] = wholes.toArray
}
