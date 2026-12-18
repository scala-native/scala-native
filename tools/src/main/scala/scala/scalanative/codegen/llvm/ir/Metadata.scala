// scalafmt: { maxColumn = 120 }
package scala.scalanative.codegen.llvm.ir

import scala.collection.mutable

import Checks.fail

/** A metadata node. Strings and values are written inline in text and are not numbered; the other nodes are, except
 *  tuples marked inline. Optional fields are null, [[MetadataRef.None]] or [[MetadataNode.Absent]].
 */
private[scalanative] sealed trait MetadataNode
private[scalanative] object MetadataNode {
  final val Absent = Long.MinValue

  /** `!"value"` */
  final case class Str(value: String) extends MetadataNode

  /** A constant or a global as metadata, `i32 8`. */
  final case class ConstAsMD(value: Value) extends MetadataNode {
    require(value.isConst || value.isGlobal)
  }

  /** A local of a function as metadata: function-local only. */
  final case class LocalAsMD(local: LocalId) extends MetadataNode

  /** `!{...}`, a [[MetadataRef.None]] element is `null`. An inline tuple has no number: text writes it where it is
   *  used. Its elements are strings or values.
   */
  final case class Tuple(elems: MetadataRefs, isInline: Boolean) extends MetadataNode {
    override def hashCode: Int = Hash.ints(if (isInline) 1 else 0, elems.raw)
    override def equals(that: Any): Boolean = that match {
      case t: Tuple => isInline == t.isInline && java.util.Arrays.equals(elems.raw, t.elems.raw)
      case _        => false
    }
  }

  final case class DIExpression(ops: Array[Long]) extends MetadataNode {
    override def hashCode: Int = java.util.Arrays.hashCode(ops)
    override def equals(that: Any): Boolean = that match {
      case e: DIExpression => java.util.Arrays.equals(ops, e.ops)
      case _               => false
    }
  }

  final case class DIFile(filename: String, directory: String) extends MetadataNode

  final case class DICompileUnit(
      language: Int,
      file: MetadataRef,
      producer: String,
      isOptimized: Boolean,
      emissionKind: Int
  ) extends MetadataNode

  final case class DISubprogram(
      name: String,
      linkageName: String,
      scope: MetadataRef,
      file: MetadataRef,
      line: Long,
      tpe: MetadataRef,
      scopeLine: Long,
      unit: MetadataRef,
      flags: DIFlags,
      spFlags: DISPFlags,
      retainedNodes: MetadataRef
  ) extends MetadataNode

  final case class DILexicalBlock(scope: MetadataRef, file: MetadataRef, line: Long, column: Long) extends MetadataNode

  /** A location as a node, as the `inlinedAt` of another one. The debug locations of instructions are kept apart, see
   *  [[FunctionBuilder.debugLoc]].
   */
  final case class DILocation(line: Long, column: Long, scope: MetadataRef, inlinedAt: MetadataRef) extends MetadataNode

  final case class DILocalVariable(
      name: String,
      arg: Long,
      scope: MetadataRef,
      file: MetadataRef,
      line: Long,
      tpe: MetadataRef,
      flags: DIFlags
  ) extends MetadataNode

  final case class DIBasicType(name: String, size: Long, align: Long, encoding: Int) extends MetadataNode

  final case class DIDerivedType(
      tag: Int,
      name: String,
      scope: MetadataRef,
      file: MetadataRef,
      line: Long,
      baseType: MetadataRef,
      size: Long,
      offset: Long,
      flags: DIFlags,
      extraData: MetadataRef
  ) extends MetadataNode

  final case class DICompositeType(
      tag: Int,
      name: String,
      identifier: String,
      scope: MetadataRef,
      file: MetadataRef,
      line: Long,
      size: Long,
      elements: MetadataRef,
      flags: DIFlags,
      baseType: MetadataRef,
      dataLocation: MetadataRef
  ) extends MetadataNode

  final case class DISubroutineType(types: MetadataRef) extends MetadataNode

  final case class DISubrange(count: Long, lowerBound: Long) extends MetadataNode

  /** Calls `f` with each node the node refers to. */
  @inline def foreachRef(node: MetadataNode)(f: MetadataRef => Unit): Unit = {
    val n = refCount(node)
    var i = 0
    while (i < n) { f(ref(node, i)); i += 1 }
  }

  /** The number of nodes the node refers to, see [[ref]]. */
  def refCount(node: MetadataNode): Int = node match {
    case _: Str | _: ConstAsMD | _: LocalAsMD | _: DIExpression | _: DIFile | _: DIBasicType | _: DISubrange => 0
    case Tuple(elems, _)                        => elems.length
    case _: DICompileUnit | _: DISubroutineType => 1
    case _: DILexicalBlock | _: DILocation      => 2
    case _: DILocalVariable                     => 3
    case _: DIDerivedType                       => 4
    case _: DISubprogram | _: DICompositeType   => 5
  }

  /** The node `i` of those the node refers to, `i` below [[refCount]]. */
  def ref(node: MetadataNode, i: Int): MetadataRef = node match {
    case Tuple(elems, _)     => elems(i)
    case n: DICompileUnit    => n.file
    case n: DISubroutineType => n.types
    case n: DILexicalBlock   => if (i == 0) n.scope else n.file
    case n: DILocation       => if (i == 0) n.scope else n.inlinedAt
    case n: DILocalVariable  =>
      i match { case 0 => n.scope; case 1 => n.file; case _ => n.tpe }
    case n: DIDerivedType =>
      i match { case 0 => n.scope; case 1 => n.file; case 2 => n.baseType; case _ => n.extraData }
    case n: DISubprogram =>
      i match { case 0 => n.scope; case 1 => n.file; case 2 => n.tpe; case 3 => n.unit; case _ => n.retainedNodes }
    case n: DICompositeType =>
      i match {
        case 0 => n.scope; case 1 => n.file; case 2 => n.elements; case 3 => n.baseType; case _ => n.dataLocation
      }
    case other => throw new IndexOutOfBoundsException(s"$other refers to no node")
  }

  /** Whether text writes the node where it is used: it has no number. */
  def isInline(node: MetadataNode): Boolean = node match {
    case _: Str | _: ConstAsMD | _: LocalAsMD => true
    case t: Tuple                             => t.isInline
    case _                                    => false
  }
}

/** DWARF and DI constants, with their names in text. */
private[scalanative] object DW {
  final val TAG_array_type = 0x01
  final val TAG_class_type = 0x02
  final val TAG_member = 0x0d
  final val TAG_pointer_type = 0x0f
  final val TAG_reference_type = 0x10
  final val TAG_structure_type = 0x13
  final val TAG_typedef = 0x16
  final val TAG_union_type = 0x17
  final val TAG_inheritance = 0x1c
  final val TAG_base_type = 0x24

  def tagName(tag: Int): String = tag match {
    case TAG_array_type     => "DW_TAG_array_type"
    case TAG_class_type     => "DW_TAG_class_type"
    case TAG_member         => "DW_TAG_member"
    case TAG_pointer_type   => "DW_TAG_pointer_type"
    case TAG_reference_type => "DW_TAG_reference_type"
    case TAG_structure_type => "DW_TAG_structure_type"
    case TAG_typedef        => "DW_TAG_typedef"
    case TAG_union_type     => "DW_TAG_union_type"
    case TAG_inheritance    => "DW_TAG_inheritance"
    case other              => other.toString
  }

  final val ATE_address = 0x01
  final val ATE_boolean = 0x02
  final val ATE_float = 0x04
  final val ATE_signed = 0x05
  final val ATE_signed_char = 0x06
  final val ATE_unsigned = 0x07
  final val ATE_unsigned_char = 0x08
  final val ATE_UTF = 0x10

  def encodingName(ate: Int): String = ate match {
    case ATE_address       => "DW_ATE_address"
    case ATE_boolean       => "DW_ATE_boolean"
    case ATE_float         => "DW_ATE_float"
    case ATE_signed        => "DW_ATE_signed"
    case ATE_signed_char   => "DW_ATE_signed_char"
    case ATE_unsigned      => "DW_ATE_unsigned"
    case ATE_unsigned_char => "DW_ATE_unsigned_char"
    case ATE_UTF           => "DW_ATE_UTF"
    case other             => other.toString
  }

  final val LANG_C_plus_plus = 0x0004

  def languageName(lang: Int): String = lang match {
    case LANG_C_plus_plus => "DW_LANG_C_plus_plus"
    case other            => other.toString
  }

  // DICompileUnit::DebugEmissionKind
  final val NoDebug = 0
  final val FullDebug = 1
  final val LineTablesOnly = 2

  def emissionKindName(kind: Int): String = kind match {
    case NoDebug        => "NoDebug"
    case FullDebug      => "FullDebug"
    case LineTablesOnly => "LineTablesOnly"
    case other          => other.toString
  }
}

/** DINode::DIFlags, written in bit order as LLVM does. */
private[scalanative] final case class DIFlags(bits: Int) extends AnyVal {
  def |(other: DIFlags): DIFlags = DIFlags(bits | other.bits)
  def isEmpty: Boolean = bits == 0
}
private[scalanative] object DIFlags {
  val Zero = DIFlags(0)
  // The accessibility field
  val Private = DIFlags(1)
  val Protected = DIFlags(2)
  val Public = DIFlags(3)
  private final val AccessibilityMask = 3
  val FwdDecl = DIFlags(1 << 2)
  val AppleBlock = DIFlags(1 << 3)
  val Virtual = DIFlags(1 << 5)
  val Artificial = DIFlags(1 << 6)
  val Explicit = DIFlags(1 << 7)
  val Prototyped = DIFlags(1 << 8)
  val ObjcClassComplete = DIFlags(1 << 9)
  val ObjectPointer = DIFlags(1 << 10)
  val Vector = DIFlags(1 << 11)
  val StaticMember = DIFlags(1 << 12)
  val LValueReference = DIFlags(1 << 13)
  val RValueReference = DIFlags(1 << 14)
  val ExportSymbols = DIFlags(1 << 15)
  // The inheritance field
  val SingleInheritance = DIFlags(1 << 16)
  val MultipleInheritance = DIFlags(2 << 16)
  val VirtualInheritance = DIFlags(3 << 16)
  private final val InheritanceMask = 3 << 16
  val IntroducedVirtual = DIFlags(1 << 18)
  val BitField = DIFlags(1 << 19)
  val NoReturn = DIFlags(1 << 20)
  val TypePassByValue = DIFlags(1 << 22)
  val TypePassByReference = DIFlags(1 << 23)
  val EnumClass = DIFlags(1 << 24)
  val Thunk = DIFlags(1 << 25)
  val NonTrivial = DIFlags(1 << 26)
  val BigEndian = DIFlags(1 << 27)
  val LittleEndian = DIFlags(1 << 28)

  private val single: Array[(DIFlags, String)] = Array(
    FwdDecl -> "DIFlagFwdDecl",
    AppleBlock -> "DIFlagAppleBlock",
    Virtual -> "DIFlagVirtual",
    Artificial -> "DIFlagArtificial",
    Explicit -> "DIFlagExplicit",
    Prototyped -> "DIFlagPrototyped",
    ObjcClassComplete -> "DIFlagObjcClassComplete",
    ObjectPointer -> "DIFlagObjectPointer",
    Vector -> "DIFlagVector",
    StaticMember -> "DIFlagStaticMember",
    LValueReference -> "DIFlagLValueReference",
    RValueReference -> "DIFlagRValueReference",
    ExportSymbols -> "DIFlagExportSymbols",
    IntroducedVirtual -> "DIFlagIntroducedVirtual",
    BitField -> "DIFlagBitField",
    NoReturn -> "DIFlagNoReturn",
    TypePassByValue -> "DIFlagTypePassByValue",
    TypePassByReference -> "DIFlagTypePassByReference",
    EnumClass -> "DIFlagEnumClass",
    Thunk -> "DIFlagThunk",
    NonTrivial -> "DIFlagNonTrivial",
    BigEndian -> "DIFlagBigEndian",
    LittleEndian -> "DIFlagLittleEndian"
  )

  /** The names of the flags, ` | ` separated, as LLVM splits them: the accessibility and inheritance fields first, then
   *  each flag in bit order.
   */
  def show(flags: DIFlags, out: Appendable): Unit = {
    var first = true
    def name(s: String): Unit = {
      if (!first) out.append(" | ")
      out.append(s)
      first = false
    }
    DIFlags(flags.bits & AccessibilityMask) match {
      case Private   => name("DIFlagPrivate")
      case Protected => name("DIFlagProtected")
      case Public    => name("DIFlagPublic")
      case _         => ()
    }
    DIFlags(flags.bits & InheritanceMask) match {
      case SingleInheritance   => name("DIFlagSingleInheritance")
      case MultipleInheritance => name("DIFlagMultipleInheritance")
      case VirtualInheritance  => name("DIFlagVirtualInheritance")
      case _                   => ()
    }
    var i = 0
    while (i < single.length) {
      val (flag, s) = single(i)
      if ((flags.bits & flag.bits) != 0) name(s)
      i += 1
    }
  }
}

/** DISubprogram::DISPFlags. */
private[scalanative] final case class DISPFlags(bits: Int) extends AnyVal {
  def |(other: DISPFlags): DISPFlags = DISPFlags(bits | other.bits)
  def isEmpty: Boolean = bits == 0
}
private[scalanative] object DISPFlags {
  val Zero = DISPFlags(0)
  // The virtuality field
  val Virtual = DISPFlags(1)
  val PureVirtual = DISPFlags(2)
  private final val VirtualityMask = 3
  val LocalToUnit = DISPFlags(1 << 2)
  val Definition = DISPFlags(1 << 3)
  val Optimized = DISPFlags(1 << 4)

  def show(flags: DISPFlags, out: Appendable): Unit = {
    var first = true
    def name(s: String): Unit = {
      if (!first) out.append(" | ")
      out.append(s)
      first = false
    }
    DISPFlags(flags.bits & VirtualityMask) match {
      case Virtual     => name("DISPFlagVirtual")
      case PureVirtual => name("DISPFlagPureVirtual")
      case _           => ()
    }
    if ((flags.bits & LocalToUnit.bits) != 0) name("DISPFlagLocalToUnit")
    if ((flags.bits & Definition.bits) != 0) name("DISPFlagDefinition")
    if ((flags.bits & Optimized.bits) != 0) name("DISPFlagOptimized")
  }
}

/** Where metadata is numbered for text, shared by the module's partition and the functions': text numbers each node in
 *  the order it is created and writes the nodes in the order they are defined. A node is created before it is defined
 *  when reserved: for cycles, or to number it before the nodes it refers to.
 */
private[ir] final class MetadataNumbering {
  private var next = 0

  /** The [[MetadataOrderEntry]]s, in the order text writes them */
  val order = new LongBuf(1024)

  def take(): Int = { val s = next; next += 1; s }
  def giveBack(slot: Int): Unit = {
    assert(slot == next - 1, "only the last number can be given back")
    next -= 1
  }
  def count: Int = next
  def defined(kind: MetadataOrderEntry.Kind, owner: MetadataOwner, index: Int): Unit =
    order += MetadataOrderEntry(kind, owner, index).bits
}

/** Who metadata belongs to: the module, or a function by its ordinal. */
private[scalanative] final case class MetadataOwner(raw: Int) extends AnyVal {
  def isModule: Boolean = raw == 0
  def functionOrdinal: Int = raw - 1
}
private[scalanative] object MetadataOwner {
  val Module = MetadataOwner(0)
  def function(ordinal: Int): MetadataOwner = MetadataOwner(ordinal + 1)
}

/** A definition, in the order text writes metadata: its kind in the top bits, its owner in the middle ones, its index
 *  in the partition of its owner in the low 32 bits.
 */
private[scalanative] final class MetadataOrderEntry(val bits: Long) extends AnyVal {
  import MetadataOrderEntry._
  def kind: Kind = (bits >>> KindShift).toInt
  def owner: MetadataOwner =
    MetadataOwner(((bits >>> OwnerShift) & OwnerMask).toInt)
  def index: Int = bits.toInt
}
private[scalanative] object MetadataOrderEntry {

  /** What is defined */
  type Kind = scala.Int
  object Kind {
    final val Node = 0
    final val DebugLoc = 1
    final val Named = 2
  }
  private final val KindShift = 62
  private final val OwnerShift = 32
  private final val OwnerMask = (1L << (KindShift - OwnerShift)) - 1

  def apply(kind: Kind, owner: MetadataOwner, index: Int): MetadataOrderEntry =
    new MetadataOrderEntry(
      kind.toLong << KindShift | owner.raw.toLong << OwnerShift |
        (index.toLong & 0xffffffffL)
    )
}

/** The metadata nodes of a partition: the module's, or those of one function. A node of a function may refer to nodes
 *  of the module, never the reverse.
 *
 *  `unique` stores equal nodes once, `distinct` never merges them. A node referring to a reserved node not defined yet
 *  is not merged with others: what it is equal to is not known until then.
 */
private[scalanative] final class MetadataBuilder private[ir] (
    numbering: MetadataNumbering,
    module: MetadataBuilder,
    owner: MetadataOwner
) {
  private def isLocal = module ne null
  private val nodes = mutable.ArrayBuffer.empty[MetadataNode]
  private val slots = new IntBuf(256)
  private val distinctFlags = mutable.BitSet.empty
  private val uniqued = new java.util.HashMap[MetadataNode, Integer]()

  private def ref(index: Int): MetadataRef =
    if (isLocal) MetadataRef.local(index) else MetadataRef.module(index)

  private def indexOf(r: MetadataRef): Int = {
    if (!r.isDefined) fail("no metadata node")
    if (r.isLocal != isLocal) fail(s"$r is not in this partition")
    r.index
  }

  def size: Int = nodes.size

  /** The node `r` refers to, null if reserved and not defined yet. */
  def apply(r: MetadataRef): MetadataNode =
    if (r.isLocal == isLocal) nodes(indexOf(r))
    else module(r)

  /** The number of the node in text, -1 if written inline. */
  def slot(r: MetadataRef): Int =
    if (r.isLocal == isLocal) slots(indexOf(r))
    else module.slot(r)

  private def isUndefined(r: MetadataRef): Boolean =
    r.isDefined && (if (r.isLocal == isLocal) nodes(r.index) eq null
                    else module.isUndefined(r))

  /** Reserves a numbered node, to be defined by [[define]] or [[uniqueAt]]. */
  def reserve(): MetadataRef = {
    val i = nodes.size
    nodes += null
    slots += numbering.take()
    ref(i)
  }

  /** Gives back the reserved `r`, which must be the last node reserved. */
  def release(r: MetadataRef): Unit = {
    val i = indexOf(r)
    if (!(i == nodes.size - 1 && (nodes(i) eq null))) fail(s"cannot release $r")
    nodes.remove(i)
    numbering.giveBack(slots.removeLast())
  }

  /** Defines the reserved `r` as `node`. */
  def define(r: MetadataRef, node: MetadataNode, distinct: Boolean = false): MetadataRef = {
    val i = indexOf(r)
    if (!(nodes(i) eq null)) fail(s"$r already defined")
    if (MetadataNode.isInline(node)) fail("inline nodes are not reserved")
    check(node)
    store(i, node, distinct)
    r
  }

  /** Replaces the distinct node `r` refers to, which no node is merged with. */
  def redefine(r: MetadataRef, node: MetadataNode): Unit = {
    val i = indexOf(r)
    if (!distinctFlags.contains(i)) fail(s"$r is not a distinct node")
    if (MetadataNode.isInline(node)) fail("inline nodes are not distinct")
    check(node)
    nodes(i) = node
  }

  /** Stores the checked `node` at the reserved index `i`. */
  private def store(i: Int, node: MetadataNode, distinct: Boolean): Unit = {
    nodes(i) = node
    if (distinct) distinctFlags += i
    else if (isMergeable(node)) uniqued.putIfAbsent(node, i)
    numbering.defined(MetadataOrderEntry.Kind.Node, owner, i)
  }

  /** `node`, an equal node defined before if there is one. Otherwise defines it as the reserved `r`; if not, gives `r`
   *  back.
   */
  def uniqueAt(r: MetadataRef, node: MetadataNode): MetadataRef = {
    val known = uniqued.get(node)
    if (known != null) {
      release(r)
      ref(known.intValue())
    } else define(r, node)
  }

  /** `node`, stored once. */
  def unique(node: MetadataNode): MetadataRef = {
    val known = uniqued.get(node)
    if (known != null) ref(known.intValue())
    else if (MetadataNode.isInline(node)) {
      check(node)
      val i = nodes.size
      nodes += node
      slots += -1
      if (isMergeable(node)) uniqued.put(node, i)
      ref(i)
    } else {
      // Checked before a number is taken
      check(node)
      val r = reserve()
      store(indexOf(r), node, distinct = false)
      r
    }
  }

  /** `node`, never merged with another. */
  def distinct(node: MetadataNode): MetadataRef = {
    check(node)
    val r = reserve()
    store(indexOf(r), node, distinct = true)
    r
  }

  def str(s: String): MetadataRef = unique(MetadataNode.Str(s))
  def value(v: Value): MetadataRef = unique(MetadataNode.ConstAsMD(v))
  def tuple(elems: MetadataRef*): MetadataRef =
    unique(MetadataNode.Tuple(MetadataRefs(elems: _*), isInline = false))
  def inlineTuple(elems: MetadataRef*): MetadataRef =
    unique(MetadataNode.Tuple(MetadataRefs(elems: _*), isInline = true))

  private def isMergeable(node: MetadataNode): Boolean = {
    val n = MetadataNode.refCount(node)
    var i = 0
    while (i < n && !isUndefined(MetadataNode.ref(node, i))) i += 1
    i == n
  }

  private def check(node: MetadataNode): Unit = {
    val n = MetadataNode.refCount(node)
    var i = 0
    while (i < n) {
      val r = MetadataNode.ref(node, i)
      if (r.isDefined) {
        if (r.isLocal && !isLocal) fail(s"module metadata cannot refer to function metadata $r")
        if (r.isLocal == isLocal && r.index >= nodes.size) fail(s"no node $r")
      }
      i += 1
    }
    node match {
      case _: MetadataNode.LocalAsMD =>
        if (!isLocal) fail("a local is function metadata")
      case MetadataNode.Tuple(elems, true) =>
        var i = 0
        while (i < elems.length) {
          val e = elems(i)
          if (!(e.isNone || MetadataNode.isInline(apply(e))))
            fail("an inline tuple holds strings and values")
          i += 1
        }
      case _ => ()
    }
  }

  private[ir] def freeze(): MetadataPartition =
    new MetadataPartition(
      nodes.toArray,
      slots.toArray,
      scala.collection.immutable.BitSet
        .fromBitMaskNoCopy(distinctFlags.toBitMask),
      isLocal
    )
}

/** The metadata nodes of a partition, frozen. */
private[scalanative] final class MetadataPartition(
    nodes: Array[MetadataNode],
    slots: Array[Int],
    distinctFlags: scala.collection.immutable.BitSet,
    val isLocal: Boolean
) {
  def size: Int = nodes.length
  def node(index: Int): MetadataNode = nodes(index)
  def slot(index: Int): Int = slots(index)
  def isDistinct(index: Int): Boolean = distinctFlags.contains(index)
}
private[scalanative] object MetadataPartition {
  val empty = new MetadataPartition(Array.empty, Array.empty, scala.collection.immutable.BitSet.empty, isLocal = true)
}

/** DWARF expression operators, with their names in text. */
private[scalanative] object DIExpressionOps {
  final val Deref = 0x06L
  final val PlusUconst = 0x23L
  final val StackValue = 0x9fL
  final val LLVMFragment = 0x1000L

  def name(op: Long): String = op match {
    case Deref        => "DW_OP_deref"
    case PlusUconst   => "DW_OP_plus_uconst"
    case StackValue   => "DW_OP_stack_value"
    case LLVMFragment => "DW_OP_LLVM_fragment"
    case other        => other.toString
  }
}
