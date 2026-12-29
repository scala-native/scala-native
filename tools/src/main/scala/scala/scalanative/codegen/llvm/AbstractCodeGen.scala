package scala.scalanative.codegen
package llvm

import java.nio.file.{Path, Paths}

import scala.collection.mutable

import scala.scalanative.build.{
  BuildException, BuildTarget, TargetFunctionAttributes
}
import scala.scalanative.codegen.llvm.compat.os.OsCompat
import scala.scalanative.codegen.{
  AllocationFastPath, ClassReference, GlobalSections, Lower,
  Metadata => CodeGenMetadata
}
import scala.scalanative.io.VirtualDirectory
import scala.scalanative.nir.ControlFlow.{Block, Graph => CFG}
import scala.scalanative.nir.Defn.Define.DebugInfo
import scala.scalanative.util.{unreachable, unsupported}
import scala.scalanative.{linker, nir}

private[codegen] object AbstractCodeGen {
  private val TbaaKindNames = Array("field ", "element ", "array length ")

  private final case class ConstantKey(
      value: nir.Val,
      section: Option[GlobalSections.Section]
  )
}

/** Generates the LLVM IR of a file: builds it as an [[ir.Module]], then writes
 *  it as text or as bitcode.
 */
private[codegen] abstract class AbstractCodeGen(
    env: Map[nir.Global, nir.Defn],
    defns: Seq[nir.Defn]
)(implicit val meta: CodeGenMetadata)
    extends MetadataCodeGen {
  import meta.{config, platform}
  import platform._

  import AbstractCodeGen.{ConstantKey, TbaaKindNames}

  /** The target of the module, null if none. */
  protected def moduleTriple: String = targetTriple.orNull

  /** The module of the file */
  protected[llvm] final val moduleBuilder = new ir.ModuleBuilder(moduleTriple)
  protected[llvm] final def types: ir.TypeTable = moduleBuilder.types
  protected[llvm] final def constants: ir.ConstTable = moduleBuilder.constants

  // The prefix of the names of NIR locals and blocks
  private val nirNamePrefix = moduleBuilder.names.intern("_")

  /** The names of the parameters of a function, which they are the first locals
   *  of.
   */
  private def paramNames(params: Seq[nir.Val.Local]): ir.Names = {
    val names = new Array[Long](params.size)
    val it = params.iterator
    var i = 0
    while (it.hasNext) {
      val p = it.next()
      names(i) = nirName(p.id.id).bits
      localIds(p.id.id) = i
      i += 1
    }
    new ir.Names(names)
  }

  /** The name `_<id><suffix>` of a NIR local or block. */
  protected[llvm] final def nirName(id: Long, suffix: String = ""): ir.Name =
    ir.Name(
      nirNamePrefix,
      id,
      if (suffix.isEmpty) 0 else moduleBuilder.names.intern(suffix)
    )

  // The function being generated
  protected[llvm] var functionBuilder: ir.FunctionBuilder = _
  protected var debugInfo: DebugInfo = DebugInfo.empty
  protected var defnScopes: DefnScopes = _
  private var fresh: nir.Fresh = _
  private val localIds = new ir.LongIntMap(256)
  private val blockIds = new ir.LongIntMap(64)
  private val landingPads = new ir.LongIntMap(16)
  private val landingPadSuccs = new ir.LongIntMap(16)
  private val unwindHeaders = new ir.LongIntMap(16)
  private var cleanupFrame: ir.LocalId = ir.LocalId.None

  private var currentBlockName: nir.Local = _
  private var currentBlockSplit: Int = _
  // Whether the function being generated polls the GC yield point trap
  private var usesGCYieldTrap = false
  private var gcYieldTrap: ir.LocalId = ir.LocalId.None

  // By local id
  private val copies = mutable.LongMap.empty[nir.Val]
  private var cleanupPads = CleanupLandingPads.empty
  private val deps = mutable.Set.empty[nir.Global.Member]
  deps.sizeHint(1024)
  private val generated = mutable.Set.empty[String]
  generated.sizeHint(1024)
  private val externSigMembers = mutable.Map.empty[nir.Sig, nir.Global.Member]

  // Globals defined by the file, in order
  private val definedGlobals = new ir.IntBuf(1024)

  final val os: OsCompat = {
    import scala.scalanative.codegen.llvm.compat.os._
    if (meta.platform.targetsWindows)
      if (meta.buildConfig.targetsWindowsGnu)
        new WindowsGnuCompat(this)
      else if (meta.buildConfig.usingWindowsLandingPads)
        new WindowsLandingPadsCompat(this)
      else
        new WindowsCxxCompat(this)
    else new UnixCompat(this)
  }

  protected final val moduleWriter = ir.ModuleWriter(meta.config.emitTextualIR)

  /** Generates the definitions of the file and writes them. */
  def gen(id: String, dir: VirtualDirectory): Path =
    if (meta.config.emitTextualIR) genStreamed(id, dir) else genWhole(id, dir)

  /** Builds the whole module, then writes it: bitcode puts the tables of the
   *  module before the function bodies.
   */
  private def genWhole(id: String, dir: VirtualDirectory): Path = {
    genPlatformMetadata()
    genPrelude()
    genDefns(defns)(_ => ())
    genModuleTail()
    write(dir, id)
  }

  /** Writes the definitions of the file as they are generated, the code of a
   *  function dropped once written, then the declarations they need before them
   *  and the metadata after them.
   */
  private def genStreamed(id: String, dir: VirtualDirectory): Path = {
    val body = Paths.get(s"$id-body.ll")
    val headers = Paths.get(s"$id.ll")
    val metadata = Paths.get(s"$id-metadata.ll")

    genPlatformMetadata()
    genPrelude()
    dir.write(body) { writer =>
      val stream = new ir.TextWriter.Stream(moduleBuilder, writer)
      genDefns(defns) { defined =>
        stream.entity(ir.Entity.global(defined))
        moduleBuilder.global(defined) match {
          case f: ir.Global.Function if !f.isDeclaration =>
            moduleBuilder.dropCode(defined)
          case _ => ()
        }
      }
      stream.flush()
    }
    genModuleTail()

    val module = moduleBuilder.finish()
    // The headers replace the file of an earlier run: written last, so a failure leaves it whole
    dir.write(metadata)(ir.TextWriter.writeMetadata(module, _))
    dir.write(headers) { writer =>
      val count = module.entities.length - definedGlobals.size
      ir.TextWriter.writeEntities(module, count, writer)
    }
    dir.merge(Seq(body, metadata), headers)
  }

  /** What follows the definitions, then the definitions placed after the
   *  declarations they need, as text writes them.
   */
  private def genModuleTail(): Unit = {
    genConsts()
    genUsedGlobals()
    genDeps()
    definedGlobals.foreach(id => moduleBuilder.place(ir.GlobalId(id)))
    // Need to be generated after traversing all compilation units
    dbg("llvm.dbg.cu")(compilationUnits: _*)
  }

  /** Writes the module as `name.ll` or `name.bc`. */
  protected def write(dir: VirtualDirectory, name: String): Path = {
    val path = Paths.get(s"$name.${moduleWriter.fileExtension}")
    dir.write(path, moduleWriter.encode(moduleBuilder.finish()))
    dir.path.resolve(path)
  }

  private def genPlatformMetadata(): Unit = {
    import MetadataCodeGen._
    def flag(behavior: Int, name: String, value: Int): ir.MetadataRef =
      moduleBuilder.metadata.tuple(
        moduleBuilder.metadata.value(
          ir.Value.const(constants.int(types.i32, behavior))
        ),
        moduleBuilder.metadata.str(name),
        moduleBuilder.metadata.value(
          ir.Value.const(constants.int(types.i32, value))
        )
      )
    val flags = List.newBuilder[ir.MetadataRef]
    if (!platform.targetsWindows) {
      flags += flag(ModFlagMin, "PIC Level", PIC_LEVEL)
      if (meta.config.buildTarget == BuildTarget.Application)
        flags += flag(ModFlagMax, "PIE Level", PIE_LEVEL)
    }
    if (generateDebugMetadata) {
      flags += flag(ModFlagMax, "Dwarf Version", DWARF_VERSION)
      flags += flag(ModFlagWarning, "Debug Info Version", DEBUG_INFO_VERSION)
    }
    val result = flags.result()
    if (result.nonEmpty)
      moduleBuilder.namedMetadata("llvm.module.flags", result: _*)
  }

  private def genPrelude(): Unit = {
    os.genPrelude()
    if (config.sourceLevelDebuggingConfig.generateLocalVariables) {
      moduleBuilder.place(dbgDeclare)
      moduleBuilder.place(dbgValue)
    }
  }

  private def genDeps(): Unit = deps.foreach { n =>
    val mn = mangled(n)
    if (!generated.contains(mn)) {
      moduleBuilder.place(globalId(n, mn))
      generated += mn
    }
  }

  private def genDefns(
      defns: Seq[nir.Defn]
  )(written: ir.GlobalId => Unit): Unit = {
    def onDefn(defn: nir.Defn): Unit = {
      val mn = mangled(defn.name)
      if (!generated.contains(mn)) {
        val id = genDefn(defn match {
          case defn: nir.Defn.Define => lowered(defn)
          case _                     => defn
        })
        definedGlobals += id.raw
        written(id)
        generated += mn
      }
    }

    defns.foreach {
      case defn: nir.Defn.Const => onDefn(defn)
      case _                    => ()
    }
    defns.foreach {
      case defn: nir.Defn.Var => onDefn(defn)
      case _                  => ()
    }
    defns.foreach {
      case defn: nir.Defn.Declare => onDefn(defn)
      case _                      => ()
    }
    defns.foreach {
      case defn: nir.Defn.Define => onDefn(defn)
      case _                     => ()
    }
  }

  /** The definition to generate code for: lowers it if `defns` are not. */
  protected def lowered(defn: nir.Defn.Define): nir.Defn.Define = defn

  protected final def touch(n: nir.Global.Member): Unit =
    deps += n

  private def isConstName(n: nir.Global.Member): Boolean = n.owner match {
    case nir.Global.Top("__const") => true
    case _                         => false
  }

  /** The type of the global, which it refers to as a dependency. */
  protected final def lookup(n: nir.Global.Member): nir.Type =
    if (isConstName(n)) constTypes(n)
    else {
      touch(n)
      env(n) match {
        case nir.Defn.Var(_, _, ty, _)        => ty
        case nir.Defn.Const(_, _, ty, _)      => ty
        case nir.Defn.Declare(_, _, sig)      => sig
        case nir.Defn.Define(_, _, sig, _, _) => sig
        case _                                => unreachable
      }
    }

  /** The global, created as a declaration when first referred to. */
  private def globalId(n: nir.Global.Member, mn: String): ir.GlobalId = {
    val known = moduleBuilder.find(mn)
    if (!known.isNone) known
    else
      declaration(n, mn) match {
        case v: ir.Global.Variable =>
          moduleBuilder.variable(v.name, v.valueType, v.isConstant, v.attrs)
        case f: ir.Global.Function =>
          moduleBuilder.function(f.name, f.valueType, f.attributeList, f.attrs)
        case _ => unreachable
      }
  }

  /** The global `n` refers to, a dependency unless a constant. */
  protected[llvm] final def globalRef(n: nir.Global.Member): ir.GlobalId =
    if (isConstName(n)) moduleBuilder.find(mangled(n))
    else {
      touch(n)
      globalId(n, mangled(n))
    }

  /** The declaration of `n`, also if defined. */
  private def declaration(n: nir.Global.Member, mn: String): ir.Global =
    env(n) match {
      case nir.Defn.Var(_, _, ty, _) =>
        variableDeclaration(n, mn, ty, isConst = false)
      case nir.Defn.Const(_, _, ty, _) =>
        variableDeclaration(n, mn, ty, isConst = true)
      case nir.Defn.Declare(attrs, _, sig) =>
        functionDeclaration(mn, attrs, sig)
      case nir.Defn.Define(attrs, _, sig, _, _) =>
        functionDeclaration(mn, attrs, sig)
      case _ => unreachable
    }

  private def variableDeclaration(
      n: nir.Global.Member,
      mn: String,
      ty: nir.Type,
      isConst: Boolean
  ): ir.Global.Variable = {
    def declare(valueType: ir.TypeId, attrs: ir.GlobalAttrs) =
      ir.Global.Variable(mn, valueType, isConst, ir.Value.None, attrs)
    n match {
      case ClassReference.BaseName =>
        // Other compilation units use only the address. Hidden: do not load
        // it from the global offset table.
        declare(types.i8, ir.GlobalAttrs(visibility = ir.Visibility.Hidden))
      case AllocationFastPath.CurrentMutatorThreadName
          if platform.isMultithreadingEnabled =>
        declare(
          types.ptr,
          ir.GlobalAttrs(threadLocal = ir.ThreadLocalMode.GeneralDynamic)
        )
      case _ =>
        declare(llvmType(ty), ir.GlobalAttrs.default)
    }
  }

  private def functionDeclaration(
      mn: String,
      attrs: nir.Attrs,
      sig: nir.Type.Function
  ): ir.Global.Function =
    ir.Global.Function(
      mn,
      functionType(sig),
      ir.CallingConv.C,
      functionAttrs(attrs, sig.ret, isDecl = true),
      ir.Value.None,
      ir.MetadataRef.None,
      ir.GlobalAttrs.default,
      null
    )

  private def functionAttrs(
      attrs: nir.Attrs,
      retty: nir.Type,
      isDecl: Boolean,
      noAddressSanitize: Boolean = false
  ): ir.AttributeListId = {
    val fn = mutable.ArrayBuffer.empty[ir.Attribute]
    def add(kind: ir.AttributeKind): Unit = fn += ir.Attribute.Enum(kind)
    val sanitized = meta.sanitizesAddress && !isDecl
    attrs.opt match {
      case nir.Attr.NoOpt =>
        add(ir.AttributeKind.OptimizeNone)
        add(ir.AttributeKind.NoInline)
      // Inlined into an instrumented caller, it would be instrumented there
      case _ if sanitized && noAddressSanitize =>
        add(ir.AttributeKind.NoInline)
      case _ =>
        attrs.inlineHint match {
          case nir.Attr.InlineHint   => add(ir.AttributeKind.InlineHint)
          case nir.Attr.NoInline     => add(ir.AttributeKind.NoInline)
          case nir.Attr.AlwaysInline => add(ir.AttributeKind.AlwaysInline)
          case _                     => ()
        }
    }
    if (!isDecl) fn ++= definitionAttrs(attrs.targetFeatures)
    if (sanitized && !noAddressSanitize)
      add(ir.AttributeKind.SanitizeAddress)
    moduleBuilder.attributes.list(
      fn = moduleBuilder.attributes.set(fn.toSeq: _*),
      ret = returnAttrs(retty)
    )
  }

  /** Attributes of every function definition: frame pointers (see
   *  Metadata.keepFramePointers) and target attributes.
   */
  private lazy val commonDefinitionAttrs: Seq[ir.Attribute] = {
    val framePointer =
      if (meta.keepFramePointers) Seq("frame-pointer" -> "non-leaf") else Nil
    (framePointer ++ meta.targetFunctionAttributes).map {
      case (k, v) => ir.Attribute.Str(k, v)
    }
  }

  /** Attributes of a definition with target features of its own, already
   *  resolved to names of LLVM, see build.TargetFeatures.
   */
  private def definitionAttrs(features: Seq[String]): Seq[ir.Attribute] =
    if (features.isEmpty) commonDefinitionAttrs
    else {
      val config = meta.buildConfig
      val ofWideRegisters =
        if (features.exists(_.startsWith("avx512")))
          config.wideRegistersFeatures
        else Nil
      // The attribute replaces the default
      val all = config.defaultTargetFeatures ++
        (features ++ ofWideRegisters).map("+" + _)
      commonDefinitionAttrs.filter {
        case ir.Attribute.Str(TargetFunctionAttributes.Features, _) => false
        case _                                                      => true
      } :+ ir.Attribute.Str(
        TargetFunctionAttributes.Features,
        all.mkString(",")
      )
    }

  /** `nonnull` and `dereferenceable` of a reference result. */
  private def returnAttrs(retty: nir.Type): ir.AttributeSetId = retty match {
    case refty: nir.Type.RefKind if refty != nir.Type.Unit =>
      referenceAttrs(refty)
    case _ => ir.AttributeSetId.Empty
  }

  private val referenceAttrSets = new ir.LongIntMap()

  /** The set of `nonnull` and `dereferenceable` attributes of a reference. */
  private def referenceAttrs(refty: nir.Type.RefKind): ir.AttributeSetId = {
    val nonnull = !refty.isNullable
    val size = dereferenceableSize(refty)
    val key = if (nonnull) size else -size - 1
    val known = referenceAttrSets.get(key)
    if (known >= 0) ir.AttributeSetId(known)
    else {
      val set =
        if (nonnull)
          moduleBuilder.attributes.set(
            ir.Attribute.Enum(ir.AttributeKind.NonNull),
            ir.Attribute.IntAttr(ir.AttributeKind.Dereferenceable, size)
          )
        else
          moduleBuilder.attributes.set(
            ir.Attribute.IntAttr(ir.AttributeKind.DereferenceableOrNull, size)
          )
      referenceAttrSets(key) = set.raw
      set
    }
  }

  /** The size of the object a reference refers to. */
  private[codegen] def dereferenceableSize(refty: nir.Type.RefKind): Long = {
    val known = dereferenceableSizes.get(refty.className)
    if (known != null) known.longValue()
    else {
      val size = meta.analysis.infos(refty.className) match {
        case info: linker.Trait => meta.layout(meta.analysis.ObjectClass).size
        case info: linker.Class => meta.layout(info).size
        case _                  => unreachable
      }
      dereferenceableSizes.put(refty.className, size)
      size
    }
  }
  private val dereferenceableSizes =
    new java.util.HashMap[nir.Global, java.lang.Long]()

  // The metadata of loads of references: `!{}`, and `!{i64 <size>}` by size
  private var nonNullNode = ir.MetadataRef.None
  private val dereferenceableNodes = new ir.LongIntMap()

  /* Type-based alias analysis. A field or an array element is accessed only
   * through its declared type, so accesses of a different kind, or of another
   * LLVM type, cannot alias it. Raw accesses get no tag: LLVM assumes
   * that they alias anything, as do the stores of the allocator.
   */
  private var tbaaRoot = ir.MetadataRef.None
  // By (kind, LLVM type)
  private val tbaaTags = new ir.LongIntMap()

  /** The `!tbaa` metadata of a load or store. */
  private def accessNodes(ty: nir.Type, access: nir.MemoryAccess): Unit = {
    val kind = access match {
      case nir.MemoryAccess.Raw          => return
      case nir.MemoryAccess.Field        => 0
      case nir.MemoryAccess.ArrayElement => 1
      case nir.MemoryAccess.ArrayLength  => 2
    }
    val llty = llvmType(ty)
    val key = (kind.toLong << 32) | (llty.raw & 0xffffffffL)
    val known = tbaaTags.get(key)
    val tag =
      if (known != ir.LongIntMap.Absent) ir.MetadataRef(known)
      else {
        val md = moduleBuilder.metadata
        if (tbaaRoot.isNone) tbaaRoot = md.tuple(md.str("Scala Native TBAA"))
        val name = TbaaKindNames(kind) + types.show(llty)
        val offset = md.value(ir.Value.const(constants.int(types.i64, 0)))
        val node = md.tuple(md.str(name), tbaaRoot, offset)
        val tag = md.tuple(node, node, offset)
        tbaaTags(key) = tag.raw
        tag
      }
    functionBuilder.attach(ir.MetadataKind.Tbaa, tag)
  }

  private var arrayLengthRange = ir.MetadataRef.None

  /** `!range` of a loaded array length: [0, Int.MaxValue]. */
  private def arrayLengthRangeNode(): Unit = {
    if (arrayLengthRange.isNone) {
      val md = moduleBuilder.metadata
      // A half-open wrapping range: [0, Int.MinValue)
      arrayLengthRange = md.tuple(
        md.value(ir.Value.const(constants.int(types.i32, 0))),
        md.value(ir.Value.const(constants.int(types.i32, Int.MinValue)))
      )
    }
    functionBuilder.attach(ir.MetadataKind.Range, arrayLengthRange)
  }

  private def loadedReferenceNodes(refty: nir.Type.RefKind): Unit = {
    val size = dereferenceableSize(refty)
    val nonnull = !refty.isNullable
    if (nonnull) {
      if (nonNullNode.isNone) nonNullNode = moduleBuilder.metadata.inlineTuple()
      functionBuilder.attach(ir.MetadataKind.NonNull, nonNullNode)
    }
    val known = dereferenceableNodes.get(size)
    val node =
      if (known != ir.LongIntMap.Absent) ir.MetadataRef(known)
      else {
        val node = moduleBuilder.metadata.inlineTuple(
          moduleBuilder.metadata.value(
            ir.Value.const(constants.int(types.i64, size))
          )
        )
        dereferenceableNodes(size) = node.raw
        node
      }
    functionBuilder.attach(
      if (nonnull) ir.MetadataKind.Dereferenceable
      else ir.MetadataKind.DereferenceableOrNull,
      node
    )
  }

  // Types

  private val typeCache = new java.util.HashMap[nir.Type, Integer]()

  protected[llvm] final def llvmType(ty: nir.Type): ir.TypeId = ty match {
    case nir.Type.Unit                                         => types.void
    case _: nir.Type.RefKind | nir.Type.Ptr | nir.Type.Nothing => types.ptr
    case nir.Type.Bool                                         => types.i1
    case i: nir.Type.FixedSizeI => types.int(i.width)
    case nir.Type.Size          => types.int(platform.sizeOfPtrBits)
    case nir.Type.Float         => types.float
    case nir.Type.Double        => types.double
    case _: nir.Type.ArrayValue | _: nir.Type.StructValue | _: nir.Type.Vector |
        _: nir.Type.Function =>
      val known = typeCache.get(ty)
      if (known != null) ir.TypeId(known.intValue())
      else {
        val t = ty match {
          case nir.Type.ArrayValue(elem, n) => types.array(n, llvmType(elem))
          case nir.Type.StructValue(tys)    =>
            types.struct(
              new ir.TypeIds(tys.map(llvmType(_).raw).toArray),
              false
            )
          case nir.Type.Vector(elem, n) => types.vector(n, llvmType(elem))
          case f: nir.Type.Function     => functionType(f)
          case _                        => unreachable
        }
        typeCache.put(ty, t.raw)
        t
      }
    case nir.Type.Vararg | nir.Type.Virtual | nir.Type.Var(_) =>
      unsupported(ty)
  }

  protected[llvm] final def functionType(ty: nir.Type.Function): ir.TypeId = {
    val nir.Type.Function(args, ret) = ty
    val varargs = args.contains(nir.Type.Vararg)
    val params = args.iterator
      .filter(_ != nir.Type.Vararg)
      .map(llvmType(_).raw)
      .toArray
    types.function(llvmType(ret), new ir.TypeIds(params), varargs)
  }

  // Constants

  private val constMap = mutable.Map.empty[ConstantKey, ir.GlobalId]
  private val constTypes = mutable.Map.empty[nir.Global.Member, nir.Type]
  // The values of the constants, by global: globals they refer to are
  // dependencies once they are written
  private val constValues = mutable.Map.empty[ir.GlobalId, nir.Val]
  // Entries of the string literal list, see stringLiteral
  private val literalListEntries = mutable.UnrolledBuffer.empty[ir.GlobalId]

  private def constFor(
      value: nir.Val,
      constant: Option[GlobalSections.Constant]
  ): ir.GlobalId = {
    val section = constant.map(_.section)
    val key = ConstantKey(value, section)
    constMap.get(key) match {
      case Some(known) => known
      case None        =>
        val id = constant.flatMap(_.literalSymbol) match {
          case Some(symbol) => stringLiteral(symbol, value)
          case None         => privateConst(value, section)
        }
        constMap(key) = id
        constValues(id) = value
        id
    }
  }

  private def privateConst(
      value: nir.Val,
      section: Option[GlobalSections.Section]
  ): ir.GlobalId = {
    val init = constValue(value)
    val idx = constMap.size
    val name = nir.Global
      .Member(nir.Global.Top("__const"), nir.Sig.Generated(idx.toString))
    constTypes(name) = value.ty
    val attrs = section match {
      // A literal's characters are immutable, but its object header
      // contains a mutable lock word. Do not allow LLVM to merge or
      // duplicate it.
      case Some(section) =>
        ir.GlobalAttrs(
          linkage = ir.Linkage.Private,
          section = section.llvmName(meta.buildConfig),
          align = ir.Alignment(platform.sizeOfPtr)
        )
      case None =>
        ir.GlobalAttrs(
          linkage = ir.Linkage.Private,
          unnamedAddr = ir.UnnamedAddr.Global
        )
    }
    moduleBuilder.variable(mangled(name), section.isEmpty, init, attrs)
  }

  /** Every module defines the literals it uses, merged by the linker into one
   *  instance per content. The list entry shares the literal's comdat.
   */
  private def stringLiteral(symbol: String, value: nir.Val): ir.GlobalId = {
    val init = constValue(value)
    val comdat =
      if (meta.buildConfig.targetsApple) ir.ComdatId.None
      else {
        val comdat = moduleBuilder.comdat(symbol)
        moduleBuilder.placeComdat(comdat)
        comdat
      }
    val id = moduleBuilder.variable(
      symbol,
      isConstant = false,
      init,
      ir.GlobalAttrs(
        linkage = ir.Linkage.LinkOnceODR,
        visibility = ir.Visibility.Hidden,
        section = GlobalSections.Strings.llvmName(meta.buildConfig),
        align = ir.Alignment(platform.sizeOfPtr),
        comdat = comdat
      )
    )
    if (meta.listsStringLiterals) {
      val list = GlobalSections.StringList
      val entry = moduleBuilder.variable(
        symbol + ".list",
        isConstant = false,
        ir.Value.global(id),
        ir.GlobalAttrs(
          linkage = ir.Linkage.Private,
          section = list.llvmName(meta.buildConfig),
          align = ir.Alignment(platform.sizeOfPtr),
          comdat = comdat
        )
      )
      literalListEntries += entry
    }
    id
  }

  /** A constant value: the constants it holds are globals of their own. */
  private def constValue(v: nir.Val): ir.Value = {
    val wasTouching = touching
    touching = false
    try value(v)
    finally touching = wasTouching
  }
  // Whether a reference to a global makes it a dependency: not in constants,
  // which do when they are written
  private var touching = true

  private def genConsts(): Unit = {
    constMap.toSeq
      .sortBy { case (_, id) => moduleBuilder.global(id).name }
      .foreach {
        case (_, id) =>
          touchGlobals(constValues(id))
          moduleBuilder.place(id)
      }
    literalListEntries.foreach(moduleBuilder.place)
  }

  private def touchGlobals(v: nir.Val): Unit = v match {
    case nir.Val.Global(n: nir.Global.Member, _) if !isConstName(n) =>
      touch(n)
    case nir.Val.StructValue(vs)   => touchAllGlobals(vs)
    case nir.Val.ArrayValue(_, vs) => touchAllGlobals(vs)
    case nir.Val.Const(_)          => ()
    case _                         => ()
  }

  private def touchAllGlobals(vs: Seq[nir.Val]): Unit = {
    val it = vs.iterator
    while (it.hasNext) touchGlobals(it.next())
  }

  // Values

  /** The values as operands, unboxed. */
  private def values(vs: Seq[nir.Val]): ir.Values = {
    val bits = new Array[Int](vs.size)
    val it = vs.iterator
    var i = 0
    while (it.hasNext) { bits(i) = value(it.next()).bits; i += 1 }
    new ir.Values(bits)
  }

  /** The value as an operand. */
  protected[llvm] final def value(v: nir.Val): ir.Value = v match {
    case nir.Val.Local(local, ty) =>
      val copied = copies.getOrNull(local.id)
      if (copied != null) value(copied)
      else {
        // The type only for a new local
        val known = localIds.get(local.id)
        ir.Value.local(
          if (known >= 0) ir.LocalId(known) else localOf(local, llvmType(ty))
        )
      }
    case nir.Val.True     => ir.Value.const(constants.bool(true))
    case nir.Val.False    => ir.Value.const(constants.bool(false))
    case nir.Val.Null     => ir.Value.const(constants.nullOf(types.ptr))
    case nir.Val.Zero(ty) => ir.Value.const(constants.zero(llvmType(ty)))
    case nir.Val.Byte(v)  => ir.Value.const(constants.int(types.i8, v))
    case nir.Val.Size(v)  =>
      if (platform.is32Bit && v.toInt != v)
        unsupported("Emitting size values that exceed the platform bounds")
      ir.Value.const(constants.int(types.int(platform.sizeOfPtrBits), v))
    case nir.Val.Char(v)  => ir.Value.const(constants.int(types.i16, v.toShort))
    case nir.Val.Short(v) => ir.Value.const(constants.int(types.i16, v))
    case nir.Val.Int(v)   => ir.Value.const(constants.int(types.i32, v))
    case nir.Val.Long(v)  => ir.Value.const(constants.int(types.i64, v))
    case v: nir.Val.Int128 =>
      ir.Value.const(constants.wideInt(types.i128, Array(v.lo, v.hi)))
    case nir.Val.Float(v)        => ir.Value.const(constants.float(v))
    case nir.Val.Double(v)       => ir.Value.const(constants.double(v))
    case nir.Val.StructValue(vs) =>
      ir.Value.const(moduleBuilder.aggregate(llvmType(v.ty), values(vs)))
    case nir.Val.ArrayValue(_, vs) =>
      ir.Value.const(moduleBuilder.aggregate(llvmType(v.ty), values(vs)))
    case nir.Val.VectorValue(_, vs) =>
      ir.Value.const(moduleBuilder.aggregate(llvmType(v.ty), values(vs)))
    case nir.Val.ByteString(bytes) =>
      val data = java.util.Arrays.copyOf(bytes, bytes.length + 1)
      ir.Value.const(constants.data(types.array(data.length, types.i8), data))
    case nir.Val.Const(value) =>
      ir.Value.global(constFor(value, meta.globalSections.forConstant(value)))
    case nir.Val.Global(n: nir.Global.Member, _) =>
      if (touching) lookup(n)
      ir.Value.global(
        if (isConstName(n)) moduleBuilder.find(mangled(n))
        else globalId(n, mangled(n))
      )
    case nir.Val.Unit | _: nir.Val.Global | _: nir.Val.String |
        _: nir.Val.Virtual | _: nir.Val.ClassOf =>
      unsupported(v)
  }

  /** The value as an operand of type `ty`. A constant takes the type: NIR may
   *  give a literal another type than the other operands, which text hid, as it
   *  writes some operands without their type.
   */
  protected[llvm] final def valueAs(v: nir.Val, ty: ir.TypeId): ir.Value = {
    val r = value(v)
    if (!r.isConst || constants.typeOf(r.const) == ty) r
    else
      constants(r.const) match {
        case ir.Constant.Int(_, x) if types.isInteger(ty) =>
          // Sign-extended, as the text was read
          ir.Value.const(constants.wideInt(ty, Array(x)))
        case _: ir.Constant.ZeroInitializer =>
          ir.Value.const(constants.zero(ty))
        case ir.Constant.FloatingPoint(from, bits)
            if ty == types.double && from == types.float =>
          ir.Value.const(
            constants.double(
              java.lang.Float.intBitsToFloat(bits.toInt).toDouble
            )
          )
        case _ => r
      }
  }

  /** The local of the function being generated, `%_<id>`. */
  protected[llvm] final def localOf(
      local: nir.Local,
      ty: ir.TypeId
  ): ir.LocalId = {
    val known = localIds.get(local.id)
    if (known >= 0) ir.LocalId(known)
    else {
      val id = functionBuilder.newLocal(ty, nirName(local.id))
      localIds(local.id) = id.raw
      id
    }
  }

  /** A local of the function being generated named by the next fresh id. */
  protected[llvm] final def freshLocal(ty: ir.TypeId): ir.LocalId =
    localOf(fresh(), ty)

  private final val MaxSplitSuffixes = 256
  private val splitSuffixes = new ir.IntBuf(8)
  private def splitSuffix(split: Int): Int = {
    while (splitSuffixes.size <= split)
      splitSuffixes += moduleBuilder.names.intern("." + splitSuffixes.size)
    splitSuffixes(split)
  }

  /** Part `split` of a block, `%_<id>.<split>`: after an `invoke` a block goes
   *  on in the next.
   */
  private def blockOf(id: nir.Local, split: Int): ir.BlockId = {
    require(split < (1 << 20))
    val key = (id.id << 20) | split
    val known = blockIds.get(key)
    if (known >= 0) ir.BlockId(known)
    else {
      // The parts of a module are few: names of rare high splits are whole
      val name =
        if (split < MaxSplitSuffixes)
          ir.Name(nirNamePrefix, id.id, splitSuffix(split))
        else moduleBuilder.names.whole(s"_${id.id}.$split")
      val b = functionBuilder.newBlock(name)
      blockIds(key) = b.raw
      b
    }
  }

  private def block(
      map: ir.LongIntMap,
      id: nir.Local,
      suffix: String
  ): ir.BlockId = {
    val known = map.get(id.id)
    if (known >= 0) ir.BlockId(known)
    else {
      val b =
        functionBuilder.newBlock(nirName(id.id, suffix))
      map(id.id) = b.raw
      b
    }
  }

  /** The landing pad of the exception `exc`, `%_<exc>.landingpad`. */
  protected[llvm] final def landingPadOf(exc: nir.Local): ir.BlockId =
    block(landingPads, exc, ".landingpad")

  /** Where the landing pad of `exc` goes on, `%_<exc>.landingpad.succ`. */
  protected[llvm] final def landingPadSuccOf(exc: nir.Local): ir.BlockId =
    block(landingPadSuccs, exc, ".landingpad.succ")

  /** The unwind header carried with a value, see [[CleanupLandingPads]]. */
  protected[llvm] final def unwindHeaderOf(local: nir.Local): ir.LocalId = {
    val known = unwindHeaders.get(local.id)
    if (known >= 0) ir.LocalId(known)
    else {
      val id = functionBuilder.newLocal(
        types.ptr,
        nirName(local.id, ".ehobj")
      )
      unwindHeaders(local.id) = id.raw
      id
    }
  }

  private[codegen] def hasCleanupPads: Boolean = cleanupPads.nonEmpty

  /** Entry-block slot identifying the frame of the cleanup landing pads. */
  protected[llvm] final def cleanupFrameLocal: ir.LocalId = {
    if (cleanupFrame.isNone)
      cleanupFrame = functionBuilder.newLocal(
        types.ptr,
        moduleBuilder.names.name("_cleanup.frame")
      )
    cleanupFrame
  }

  private def unwindHeaderOfValue(v: nir.Val): Option[ir.LocalId] = v match {
    case nir.Val.Local(id, _) if copies.contains(id.id) =>
      unwindHeaderOfValue(copies(id.id))
    case nir.Val.Local(id, _) if cleanupPads.contains(id) =>
      Some(unwindHeaderOf(id))
    case _ => None
  }

  // Definitions

  private def genDefn(defn: nir.Defn): ir.GlobalId = defn match {
    case nir.Defn.Var(attrs, name, ty, rhs) =>
      genGlobalDefn(attrs, name, isConst = false, ty, rhs)
    case nir.Defn.Const(attrs, name, ty, rhs) =>
      genGlobalDefn(attrs, name, isConst = true, ty, rhs)
    case nir.Defn.Declare(attrs, name, sig) =>
      genFunctionDefn(defn, Seq.empty, nir.Fresh(), DebugInfo.empty)
    case nir.Defn.Define(attrs, name, sig, insts, debugInfo) =>
      genFunctionDefn(defn, insts, nir.Fresh(insts), debugInfo)
    case defn =>
      unsupported(defn)
  }

  private[codegen] def genGlobalDefn(
      attrs: nir.Attrs,
      name: nir.Global.Member,
      isConst: Boolean,
      ty: nir.Type,
      rhs: nir.Val
  ): ir.GlobalId = {
    val mn = mangled(name)
    val id = {
      val known = moduleBuilder.find(mn)
      if (!known.isNone) known
      else moduleBuilder.variable(mn, llvmType(ty), isConst)
    }
    if (attrs.isExtern)
      moduleBuilder.redeclare(id, variableDeclaration(name, mn, ty, isConst))
    else
      meta.classBase.offsetOf(name) match {
        case Some(classBaseOffset) =>
          // The RTTI is in the class base. The name is an alias of its position
          // there. The class base must be in this module.
          val offset = ir.Value.const(
            moduleBuilder.constants.int(types.i64, classBaseOffset)
          )
          val base = ir.Value.global(globalRef(ClassReference.BaseName))
          moduleBuilder.defineAlias(
            id,
            llvmType(ty),
            ir.Value.const(
              moduleBuilder.gepExpr(types.i8, base, ir.Values(offset))
            ),
            ir.GlobalAttrs(visibility = ir.Visibility.Hidden)
          )
        case None =>
          val section = meta.globalSections.forGlobal(name)
          // Of the type of the value, which may not be the declared one
          val init = value(rhs)
          val sectionAlign = storageAlignment(rhs.ty)
          val globalAttrs = section match {
            case Some(section) if section.anonymous =>
              ir.GlobalAttrs(
                linkage = ir.Linkage.Private,
                section = section.llvmName(meta.buildConfig),
                align = sectionAlign
              )
            case Some(section) =>
              ir.GlobalAttrs(
                visibility = ir.Visibility.Hidden,
                section = section.llvmName(meta.buildConfig),
                align = sectionAlign
              )
            case None =>
              ir.GlobalAttrs(visibility = ir.Visibility.Hidden)
          }
          moduleBuilder.redeclare(
            id,
            ir.Global.Variable(
              mn,
              moduleBuilder.typeOfConstant(init),
              isConst,
              ir.Value.None,
              globalAttrs
            )
          )
          moduleBuilder.setInitializer(id, init)
          section.foreach { section =>
            if (section.used) usedGlobals += name
          }
      }
    id
  }

  private val usedGlobals = mutable.UnrolledBuffer.empty[nir.Global]

  private def genUsedGlobals(): Unit =
    if (usedGlobals.nonEmpty || literalListEntries.nonEmpty) {
      val elems = (usedGlobals.iterator.map {
        case name: nir.Global.Member =>
          value(nir.Val.Global(name, nir.Type.Ptr)).bits
        case other => unsupported(other)
      } ++ literalListEntries.iterator.map(ir.Value.global(_).bits)).toArray
      val ty = types.array(elems.length, types.ptr)
      val id = moduleBuilder.variable(
        "llvm.used",
        isConstant = false,
        ir.Value.const(moduleBuilder.aggregate(ty, new ir.Values(elems))),
        ir.GlobalAttrs(
          linkage = ir.Linkage.Appending,
          section = "llvm.metadata"
        )
      )
      moduleBuilder.place(id)
    }

  /** Reports a C function that takes or returns vectors by value in a different
   *  way than LLVM. C compilers pass the ones larger than 128 bits in memory,
   *  except for x86-64 with registers of that size.
   */
  private def checkVectorsInC(mn: String, sig: nir.Type.Function): Unit =
    VectorPassing
      .vectorsOf(sig)
      .map(vec => MemoryLayout.sizeOf(vec))
      .find { size =>
        size > 16 &&
        !(meta.buildConfig.targetsX86_64 && size <= platform.commonVectorSize)
      }
      .foreach { size =>
        throw new BuildException(
          s"C function $mn can't take or return vectors of ${size * 8} bits: " +
            "C compilers for this target pass them in a different way, use pointers instead"
        )
      }

  /** The first call that passes vectors in a way that depends on features of
   *  the caller.
   */
  private def findCallPassingVectors(
      insts: Seq[nir.Inst]
  ): Option[(nir.Op.Call, nir.SourcePosition)] =
    insts.collectFirst {
      case inst @ nir.Inst.Let(_, call: nir.Op.Call, _)
          if VectorPassing.dependsOnFeatures(call) =>
        (call, inst.pos)
    }

  /** Reports a method with target features of its own that would pass vectors
   *  differently than the methods it calls or is called by.
   */
  private def checkVectorsInSignatures(
      defn: nir.Defn,
      sig: nir.Type.Function,
      callPassingVectors: Option[(nir.Op.Call, nir.SourcePosition)]
  ): Unit = {
    def reject(problem: String) = throw new BuildException(
      s"Method ${defn.name.show} uses target features " +
        defn.attrs.targetFeatures.mkString(", ") +
        s", so it can't $problem: the target architecture passes them differently depending on the enabled features"
    )
    if (VectorPassing.dependsOnFeatures(sig)) reject("take or return vectors")
    callPassingVectors.foreach {
      case (call, pos) =>
        val callee = call.ptr match {
          case nir.Val.Global(callee, _) => callee.show
          case _                         => "a method"
        }
        reject(s"call $callee that takes or returns vectors, at ${pos.show}")
    }
  }

  private[codegen] def genFunctionDefn(
      defn: nir.Defn,
      insts: Seq[nir.Inst],
      fresh: nir.Fresh,
      debugInfo: DebugInfo
  ): ir.GlobalId = {
    import defn.name

    val sig @ nir.Type.Function(argtys, retty) = defn match {
      case defn: nir.Defn.Declare => defn.ty
      case defn: nir.Defn.Define  => defn.ty
      case _                      => unreachable
    }

    val isDecl = insts.isEmpty
    val mn = mangled(name)
    val callPassingVectors =
      if (meta.usesTargetFeatures) findCallPassingVectors(insts)
      else None
    if (defn.attrs.targetFeatures.nonEmpty)
      checkVectorsInSignatures(defn, sig, callPassingVectors)
    if (hasCName(name) && !mn.startsWith("llvm.")) checkVectorsInC(mn, sig)
    // LLVM may inline it into a method with features, which would then make
    // the call
    val attrs =
      if (callPassingVectors.isEmpty) defn.attrs
      else defn.attrs.withInlineHint(nir.Attr.NoInline)
    val id = globalId(name.asInstanceOf[nir.Global.Member], mn)
    val dllStorage =
      // Generate export modifier only for extern (C-ABI compliant) signatures
      if (targetsWindows && !isDecl && attrs.isExtern) {
        val nir.Global.Member(_, sig) = name: @unchecked
        if (sig.isExtern) ir.DLLStorageClass.Export
        else ir.DLLStorageClass.Default
      } else ir.DLLStorageClass.Default
    moduleBuilder.redeclare(
      id,
      ir.Global.Function(
        mn,
        functionType(sig),
        ir.CallingConv.C,
        functionAttrs(
          attrs,
          retty,
          isDecl,
          noAddressSanitize =
            // Reads the class list section as raw words, its redzones included
            name == nir.Rt.LinkedClassesFind ||
              (meta.sanitizesRelocatedFrames && StackMemoryEscapes(insts))
        ),
        // Only with landing pads, or the unwinder calls it in every frame
        defn match {
          case defn: nir.Defn.Define if defn.hasUnwind => os.personality
          case _                                       => ir.Value.None
        },
        ir.MetadataRef.None,
        ir.GlobalAttrs(
          visibility =
            if (!isDecl && isHidden(name)) ir.Visibility.Hidden
            else ir.Visibility.Default,
          dllStorage = dllStorage
        ),
        null
      )
    )

    defn match {
      case _: nir.Defn.Declare   => ()
      case defn: nir.Defn.Define =>
        val nir.Inst.Label(_, params) = insts.head: @unchecked
        functionBuilder = moduleBuilder.define(
          id,
          paramNames(params)
        )
        this.fresh = fresh
        this.debugInfo = debugInfo
        defnScopes = new DefnScopes(defn)
        val it = insts.iterator
        while (it.hasNext) it.next() match {
          case nir.Inst.Let(n, nir.Op.Copy(v), _) => copies(n.id) = v
          case _                                  => ()
        }
        collectLocalVariables(insts, debugInfo)
        usesGCYieldTrap = useGCYieldPointTraps && pollsYieldPointTrap(insts)
        implicit val cfg: CFG = CFG(insts)
        if (os.supportsCleanupLandingPads) cleanupPads = CleanupLandingPads(cfg)
        val subprogram =
          if (generateLocalVariables && generateDebugMetadata)
            defnScopes.reserveSubprogram()
          else ir.MetadataRef.None
        try {
          cfg.all.foreach(genBlock)
          cfg.all.foreach(genBlockLandingPads)
        } catch {
          case e: IllegalArgumentException =>
            throw new IllegalStateException(
              s"Invalid LLVM IR generated for ${name.show}" +
                Option(currentInst).fold("")(inst => s" at ${inst.show}"),
              e
            )
        }
        if (subprogram.isDefined) defnScopes.getDISubprogramScope
        defnScopes.retainLocalVariables()
        functionBuilder.finish(subprogram)

        functionBuilder = null
        defnScopes = null
        this.debugInfo = DebugInfo.empty
        copies.clear()
        clearLocalVariables()
        cleanupPads = CleanupLandingPads.empty
        usesGCYieldTrap = false
        gcYieldTrap = ir.LocalId.None
        cleanupFrame = ir.LocalId.None
        localIds.clear()
        blockIds.clear()
        landingPads.clear()
        landingPadSuccs.clear()
        unwindHeaders.clear()
        os.clearFunction()
      case _ => unreachable
    }
    id
  }

  private def genBlock(block: Block)(implicit cfg: CFG): Unit = {
    val Block(name, params, insts, isEntry) = block
    currentBlockName = name
    currentBlockSplit = 0
    currentScopeId = nir.ScopeId.TopLevel

    functionBuilder.startBlock(blockOf(name, 0))
    os.genBlockAlloca(block)
    if (isEntry) {
      genSpillSlots()
      genGCYieldTrapLoad()
    }
    genBlockPrologue(block)
    val it = insts.iterator
    while (it.hasNext) genInst(it.next())
  }

  private def pollsYieldPointTrap(insts: Seq[nir.Inst]): Boolean =
    insts.exists {
      case nir.Inst.Let(
            _,
            nir.Op.Call(_, Lower.GCYield | Lower.StackOverflowPoll, _),
            _
          ) =>
        true
      case _ => false
    }

  /* The trap pointer never changes after GC init. LLVM would not hoist a load
   * of it across the polls (volatile or asm), so it is loaded once per function.
   */
  private def genGCYieldTrapLoad(): Unit =
    if (usesGCYieldTrap) {
      val trap = ir.Value.global(globalRef(Lower.GCYieldPointTrapName))
      gcYieldTrap = functionBuilder.newLocal(
        types.ptr,
        moduleBuilder.names.name("gc.yieldpoint.trap")
      )
      functionBuilder.load(types.ptr, trap, gcYieldTrap)
    }

  private def genBlockPrologue(block: Block): Unit = {
    val params = block.params
    if (!block.isEntry) {
      var n = 0
      val it = params.iterator
      while (it.hasNext) {
        it.next() match {
          case nir.Val.Local(_, nir.Type.Unit) => () // skip
          case nir.Val.Local(id, ty)           =>
            val edges = block.inEdges
            val from = new Array[Int](edges.size)
            var i = 0
            while (i < edges.size) {
              from(i) = predecessor(edges(i)).raw
              i += 1
            }
            val t = llvmType(ty)
            val values = new Array[Int](edges.size)
            i = 0
            while (i < edges.size) {
              values(i) =
                valueAs(CleanupLandingPads.labelArgs(edges(i).next)(n), t).bits
              i += 1
            }
            functionBuilder.phi(
              t,
              new ir.Values(values),
              new ir.BlockIds(from),
              localOf(id, t)
            )
            if (cleanupPads.contains(id)) {
              val headers = new Array[Int](edges.size)
              i = 0
              while (i < edges.size) {
                headers(i) = unwindHeaderOfValue(
                  CleanupLandingPads.labelArgs(edges(i).next)(n)
                )
                  .fold(ir.Value.const(constants.nullOf(types.ptr)))(
                    ir.Value.local
                  )
                  .bits
                i += 1
              }
              functionBuilder.phi(
                types.ptr,
                new ir.Values(headers),
                new ir.BlockIds(from),
                unwindHeaderOf(id)
              )
            }
        }
        n += 1
      }
    }
    if (generateLocalVariables) {
      lazy val scopeId =
        if (block.isEntry) nir.ScopeId.TopLevel
        else
          block.insts
            .collectFirst { case let: nir.Inst.Let => let.scopeId }
            .getOrElse(nir.ScopeId.TopLevel)
      var idx = 0
      val it = params.iterator
      while (it.hasNext) {
        val nir.Val.Local(id, ty) = it.next(): @unchecked
        // arg should be non-zero value
        val argIdx = if (block.isEntry) Some(idx + 1) else None
        dbgLocalValue(id, ty, argIdx)(
          srcPosition = block.pos,
          scopeId = scopeId
        )
        idx += 1
      }
    }
  }

  /** The block an edge comes from, as named in phis. */
  private def predecessor(edge: nir.ControlFlow.Edge): ir.BlockId =
    edge.next match {
      case nir.Next.Unwind(nir.Val.Local(exc, _), _) =>
        landingPadSuccOf(exc)
      case _: nir.Next.Label | nir.Next.Case(_, _: nir.Next.Label) =>
        blockOf(edge.from.id, edge.from.splitCount)
      case _ => unreachable
    }

  private def genBlockLandingPads(block: Block): Unit = {
    val it = block.insts.iterator
    while (it.hasNext) it.next() match {
      case inst @ nir.Inst.Let(_, _, unwind: nir.Next.Unwind) =>
        val nir.Next.Unwind(nir.Val.Local(exc, _), _) = unwind: @unchecked
        if (cleanupPads.contains(exc))
          os.genCleanupLandingPad(unwind, inst.pos, inst.scopeId)
        else os.genLandingPad(unwind, inst.pos, inst.scopeId)
      case _ => ()
    }
  }

  private[codegen] def mangled(g: nir.Global): String = g match {
    case nir.Global.None =>
      unsupported(g)
    case nir.Global.Member(_, sig) if hasCName(g) =>
      val nir.Sig.Extern(id) = sig.unmangled: @unchecked
      id
    case _ =>
      "_S" + g.mangle
  }

  /** Named by its C name instead of a mangled `_S` one */
  private[codegen] def hasCName(g: nir.Global): Boolean = g match {
    case nir.Global.Member(_, sig) => sig.isExtern && !isExternRedirect(g)
    case _                         => false
  }

  /** Defined with hidden visibility, see Config.hidesMangledSymbols */
  private[codegen] def isHidden(g: nir.Global): Boolean =
    meta.buildConfig.hidesMangledSymbols && !hasCName(g)

  private def isExternRedirect(g: nir.Global): Boolean =
    env.get(g).exists(_.isExternRedirect)

  // Lexical scope of the last instruction generated in the current block:
  // control-flow instructions do not carry one of their own.
  private var currentScopeId: nir.ScopeId = nir.ScopeId.TopLevel

  /** Source position of an instruction that is not a call. A call always has
   *  one, for stack traces; the others only serve a debugger, which can then
   *  stop at and step through every line, so they come with the metadata of
   *  local variables.
   */
  private def genDbgLine(pos: nir.SourcePosition, scopeId: nir.ScopeId): Unit =
    if (generateLocalVariables && pos.isDefined) dbgLocation(pos, scopeId)

  /** The block `next` branches to. */
  protected[llvm] final def target(next: nir.Next): ir.BlockId = next match {
    case nir.Next.Case(_, next)                    => blockOf(next.id, 0)
    case nir.Next.Unwind(nir.Val.Local(exc, _), _) =>
      landingPadOf(exc)
    case next => blockOf(next.id, 0)
  }

  // The instruction being generated, for messages
  private var currentInst: nir.Inst = _

  private def genInst(inst: nir.Inst): Unit = {
    currentInst = inst
    genInstruction(inst)
  }

  private def genInstruction(inst: nir.Inst): Unit = inst match {
    case inst: nir.Inst.Let =>
      currentScopeId = inst.scopeId
      genLet(inst)

    case nir.Inst.Unreachable(unwind) =>
      assert(unwind eq nir.Next.None)
      functionBuilder.unreachable()

    case nir.Inst.Ret(v) =>
      v match {
        case nir.Val.Unit => functionBuilder.retVoid()
        case _            => functionBuilder.ret(value(v))
      }
      genDbgLine(inst.pos, currentScopeId)

    case nir.Inst.Jump(next) =>
      functionBuilder.br(target(next))
      genDbgLine(inst.pos, currentScopeId)

    // LLVM Phis can not express two different if branches pointing at the
    // same target basic block. In those cases we replace branching with
    // select instruction.
    case nir.Inst.If(
          cond,
          thenNext @ nir.Next.Label(thenId, thenArgs),
          elseNext @ nir.Next.Label(elseId, elseArgs)
        ) if thenId == elseId =>
      if (thenArgs == elseArgs) {
        genInst(nir.Inst.Jump(thenNext)(inst.pos))
      } else {
        val args = thenArgs.zip(elseArgs).map {
          case (thenV, elseV) =>
            val id = fresh()
            val t = llvmType(thenV.ty)
            val c = value(cond)
            val tv = value(thenV)
            val ev = value(elseV)
            functionBuilder.select(c, tv, ev, localOf(id, t))
            nir.Val.Local(id, thenV.ty)
        }
        genInst(nir.Inst.Jump(nir.Next.Label(thenId, args))(inst.pos))
      }

    case nir.Inst.If(cond, thenp, elsep) =>
      functionBuilder.condBr(value(cond), target(thenp), target(elsep))
      genDbgLine(inst.pos, currentScopeId)

    case nir.Inst.Switch(scrut, default, cases) =>
      val c = value(scrut)
      val d = target(default)
      val values = new Array[Int](cases.size)
      val targets = new Array[Int](cases.size)
      val it = cases.iterator
      var i = 0
      while (it.hasNext) {
        it.next() match {
          case nir.Next.Case(v, next) =>
            values(i) = value(v).bits
            targets(i) = target(next).raw
          case next => unsupported(next)
        }
        i += 1
      }
      functionBuilder.switch(
        c,
        d,
        new ir.Values(values),
        new ir.BlockIds(targets)
      )
      genDbgLine(inst.pos, currentScopeId)

    case cf =>
      unsupported(cf)
  }

  private def isVoid(ty: nir.Type): Boolean =
    ty == nir.Type.Unit || ty == nir.Type.Nothing

  private def genLet(inst: nir.Inst.Let): Unit = {
    val op = inst.op
    val id = inst.id
    val unwind = inst.unwind
    val ty = inst.op.resty

    def result(): ir.LocalId =
      if (isVoid(ty)) ir.LocalId.None else localOf(id, llvmType(ty))

    // A throw of an exception received by a cleanup landing pad
    val rethrowHeader =
      if (cleanupPads.isEmpty || (unwind ne nir.Next.None)) None
      else
        op match {
          case call @ nir.Op.Call(_, _, Seq(exc))
              if CleanupLandingPads.isThrow(call) =>
            unwindHeaderOfValue(exc)
          case _ => None
        }

    op match {
      case _: nir.Op.Copy =>
        dbgLocalCopy(id, ty)(inst.pos, inst.scopeId)

      case nir.Op.Call(_, _, Seq(exc)) if rethrowHeader.isDefined =>
        functionBuilder.call(
          os.cleanupRethrow,
          ir.Values(
            value(exc),
            ir.Value.local(rethrowHeader.get),
            ir.Value.local(cleanupFrameLocal)
          )
        )
        dbgLocation(inst.pos, inst.scopeId)

      case call: nir.Op.Call =>
        /* When a call points to an extern method with same mangled Sig as some already defined call
         * in another extern object we need to manually enforce getting into second case of `genCall`
         * (when lookup(pointee) != call.ty). By replacing `call.ptr` with the ptr of that already
         * defined call so we can enforce creating call bitcasts to the correct types.
         * Because of the deduplication in `genDeps` and since mangling Sig.Extern is not based
         * on function types, each extern method in deps is generated only once in IR file.
         * In this case LLVM linking would otherwise result in call arguments type mismatch.
         */
        val callDef = call.ptr match {
          case nir.Val.Global(m @ nir.Global.Member(_, sig), valty)
              if sig.isExtern && !isExternRedirect(m) =>
            val glob = externSigMembers.getOrElseUpdate(sig, m)
            if (glob == m) call
            else call.copy(ptr = nir.Val.Global(glob, valty))
          case _ => call
        }
        genCall(result, callDef, unwind, inst.pos, inst.scopeId)
        dbgLocalValue(id, ty)(inst.pos, inst.scopeId)

      case nir.Op.Load(ty, ptr, memoryOrder, access, alignment) =>
        val atomicOrdering = this.atomicOrdering(memoryOrder)
        val isAtomic = atomicOrdering != ir.AtomicOrdering.NotAtomic
        val t = llvmType(ty)
        val p = value(ptr)
        functionBuilder.load(
          t,
          p,
          result(),
          align = accessAlignment(ty, alignment),
          ordering = atomicOrdering
        )
        accessNodes(ty, access)
        if (access == nir.MemoryAccess.ArrayLength) arrayLengthRangeNode()
        if (!isAtomic) ty match {
          case refty: nir.Type.RefKind => loadedReferenceNodes(refty)
          case _                       => ()
        }
        genDbgLine(inst.pos, inst.scopeId)
        dbgLocalValue(id, ty)(inst.pos, inst.scopeId)

      case nir.Op.Store(ty, ptr, v, memoryOrder, access, alignment) =>
        val sv = value(v)
        val p = value(ptr)
        functionBuilder.store(
          sv,
          p,
          align = accessAlignment(ty, alignment),
          ordering = atomicOrdering(memoryOrder)
        )
        accessNodes(ty, access)
        genDbgLine(inst.pos, inst.scopeId)

      case nir.Op.Elem(ty, ptr, indexes) =>
        val src = llvmType(ty)
        val base = value(ptr)
        functionBuilder.gep(src, base, values(indexes), result())
        dbgLocalValue(id, nir.Type.Ptr)(inst.pos, inst.scopeId)

      case nir.Op.Stackalloc(ty, n) =>
        val t = llvmType(ty)
        functionBuilder.alloca(
          t,
          result(),
          count = value(n),
          align = storageAlignment(ty)
        )
        dbgLocalVariable(inst.id, ty)(inst.pos, inst.scopeId)

      case _ =>
        genOp(op, result())
        genDbgLine(inst.pos, inst.scopeId)
        dbgLocalValue(id, ty)(inst.pos, inst.scopeId)
    }
  }

  // The attribute sets of the parameters of a call, reused
  private var paramAttrs = new Array[Int](16)

  private lazy val gcPollType =
    types.function(types.void, ir.TypeIds(types.ptr), varargs = false)
  /* A load from the trap pointer. The runtime steps over a faulting
   * stack-overflow poll, so its encoding is fixed: SafepointPollTrampoline.c
   * matches it. One that may throw gets, inlined into a try, its landing pad,
   * which LLVM lets use any register the asm keeps. Thrown at, it clobbers the
   * exception registers, which the unwinder sets, the registers it jumps to
   * the landing pad through (lr, rcx) or does not restore (x17), and the
   * FP/SIMD registers, on x86_64 with the AVX-512 ones (xmm16-31, k0-7) that
   * a native CPU, as zig cc targets by default, has. throwAtPoll saves the
   * other caller-saved ones.
   * Clobbering lr also keeps the prologue before the poll, as Apple targets
   * need: the compact unwind info of a function describes its frame after the
   * prologue, while shrink-wrapping would leave a poll on a path before it.
   * On x86_64 they get the same from r15, a callee-saved register LLVM never
   * reserves. Not from rbp: as the frame pointer, LLVM saves it around the
   * poll instead, which leaves the landing pad 16 bytes off its frame.
   */
  private def pollAsm(canThrow: Boolean): ir.Value = {
    val aarch64 = meta.buildConfig.targetsAarch64
    val (asm, reg) =
      if (aarch64) ("ldr x16, [$0]", "x16")
      else ("movq $0, %r11\n\tmovq (%r11), %r11", "r11")
    val framed =
      if (canThrow && !aarch64 && meta.buildConfig.targetsApple) Seq("r15")
      else Nil
    val thrown =
      if (!canThrow) Nil
      else if (aarch64)
        Seq("x0", "x1", "x17", "lr") ++ ((0 to 7) ++ (16 to 31)).map("q" + _)
      else
        Seq("rax", "rdx", "rcx") ++ (0 to 31).map("xmm" + _) ++
          (0 to 7).map("k" + _)
    val clobbers =
      (reg +: (thrown ++ framed)).map(r => s"~{$r}").mkString(",")
    ir.Value.const(
      constants.inlineAsm(
        gcPollType,
        asm,
        s"r,$clobbers",
        sideEffect = true,
        canThrow = canThrow
      )
    )
  }
  private lazy val gcPollAsm = pollAsm(canThrow = false)
  private lazy val stackOverflowPollAsm = pollAsm(canThrow = true)

  // Lets LLVM keep loads across a poll, which reads only the trap page.
  // Safe as the collectors don't move objects. Not `memory(read)`: LLVM
  // deletes such an asm call in optnone functions.
  private def pollAttrs(canThrow: Boolean): ir.AttributeListId =
    if (meta.config.emitTextualIR) ir.AttributeListId.Empty
    else {
      val attrs = moduleBuilder.attributes
      val memory = ir.Attribute.Enum(ir.AttributeKind.InaccessibleMemOnly)
      val noUnwind = ir.Attribute.Enum(ir.AttributeKind.NoUnwind)
      attrs.list(fn =
        attrs.set((if (canThrow) Seq(memory) else Seq(memory, noUnwind)): _*)
      )
    }
  private lazy val gcPollAttrs = pollAttrs(canThrow = false)
  private lazy val stackOverflowPollAttrs = pollAttrs(canThrow = true)

  private def genCall(
      result: () => ir.LocalId,
      call: nir.Op.Call,
      unwind: nir.Next,
      srcPos: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): Unit = {

    /** There are situations where the position is empty, for example in
     *  situations where a null check is generated (and the function call is
     *  throwNullPointer) in this case we can only use NoPosition
     */
    def genDbgPosition() = dbgLocation(srcPos, scopeId)

    val nir.Op.Call(ty, pointee, args) = call

    def genCallTo(callee: ir.Value): Unit = {
      val nir.Type.Function(argtys, retty) = ty
      val fnTy = llvmType(ty)
      val varargs = types.functionType(fnTy).varargs
      val argCount = args.size
      val values = new Array[Int](argCount)
      if (paramAttrs.length < argCount) paramAttrs = new Array[Int](argCount)
      var i = 0
      val it = args.iterator
      while (it.hasNext) {
        val arg = it.next()
        arg match {
          case nir.Val.Local(_, refty: nir.Type.RefKind) =>
            paramAttrs(i) = referenceAttrs(refty).raw
          case _ => paramAttrs(i) = ir.AttributeSetId.Empty.raw
        }
        values(i) = value(arg).bits
        i += 1
      }
      val attrs = moduleBuilder.attributes.list(
        ir.AttributeSetId.Empty,
        if (varargs) ir.AttributeSetId.Empty else returnAttrs(retty),
        paramAttrs,
        argCount
      )
      unwind match {
        case nir.Next.None =>
          functionBuilder.call(
            fnTy,
            callee,
            new ir.Values(values),
            result(),
            attrs
          )
          genDbgPosition()
        case _ =>
          currentBlockSplit += 1
          val normal = blockOf(currentBlockName, currentBlockSplit)
          functionBuilder.invoke(
            fnTy,
            callee,
            new ir.Values(values),
            normal,
            target(unwind),
            result(),
            attrs
          )
          genDbgPosition()
          functionBuilder.startBlock(normal)
      }
    }

    pointee match {
      case Lower.StackOverflowPoll =>
        val offset = constants.int(types.i64, Lower.StackOverflowTrapOffset)
        val trap = functionBuilder.gep(
          types.i8,
          ir.Value.local(gcYieldTrap),
          ir.Values(ir.Value.const(offset)),
          freshLocal(types.ptr)
        )
        functionBuilder.call(
          gcPollType,
          stackOverflowPollAsm,
          ir.Values(trap),
          attrs = stackOverflowPollAttrs
        )

      case Lower.GCYield if useGCYieldPointTraps =>
        // NIR has no volatile load: poll through the pointer that
        // genGCYieldTrapLoad loaded in the entry block.
        //
        // The aarch64 safepoint trampoline resumes through x16, which the poll
        // also loads into: LLDB takes a load into xzr for one into sp, and
        // then unwinds the rest of the function from a wrong frame.
        val pollClobbersX16 = meta.buildConfig.targetsAarch64 &&
          (meta.buildConfig.targetsLinux || meta.buildConfig.targetsApple)
        if (pollClobbersX16)
          functionBuilder.call(
            gcPollType,
            gcPollAsm,
            ir.Values(ir.Value.local(gcYieldTrap)),
            attrs = gcPollAttrs
          )
        else
          functionBuilder.load(
            types.ptr,
            ir.Value.local(gcYieldTrap),
            freshLocal(types.ptr),
            volatile = true
          )

      case nir.Val.Global(pointee: nir.Global.Member, _)
          if lookup(pointee) == ty =>
        touch(pointee)
        genCallTo(ir.Value.global(globalRef(pointee)))

      case ptr =>
        genCallTo(value(ptr))
    }

  }

  private def genOp(op: nir.Op, result: ir.LocalId): Unit = op match {
    case nir.Op.Extract(aggr, indexes) =>
      functionBuilder.extractValue(value(aggr), indexes.toArray, result)
    case nir.Op.Insert(aggr, v, indexes) =>
      val a = value(aggr)
      functionBuilder.insertValue(a, value(v), indexes.toArray, result)
    case nir.Op.VectorExtract(vec, idx) =>
      functionBuilder.extractElement(value(vec), value(idx), result)
    case nir.Op.VectorInsert(vec, v, idx) =>
      functionBuilder.insertElement(value(vec), value(v), value(idx), result)
    case nir.Op.VectorShuffle(l, r, mask) =>
      functionBuilder.shuffleVector(value(l), value(r), mask.toArray, result)
    case nir.Op.Bin(opcode, ty, l, r) =>
      val bin = opcode match {
        case nir.Bin.Iadd => ir.BinaryOp.Add
        case nir.Bin.Isub => ir.BinaryOp.Sub
        case nir.Bin.Imul => ir.BinaryOp.Mul
        case nir.Bin.Fadd => ir.BinaryOp.FAdd
        case nir.Bin.Fsub => ir.BinaryOp.FSub
        case nir.Bin.Fmul => ir.BinaryOp.FMul
        case nir.Bin.Fdiv => ir.BinaryOp.FDiv
        case nir.Bin.Frem => ir.BinaryOp.FRem
        case nir.Bin.Sdiv => ir.BinaryOp.SDiv
        case nir.Bin.Udiv => ir.BinaryOp.UDiv
        case nir.Bin.Srem => ir.BinaryOp.SRem
        case nir.Bin.Urem => ir.BinaryOp.URem
        case nir.Bin.Shl  => ir.BinaryOp.Shl
        case nir.Bin.Lshr => ir.BinaryOp.LShr
        case nir.Bin.Ashr => ir.BinaryOp.AShr
        case nir.Bin.And  => ir.BinaryOp.And
        case nir.Bin.Or   => ir.BinaryOp.Or
        case nir.Bin.Xor  => ir.BinaryOp.Xor
      }
      val lv = value(l)
      functionBuilder.bin(
        bin,
        lv,
        valueAs(r, functionBuilder.typeOf(lv)),
        result
      )
    case nir.Op.Comp(opcode, ty, l, r) =>
      val lv = value(l)
      val rv = valueAs(r, functionBuilder.typeOf(lv))
      def icmp(pred: ir.IntPredicate) =
        functionBuilder.icmp(pred, lv, rv, result)
      def fcmp(pred: ir.FloatPredicate) =
        functionBuilder.fcmp(pred, lv, rv, result)
      opcode match {
        case nir.Comp.Ieq => icmp(ir.IntPredicate.Eq)
        case nir.Comp.Ine => icmp(ir.IntPredicate.Ne)
        case nir.Comp.Ult => icmp(ir.IntPredicate.Ult)
        case nir.Comp.Ule => icmp(ir.IntPredicate.Ule)
        case nir.Comp.Ugt => icmp(ir.IntPredicate.Ugt)
        case nir.Comp.Uge => icmp(ir.IntPredicate.Uge)
        case nir.Comp.Slt => icmp(ir.IntPredicate.Slt)
        case nir.Comp.Sle => icmp(ir.IntPredicate.Sle)
        case nir.Comp.Sgt => icmp(ir.IntPredicate.Sgt)
        case nir.Comp.Sge => icmp(ir.IntPredicate.Sge)
        case nir.Comp.Feq => fcmp(ir.FloatPredicate.Oeq)
        case nir.Comp.Fne => fcmp(ir.FloatPredicate.Une)
        case nir.Comp.Flt => fcmp(ir.FloatPredicate.Olt)
        case nir.Comp.Fle => fcmp(ir.FloatPredicate.Ole)
        case nir.Comp.Fgt => fcmp(ir.FloatPredicate.Ogt)
        case nir.Comp.Fge => fcmp(ir.FloatPredicate.Oge)
      }
    case nir.Op.Conv(conv, ty, v) =>
      functionBuilder.cast(
        castOp(conv, v.ty, ty),
        value(v),
        llvmType(ty),
        result
      )
    case nir.Op.Fence(memoryOrder) =>
      functionBuilder.fence(ordering(memoryOrder))
    case op: nir.Op.AtomicLoad =>
      functionBuilder.load(
        llvmType(op.ty),
        value(op.ptr),
        result,
        align = atomicAlignment(op.ty),
        ordering = atomicOrdering(op.order)
      )
    case op: nir.Op.AtomicStore =>
      functionBuilder.store(
        value(op.value),
        value(op.ptr),
        align = atomicAlignment(op.ty),
        ordering = atomicOrdering(op.order)
      )
    case op: nir.Op.AtomicUpdate =>
      val update = op.update match {
        case nir.AtomicUpdate.Exchange => ir.AtomicRMWOp.Xchg
        case nir.AtomicUpdate.Add      => ir.AtomicRMWOp.Add
        case nir.AtomicUpdate.Sub      => ir.AtomicRMWOp.Sub
        case nir.AtomicUpdate.And      => ir.AtomicRMWOp.And
        case nir.AtomicUpdate.Or       => ir.AtomicRMWOp.Or
        case nir.AtomicUpdate.Xor      => ir.AtomicRMWOp.Xor
      }
      val align = atomicAlignment(op.ty)
      val ordering = atomicOrdering(op.order)
      val v = valueAs(op.value, llvmType(op.ty))
      if (functionBuilder.typeOf(v) == types.ptr) {
        // An exchange of pointers, on their addresses
        val intTy = types.int(platform.sizeOfPtrBits)
        val i =
          functionBuilder.cast(ir.CastOp.PtrToInt, v, intTy, freshLocal(intTy))
        val r = functionBuilder.atomicRMW(
          update,
          value(op.ptr),
          i,
          freshLocal(intTy),
          align,
          ordering
        )
        functionBuilder.cast(ir.CastOp.IntToPtr, r, types.ptr, result)
      } else
        functionBuilder.atomicRMW(
          update,
          value(op.ptr),
          v,
          result,
          align,
          ordering
        )
    case op: nir.Op.CmpXchg =>
      val t = llvmType(op.ty)
      functionBuilder.cmpXchg(
        value(op.ptr),
        valueAs(op.expected, t),
        valueAs(op.desired, t),
        result,
        atomicAlignment(op.ty),
        atomicOrdering(op.success),
        atomicOrdering(op.failure),
        weak = op.weak
      )
    case op: nir.Op.AtomicFence =>
      val scope =
        if (op.singleThread) ir.SyncScope.SingleThread
        else ir.SyncScope.System
      functionBuilder.fence(atomicOrdering(op.order), scope)
    case op =>
      unsupported(op)
  }

  /** The ordering of an access, not atomic without multithreading. */
  private def atomicOrdering(
      order: Option[nir.MemoryOrder]
  ): ir.AtomicOrdering = order match {
    case Some(order) if isMultithreadingEnabled => ordering(order)
    case _                                      => ir.AtomicOrdering.NotAtomic
  }

  /** The order of an atomic operation, a constant after lowering. */
  private def atomicOrdering(order: nir.Val): ir.AtomicOrdering =
    order match {
      case nir.Val.Int(order) =>
        nir.MemoryOrder
          .fromValue(order)
          .map(ordering)
          .getOrElse(unsupported(order))
      case _ => unsupported(order)
    }

  /** Alignment of stack slots and of globals placed in a section */
  private def storageAlignment(ty: nir.Type): ir.Alignment =
    ir.Alignment(
      MemoryLayout.variableAlignmentOf(ty).toInt.max(platform.sizeOfPtr)
    )

  private def accessAlignment(
      ty: nir.Type,
      explicitly: Option[Int]
  ): ir.Alignment =
    ir.Alignment(
      explicitly.getOrElse(MemoryLayout.accessAlignmentOf(ty).toInt)
    )

  private def atomicAlignment(ty: nir.Type): ir.Alignment =
    ir.Alignment(MemoryLayout.sizeOf(ty).toInt)

  private def ordering(value: nir.MemoryOrder): ir.AtomicOrdering =
    value match {
      case nir.MemoryOrder.Unordered => ir.AtomicOrdering.Unordered
      case nir.MemoryOrder.Monotonic => ir.AtomicOrdering.Monotonic
      case nir.MemoryOrder.Acquire   => ir.AtomicOrdering.Acquire
      case nir.MemoryOrder.Release   => ir.AtomicOrdering.Release
      case nir.MemoryOrder.AcqRel    => ir.AtomicOrdering.AcqRel
      case nir.MemoryOrder.SeqCst    => ir.AtomicOrdering.SeqCst
    }

  private def castOp(
      conv: nir.Conv,
      fromType: nir.Type,
      toType: nir.Type
  ): ir.CastOp = conv match {
    case nir.Conv.ZSizeCast | nir.Conv.SSizeCast =>
      def size(ty: nir.Type) = ty match {
        case nir.Type.Size          => platform.sizeOfPtrBits
        case i: nir.Type.FixedSizeI => i.width
        case o                      => unsupported(o)
      }
      val fromSize = size(fromType)
      val toSize = size(toType)
      if (fromSize == toSize) ir.CastOp.BitCast
      else if (fromSize > toSize) ir.CastOp.Trunc
      else if (conv == nir.Conv.ZSizeCast) ir.CastOp.ZExt
      else ir.CastOp.SExt
    case nir.Conv.Trunc    => ir.CastOp.Trunc
    case nir.Conv.Zext     => ir.CastOp.ZExt
    case nir.Conv.Sext     => ir.CastOp.SExt
    case nir.Conv.Fptrunc  => ir.CastOp.FPTrunc
    case nir.Conv.Fpext    => ir.CastOp.FPExt
    case nir.Conv.Fptoui   => ir.CastOp.FPToUI
    case nir.Conv.Fptosi   => ir.CastOp.FPToSI
    case nir.Conv.Uitofp   => ir.CastOp.UIToFP
    case nir.Conv.Sitofp   => ir.CastOp.SIToFP
    case nir.Conv.Ptrtoint => ir.CastOp.PtrToInt
    case nir.Conv.Inttoptr => ir.CastOp.IntToPtr
    case nir.Conv.Bitcast  => ir.CastOp.BitCast
  }
}
