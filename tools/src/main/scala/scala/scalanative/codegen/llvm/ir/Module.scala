// scalafmt: { maxColumn = 120 }
package scala.scalanative.codegen.llvm.ir

import scala.scalanative.codegen.llvm.ir.{BitcodeCodes => Code}

private[scalanative] sealed abstract class Linkage(val name: String, val code: Int)
private[scalanative] object Linkage {
  case object External extends Linkage("external", Code.Linkage.External)
  case object Private extends Linkage("private", Code.Linkage.Private)
  case object Internal extends Linkage("internal", Code.Linkage.Internal)
  case object AvailableExternally extends Linkage("available_externally", Code.Linkage.AvailableExternally)
  case object LinkOnce extends Linkage("linkonce", Code.Linkage.LinkOnce)
  case object LinkOnceODR extends Linkage("linkonce_odr", Code.Linkage.LinkOnceODR)
  case object Weak extends Linkage("weak", Code.Linkage.Weak)
  case object WeakODR extends Linkage("weak_odr", Code.Linkage.WeakODR)
  case object Common extends Linkage("common", Code.Linkage.Common)
  case object Appending extends Linkage("appending", Code.Linkage.Appending)
  case object ExternWeak extends Linkage("extern_weak", Code.Linkage.ExternWeak)
}

private[scalanative] sealed abstract class Visibility(val name: String, val code: Int)
private[scalanative] object Visibility {
  case object Default extends Visibility("", Code.Visibility.Default)
  case object Hidden extends Visibility("hidden", Code.Visibility.Hidden)
  case object Protected extends Visibility("protected", Code.Visibility.Protected)
}

private[scalanative] sealed abstract class DLLStorageClass(val name: String, val code: Int)
private[scalanative] object DLLStorageClass {
  case object Default extends DLLStorageClass("", Code.DLLStorageClass.Default)
  case object Import extends DLLStorageClass("dllimport", Code.DLLStorageClass.Import)
  case object Export extends DLLStorageClass("dllexport", Code.DLLStorageClass.Export)
}

private[scalanative] sealed abstract class UnnamedAddr(val name: String, val code: Int)
private[scalanative] object UnnamedAddr {
  case object None extends UnnamedAddr("", Code.UnnamedAddr.None)
  case object Global extends UnnamedAddr("unnamed_addr", Code.UnnamedAddr.Global)
  case object Local extends UnnamedAddr("local_unnamed_addr", Code.UnnamedAddr.Local)
}

private[scalanative] sealed abstract class ThreadLocalMode(val name: String, val code: Int)
private[scalanative] object ThreadLocalMode {
  case object NotThreadLocal extends ThreadLocalMode("", Code.ThreadLocal.NotThreadLocal)
  case object GeneralDynamic extends ThreadLocalMode("thread_local", Code.ThreadLocal.GeneralDynamic)
  case object LocalDynamic extends ThreadLocalMode("thread_local(localdynamic)", Code.ThreadLocal.LocalDynamic)
  case object InitialExec extends ThreadLocalMode("thread_local(initialexec)", Code.ThreadLocal.InitialExec)
  case object LocalExec extends ThreadLocalMode("thread_local(localexec)", Code.ThreadLocal.LocalExec)
}

private[scalanative] sealed abstract class ComdatKind(val name: String, val code: Int)
private[scalanative] object ComdatKind {
  case object Any extends ComdatKind("any", Code.Comdat.Any)
  case object ExactMatch extends ComdatKind("exactmatch", Code.Comdat.ExactMatch)
  case object Largest extends ComdatKind("largest", Code.Comdat.Largest)
  case object NoDeduplicate extends ComdatKind("nodeduplicate", Code.Comdat.NoDeduplicate)
  case object SameSize extends ComdatKind("samesize", Code.Comdat.SameSize)
}

private[scalanative] final case class Comdat(name: String, kind: ComdatKind)

/** What globals of all kinds have. */
private[scalanative] final case class GlobalAttrs(
    linkage: Linkage = Linkage.External,
    visibility: Visibility = Visibility.Default,
    dllStorage: DLLStorageClass = DLLStorageClass.Default,
    dsoLocal: Boolean = false,
    unnamedAddr: UnnamedAddr = UnnamedAddr.None,
    threadLocal: ThreadLocalMode = ThreadLocalMode.NotThreadLocal,
    addrSpace: AddressSpace = AddressSpace.Default,
    align: Alignment = Alignment.Unspecified,
    /** null if none */
    section: String = null,
    comdat: ComdatId = ComdatId.None
)
private[scalanative] object GlobalAttrs {
  val default = GlobalAttrs()
}

/** A global variable, function or alias. */
private[scalanative] sealed trait Global {
  def name: String
  def attrs: GlobalAttrs

  /** The type of the value: of the variable, the function or the aliasee. */
  def valueType: TypeId
}
private[scalanative] object Global {

  /** A global variable; a declaration without an initializer. */
  final case class Variable(
      name: String,
      valueType: TypeId,
      isConstant: Boolean,
      /** [[Value.None]] for a declaration */
      init: Value,
      attrs: GlobalAttrs
  ) extends Global

  /** A function; a declaration without a body. */
  final case class Function(
      name: String,
      valueType: TypeId,
      callingConv: CallingConv,
      attributeList: AttributeListId,
      /** [[Value.None]] if none */
      personality: Value,
      /** The `!dbg` attachment, [[MetadataRef.None]] if none */
      subprogram: MetadataRef,
      attrs: GlobalAttrs,
      /** null for a declaration */
      body: FunctionBody
  ) extends Global {
    def isDeclaration: Boolean = body == null
  }

  final case class Alias(name: String, valueType: TypeId, aliasee: Value, attrs: GlobalAttrs) extends Global
}

/** The body of a function. Locals `0` until the number of parameters are the arguments, the others are instruction
 *  results.
 */
private[scalanative] final class FunctionBody(
    /** The function's position among the functions with a body */
    val ordinal: Int,
    val numParams: Int,
    /** By [[BlockId]] */
    val blocks: Array[Block],
    /** The blocks in the order of their instructions, the entry block first */
    val blockOrder: Array[Int],
    /** The instructions of the blocks, block after block. For each one, `results` has its result local, -1 if none,
     *  `debugLocs` its debug location, -1 if none, and `attachments` the start of its metadata attachments in the pool,
     *  -1 if none; `attachments` is null if no instruction has any.
     */
    val insts: Array[Inst],
    val results: Array[Int],
    val debugLocs: Array[Int],
    val attachments: Array[Int],
    val localTypes: Array[Int],
    val localNames: Array[Long],
    /** Debug locations: line, column, scope, inlinedAt and number in text */
    val locLine: Array[Long],
    val locColumn: Array[Long],
    val locScope: Array[Int],
    val locInlinedAt: Array[Int],
    val locSlot: Array[Int],
    /** Metadata attachments, see [[Block]]: a count, then kind and node pairs */
    val attachmentPool: Array[Int],
    val metadata: MetadataPartition,
    /** The constants operands refer to, in order of first use */
    val constantsUsed: Array[Int]
) {
  def numLocals: Int = localTypes.length
  def localType(id: LocalId): TypeId = TypeId(localTypes(id.raw))
  def localName(local: Int): Name = new Name(localNames(local))

  /** The debug location of instruction `inst` */
  def debugLoc(inst: Int): DebugLocId = DebugLocId(debugLocs(inst))

  /** The body without its instructions, once written: what metadata, written last, still refers to. */
  def withoutCode: FunctionBody = new FunctionBody(
    ordinal,
    numParams,
    Array.empty,
    Array.empty,
    Array.empty,
    Array.empty,
    Array.empty,
    null,
    localTypes,
    localNames,
    locLine,
    locColumn,
    locScope,
    locInlinedAt,
    locSlot,
    Array.emptyIntArray,
    metadata,
    constantsUsed
  )
}

/** An entity of the module, in the order text writes them: a global, a named type or a comdat. Its [[Entity.Kind]] is
 *  in the top bits, its index in the others.
 */
private[scalanative] final class Entity(val bits: Int) extends AnyVal {
  import Entity._
  def kind: Kind = bits >>> KindShift
  def index: Int = bits & IndexMask
}
private[scalanative] object Entity {

  /** What an entity is: an entry of which table */
  type Kind = scala.Int
  object Kind {
    final val Global = 0
    final val NamedType = 1
    final val Comdat = 2
  }
  private final val KindShift = 30
  private final val IndexMask = (1 << KindShift) - 1

  private def apply(kind: Kind, index: Int): Entity =
    new Entity(kind << KindShift | index)
  def global(id: GlobalId): Entity = Entity(Kind.Global, id.raw)
  def namedType(id: TypeId): Entity = Entity(Kind.NamedType, id.raw)
  def comdat(id: ComdatId): Entity = Entity(Kind.Comdat, id.raw)
}

/** What a printer reads of a module, finished or being built: a function can be written as soon as it is built. */
private[scalanative] trait ModuleView {
  def types: TypeTable
  def constants: ConstTable
  def attributes: AttributeTable
  def name(part: Int): String
  def wholeName(index: Int): String
  def global(id: GlobalId): Global
  def comdat(id: ComdatId): Comdat

  /** The type of a constant or global operand, `metadata` for metadata. */
  def operandType(v: Value): TypeId = v.kind match {
    case Value.Kind.Const    => constants.typeOf(v.const)
    case Value.Kind.Global   => types.ptr(global(v.global).attrs.addrSpace)
    case Value.Kind.Metadata => types.metadata
    case _                   => throw new IllegalArgumentException("a local has a function")
  }

  /** The node of module metadata. */
  def moduleNode(r: MetadataRef): MetadataNode

  /** The number in text of module metadata. */
  def moduleSlot(r: MetadataRef): Int
}

/** A finished module, which the printers read. */
private[scalanative] final class Module(
    val triple: String,
    val types: TypeTable,
    val constants: ConstTable,
    val attributes: AttributeTable,
    val names: Array[String],
    val wholeNames: Array[String],
    val globals: Array[Global],
    val comdats: Array[Comdat],
    /** The module's entities, see [[Entity]] */
    val entities: Array[Int],
    val bodies: Array[FunctionBody],
    val metadata: MetadataPartition,
    val namedMetadata: Array[(String, MetadataRefs)],
    /** Order in which text writes metadata, see [[MetadataNumbering]] */
    private[ir] val metadataOrder: Array[Long]
) extends ModuleView {
  def global(id: GlobalId): Global = globals(id.raw)
  def name(part: Int): String = names(part)
  def wholeName(index: Int): String = wholeNames(index)
  def comdat(id: ComdatId): Comdat = comdats(id.raw)
  def moduleNode(r: MetadataRef): MetadataNode = metadata.node(r.index)
  def moduleSlot(r: MetadataRef): Int = metadata.slot(r.index)
}
