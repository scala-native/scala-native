package scala.scalanative.codegen
package llvm

import java.nio.file.{Path, Paths}
import java.{lang => jl}

import scala.collection.mutable
import scala.language.implicitConversions
import scala.util.control.NonFatal

import scala.scalanative.build.{BuildTarget, Discover}
import scala.scalanative.codegen.llvm.Metadata.conversions._
import scala.scalanative.codegen.llvm.compat.os.OsCompat
import scala.scalanative.codegen.{
  GlobalSections, Lower, Metadata => CodeGenMetadata
}
import scala.scalanative.io.VirtualDirectory
import scala.scalanative.nir.ControlFlow.{Block, Graph => CFG}
import scala.scalanative.nir.Defn.Define.DebugInfo
import scala.scalanative.util.ShowBuilder.FileShowBuilder
import scala.scalanative.util.{ScopedVar, ShowBuilder, unreachable, unsupported}
import scala.scalanative.{build, linker, nir}

import MetadataCodeGen.DefnScopes

private[codegen] object AbstractCodeGen {
  private final case class ConstantKey(
      value: nir.Val,
      section: Option[GlobalSections.Section]
  )
}

private[codegen] abstract class AbstractCodeGen(
    env: Map[nir.Global, nir.Defn],
    defns: Seq[nir.Defn]
)(implicit val meta: CodeGenMetadata)
    extends MetadataCodeGen {
  import meta.{config, platform}
  import platform._

  import AbstractCodeGen.ConstantKey

  val pointerType = if (useOpaquePointers) "ptr" else "i8*"

  // Typed pointers only. The compilation unit that defines the class base
  // gives it a named type. Other units declare it as a byte, because the type
  // is large. `genTypedClassBasePointer` writes its address as `i8*`.
  private val classBaseType = "%__scalanative_class_base.type"
  private lazy val definesClassBase =
    defns.exists(_.name == ClassReference.BaseName)

  private def genTypedClassBasePointer()(implicit sb: ShowBuilder): Unit = {
    import sb._
    if (definesClassBase) {
      str(s"bitcast ($classBaseType* @")
      genGlobal(ClassReference.BaseName)
      str(" to i8*)")
    } else {
      str("@")
      genGlobal(ClassReference.BaseName)
    }
  }

  private var currentBlockName: nir.Local = _
  private var currentBlockSplit: Int = _
  // Whether the function being generated polls the GC yield point trap
  private var usesGCYieldTrap = false

  private val copies = mutable.Map.empty[nir.Local, nir.Val]
  private var cleanupPads = CleanupLandingPads.empty
  private val deps = mutable.Set.empty[nir.Global.Member]
  deps.sizeHint(1024)
  private val generated = mutable.Set.empty[String]
  generated.sizeHint(1024)
  private val externSigMembers = mutable.Map.empty[nir.Sig, nir.Global.Member]

  private def isGnu: Boolean = {
    meta.buildConfig.compilerConfig.configuredOrDetectedTriple.env
      .startsWith("gnu")
  }

  final val os: OsCompat = {
    import scala.scalanative.codegen.llvm.compat.os._
    if (meta.platform.targetsWindows)
      if (isGnu)
        new WindowsGnuCompat(this)
      else
        new WindowsCompat(this)
    else new UnixCompat(this)
  }

  def gen(id: String, dir: VirtualDirectory): Path = {
    val body = Paths.get(s"$id-body.ll")
    val headers = Paths.get(s"$id.ll")
    val metadata = Paths.get(s"$id-metadata.ll")

    dir.write(metadata) { metadataWriter =>
      implicit val metadata: MetadataCodeGen.Context =
        new MetadataCodeGen.Context(this, new FileShowBuilder(metadataWriter))
      genPlatformMetadata()

      dir.write(body) { writer =>
        implicit val fsb: ShowBuilder = new FileShowBuilder(writer)
        genDefns(defns)
      }

      dir.write(headers) { writer =>
        implicit val sb: ShowBuilder = new FileShowBuilder(writer)
        genPrelude()
        genConsts()
        genUsedGlobals()
        genDeps()
      }

      // Need to be generated after traversing all compilation units
      dbg("llvm.dbg.cu")(this.compilationUnits: _*)
    }

    dir.merge(Seq(body, metadata), headers)
  }

  private def genPlatformMetadata()(implicit
      ctx: MetadataCodeGen.Context
  ): Unit = {
    import Metadata.Constants._
    import Metadata.ModFlagBehavior._
    val flags = List.newBuilder[Metadata.Node]
    if (!platform.targetsWindows) {
      flags += tuple(Min, "PIC Level", PIC_LEVEL)
      if (meta.config.buildTarget == BuildTarget.Application)
        flags += tuple(Max, "PIE Level", PIE_LEVEL)
    }
    if (generateDebugMetadata) {
      flags += tuple(Max, "Dwarf Version", DWARF_VERSION)
      flags += tuple(Warning, "Debug Info Version", DEBUG_INFO_VERSION)
    }
    val result = flags.result()
    if (result.nonEmpty)
      emitNamedMetadata("llvm.module.flags")(result: _*)
  }

  private def genDeps()(implicit
      sb: ShowBuilder,
      metaCtx: MetadataCodeGen.Context
  ): Unit = deps.foreach { n =>
    val mn = mangled(n)
    if (!generated.contains(mn)) {
      sb.newline()
      genDefn {
        val defn = env(n)
        implicit val rootPos = defn.pos
        defn match {
          case defn @ nir.Defn.Var(attrs, _, _, _) =>
            defn.copy(attrs.withIsExtern(true))
          case defn @ nir.Defn.Const(attrs, _, ty, _) =>
            defn.copy(attrs.withIsExtern(true))
          case defn @ nir.Defn.Declare(attrs, _, _) =>
            defn.copy(attrs.withIsExtern(true))
          case defn @ nir.Defn.Define(attrs, name, ty, _, _) =>
            nir.Defn.Declare(attrs, name, ty)
          case _ =>
            unreachable
        }
      }
      generated += mn
    }
  }

  private def genDefns(
      defns: Seq[nir.Defn]
  )(implicit
      sb: ShowBuilder,
      metaCtx: MetadataCodeGen.Context
  ): Unit = {
    import sb._
    def onDefn(defn: nir.Defn): Unit = {
      val mn = mangled(defn.name)
      if (!generated.contains(mn)) {
        newline()
        genDefn(defn)
        generated += mn
      }
    }

    defns.foreach { defn =>
      if (defn.isInstanceOf[nir.Defn.Const]) onDefn(defn)
    }
    defns.foreach { defn => if (defn.isInstanceOf[nir.Defn.Var]) onDefn(defn) }
    defns.foreach { defn =>
      if (defn.isInstanceOf[nir.Defn.Declare]) onDefn(defn)
    }
    defns.foreach { defn =>
      if (defn.isInstanceOf[nir.Defn.Define]) onDefn(defn)
    }

  }

  protected final def touch(n: nir.Global.Member): Unit =
    deps += n

  protected final def lookup(n: nir.Global.Member): nir.Type = n match {
    case nir.Global.Member(nir.Global.Top("__const"), _) =>
      constTy(n)
    case _ =>
      touch(n)
      env(n) match {
        case nir.Defn.Var(_, _, ty, _)        => ty
        case nir.Defn.Const(_, _, ty, _)      => ty
        case nir.Defn.Declare(_, _, sig)      => sig
        case nir.Defn.Define(_, _, sig, _, _) => sig
        case _                                => unreachable
      }
  }

  private def genPrelude()(implicit sb: ShowBuilder): Unit = {
    import sb._
    targetTriple.foreach { target =>
      str("target triple = \"")
      str(target)
      str("\"")
      newline()
    }
    os.genPrelude()
    if (config.sourceLevelDebuggingConfig.generateLocalVariables) {
      newline()
      line("declare void @llvm.dbg.declare(metadata, metadata, metadata)")
      line("declare void @llvm.dbg.value(metadata, metadata, metadata)")
    }
  }

  private def genConsts()(implicit sb: ShowBuilder): Unit = {
    import sb._
    constMap.toSeq.sortBy(_._2.show).foreach {
      case (ConstantKey(value, section), name) =>
        newline()
        str("@")
        genGlobal(name)
        // A literal's characters are immutable, but its object header contains
        // a mutable lock word. Do not allow LLVM to merge or duplicate it.
        str(
          if (section.isDefined) " = private global "
          else " = private unnamed_addr constant "
        )
        genVal(value)
        section.foreach(genStaticObjectSection)
    }
  }

  private def genStaticObjectSection(section: GlobalSections.Section)(implicit
      sb: ShowBuilder
  ): Unit = {
    val name = section.llvmName(meta.buildConfig)
    sb.str(s""", section "$name", align ${platform.sizeOfPtr}""")
  }

  private def genDefn(defn: nir.Defn)(implicit
      sb: ShowBuilder,
      metaCtx: MetadataCodeGen.Context
  ): Unit = defn match {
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

  // The GC sets the write barrier's heap range and bytemap once, before any
  // Scala code runs. Declaring them constant lets LLVM load them once per
  // function instead of after every store.
  private def isWriteBarrierConstant(name: nir.Global): Boolean =
    useGCWriteBarrier && Lower.GCBarrierConstants.contains(name)

  private[codegen] def genGlobalDefn(
      attrs: nir.Attrs,
      name: nir.Global,
      isConst: Boolean,
      ty: nir.Type,
      rhs: nir.Val
  )(implicit sb: ShowBuilder): Unit = {
    import sb._
    val isTypedClassBase =
      !useOpaquePointers && !attrs.isExtern && name == ClassReference.BaseName
    if (isTypedClassBase) {
      str(classBaseType)
      str(" = type ")
      genType(ty)
      newline()
    }
    str("@")
    genGlobal(name)
    str(" = ")
    val section =
      if (attrs.isExtern) None else meta.globalSections.forGlobal(name)
    val classBaseOffset =
      if (attrs.isExtern) None else meta.classBase.offsetOf(name)
    str(
      // Hidden: do not load the address from the global offset table
      if (attrs.isExtern && name == ClassReference.BaseName) "external hidden "
      else if (attrs.isExtern) "external "
      else if (section.exists(_.anonymous)) "private "
      else "hidden "
    )
    if (classBaseOffset.isDefined) {
      // The RTTI is in the class base. The name is an alias of its position
      // there. The class base must be in this module.
      lookup(ClassReference.BaseName)
      str("alias ")
      genType(ty)
      if (useOpaquePointers) {
        str(", getelementptr (i8, ptr @")
        genGlobal(ClassReference.BaseName)
        str(s", i64 ${classBaseOffset.get})")
      } else {
        str(", bitcast (i8* getelementptr (i8, i8* ")
        genTypedClassBasePointer()
        str(s", i64 ${classBaseOffset.get}) to ")
        genType(ty)
        str("*)")
      }
      return
    }
    str(
      if (isConst || (attrs.isExtern && isWriteBarrierConstant(name)))
        "constant"
      else "global"
    )
    str(" ")
    if (attrs.isExtern && name == ClassReference.BaseName) {
      // Other compilation units use only the address
      str("i8")
    } else if (attrs.isExtern) {
      genType(ty)
    } else {
      if (isTypedClassBase) {
        str(classBaseType)
        str(" ")
        genJustVal(rhs)
      } else genVal(rhs)
      section.foreach { section =>
        genStaticObjectSection(section)
        if (section.used) usedGlobals += name
      }
    }
  }

  private val usedGlobals = mutable.UnrolledBuffer.empty[nir.Global]

  private def genUsedGlobals()(implicit sb: ShowBuilder): Unit =
    if (usedGlobals.nonEmpty) {
      import sb._
      newline()
      str(
        s"@llvm.used = appending global [${usedGlobals.size} x $pointerType] ["
      )
      rep(usedGlobals, sep = ", ")(name =>
        genVal(nir.Val.Global(name, nir.Type.Ptr))
      )
      str("""], section "llvm.metadata"""")
    }

  private[codegen] def genFunctionDefn(
      defn: nir.Defn,
      insts: Seq[nir.Inst],
      fresh: nir.Fresh,
      debugInfo: DebugInfo
  )(implicit
      sb: ShowBuilder,
      metaCtx: MetadataCodeGen.Context
  ): Unit = {
    import sb._
    import defn.{name, attrs, pos}

    val nir.Type.Function(argtys, retty) = defn match {
      case defn: nir.Defn.Declare => defn.ty
      case defn: nir.Defn.Define  => defn.ty
      case _                      => unreachable
    }

    val isDecl = insts.isEmpty

    newline()
    str(if (isDecl) "declare " else "define ")
    if (usesPreserveMost(name)) str("preserve_mostcc ")
    if (targetsWindows && !isDecl && attrs.isExtern) {
      // Generate export modifier only for extern (C-ABI compliant) signatures
      val nir.Global.Member(_, sig) = name: @unchecked
      if (sig.isExtern) str("dllexport ")
    }
    genFunctionReturnType(retty)
    str(" @")
    genGlobal(name)
    str("(")
    if (isDecl) {
      rep(argtys, sep = ", ")(genType)
    } else {
      insts.head match {
        case nir.Inst.Label(_, params) =>
          rep(params, sep = ", ")(genVal)
        case _ =>
          unreachable
      }
    }
    str(")")
    // Taken only for old objects not remembered yet: keep it off the hot path.
    if (isDecl && name == Lower.GCWriteBarrierSlow.name) str(" cold")
    if (attrs.opt eq nir.Attr.NoOpt) {
      str(" optnone noinline")
    } else {
      if (attrs.inlineHint ne nir.Attr.MayInline) {
        str(" ")
        genAttr(attrs.inlineHint)
      }
    }
    // See Metadata.keepFramePointers
    if (meta.keepFramePointers && !isDecl)
      str(" \"frame-pointer\"=\"non-leaf\"")

    defn match {
      case _: nir.Defn.Declare   => ()
      case defn: nir.Defn.Define =>
        implicit lazy val defnScopes: DefnScopes = new DefnScopes(defn, this)
        insts.foreach {
          case nir.Inst.Let(n, nir.Op.Copy(v), _) => copies(n) = v
          case _                                  => ()
        }
        collectLocalVariables(insts, debugInfo)
        usesGCYieldTrap = useGCYieldPointTraps && hasGCYieldPoint(insts)
        implicit val cfg: CFG = CFG(insts)
        implicit val _fresh: nir.Fresh = fresh
        if (os.supportsCleanupLandingPads) cleanupPads = CleanupLandingPads(cfg)
        implicit val _debugInfo: DebugInfo = debugInfo
        str(" ")
        str(os.gxxPersonality)
        def genBody() = {
          str(" {")
          cfg.all.foreach(genBlock)
          cfg.all.foreach(genBlockLandingPads)
          newline()
          str("}")
        }
        if (generateLocalVariables) dbgUsing(defnScopes.getDISubprogramScope) {
          subprogramNode =>
            ScopedVar.scoped {
              metaCtx.currentSubprogram := subprogramNode
            } { genBody() }
        }
        else genBody()

        copies.clear()
        clearLocalVariables()
        cleanupPads = CleanupLandingPads.empty
        usesGCYieldTrap = false
      case _ => unreachable
    }
  }

  private[codegen] def genFunctionReturnType(
      retty: nir.Type
  )(implicit sb: ShowBuilder): Unit = retty match {
    case refty: nir.Type.RefKind if refty != nir.Type.Unit =>
      genReferenceTypeAttribute(refty)
      genType(retty)
    case _ =>
      genType(retty)
  }

  private[codegen] def genReferenceTypeAttribute(
      refty: nir.Type.RefKind
  )(implicit sb: ShowBuilder): Unit = {
    import sb._
    val (nonnull, deref, size) = toDereferenceable(refty)

    if (nonnull) {
      str("nonnull ")
    }
    str(deref)
    str("(")
    str(size)
    str(") ")
  }

  private[codegen] def toDereferenceable(
      refty: nir.Type.RefKind
  ): (Boolean, String, Long) = {
    val size = meta.analysis.infos(refty.className) match {
      case info: linker.Trait =>
        meta.layout(meta.analysis.ObjectClass).size
      case info: linker.Class =>
        meta.layout(info).size
      case _ =>
        unreachable
    }

    if (!refty.isNullable) {
      (true, "dereferenceable", size)
    } else {
      (false, "dereferenceable_or_null", size)
    }
  }

  private[codegen] def genBlock(block: Block)(implicit
      cfg: CFG,
      fresh: nir.Fresh,
      sb: ShowBuilder,
      debugInfo: DebugInfo,
      defnScopes: DefnScopes,
      metaCtx: MetadataCodeGen.Context
  ): Unit = {
    import sb._
    val Block(name, params, insts, isEntry) = block
    currentBlockName = name
    currentBlockSplit = 0
    currentScopeId = nir.ScopeId.TopLevel

    genBlockHeader()
    indent()
    os.genBlockAlloca(block)
    if (isEntry) {
      genSpillSlots()
      genGCYieldTrapLoad()
    }
    genBlockPrologue(block)
    rep(insts)(genInst)
    unindent()
  }

  private def hasGCYieldPoint(insts: Seq[nir.Inst]): Boolean =
    insts.exists {
      case nir.Inst.Let(_, nir.Op.Call(_, Lower.GCYield, _), _) => true
      case _                                                    => false
    }

  /* The trap pointer never changes after GC init. LLVM would not hoist a load
   * of it across the polls (volatile or asm), so it is loaded once per function.
   */
  private val gcYieldTrap = "%gc.yieldpoint.trap"
  private val gcYieldTrapType = if (useOpaquePointers) "ptr" else "i8**"

  private def genGCYieldTrapLoad()(implicit sb: ShowBuilder): Unit =
    if (usesGCYieldTrap) {
      import sb._
      val global = mangled(Lower.GCYieldPointTrapName)
      val globalPtr =
        if (useOpaquePointers) s"ptr @$global"
        else s"i8*** bitcast(i8** @$global to i8***)"
      touch(Lower.GCYieldPointTrapName)
      newline()
      str(s"$gcYieldTrap = load $gcYieldTrapType, $globalPtr")
    }

  private[codegen] def genBlockHeader()(implicit sb: ShowBuilder): Unit = {
    import sb._
    newline()
    genBlockSplitName()
    str(":")
  }

  private[codegen] def genBlockSplitName()(implicit sb: ShowBuilder): Unit = {
    import sb._
    genLocal(currentBlockName)
    str(".")
    str(currentBlockSplit)
  }

  private[codegen] def genBlockPrologue(
      block: Block
  )(implicit
      cfg: CFG,
      fresh: nir.Fresh,
      sb: ShowBuilder,
      debugInfo: DebugInfo,
      metadataCtx: MetadataCodeGen.Context,
      defnScopes: DefnScopes
  ): Unit = {
    import sb._
    val params = block.params.zipWithIndex
    if (!block.isEntry) {
      params.foreach {
        case (nir.Val.Local(_, nir.Type.Unit), n) => () // skip
        case (nir.Val.Local(id, ty), n)           =>
          def genIncoming(genValue: nir.Val => Unit): Unit =
            rep(block.inEdges, sep = ", ") { edge =>
              str("[")
              genValue(CleanupLandingPads.labelArgs(edge.next)(n))
              str(", %")
              genPredecessor(edge)
              str("]")
            }
          newline()
          str("%")
          genLocal(id)
          str(" = phi ")
          genType(ty)
          str(" ")
          genIncoming(genJustVal)
          if (cleanupPads.contains(id)) {
            newline()
            str(s"${unwindHeaderName(id)} = phi $pointerType ")
            genIncoming(v => str(unwindHeaderOf(v).getOrElse("null")))
          }
      }
    }
    if (generateLocalVariables) {
      lazy val scopeId =
        if (block.isEntry) nir.ScopeId.TopLevel
        else
          block.insts
            .collectFirst { case let: nir.Inst.Let => let.scopeId }
            .getOrElse(nir.ScopeId.TopLevel)
      params.foreach {
        case (nir.Val.Local(id, ty), idx) =>
          // arg should be non-zero value
          val argIdx = if (block.isEntry) Some(idx + 1) else None
          dbgLocalValue(id, ty, argIdx)(
            srcPosition = block.pos,
            scopeId = scopeId
          )
      }
    }
  }

  /** The block an edge comes from, as named in phis. */
  private def genPredecessor(
      edge: nir.ControlFlow.Edge
  )(implicit sb: ShowBuilder): Unit = {
    import sb._
    edge.next match {
      case nir.Next.Unwind(nir.Val.Local(exc, _), _) =>
        genLocal(exc)
        str(".landingpad.succ")
      case _: nir.Next.Label | nir.Next.Case(_, _: nir.Next.Label) =>
        genLocal(edge.from.id)
        str(".")
        str(edge.from.splitCount)
      case _ => unreachable
    }
  }

  /** The unwind header carried with a value, see [[CleanupLandingPads]]. */
  private[codegen] def unwindHeaderName(local: nir.Local): String =
    s"%_${local.id}.ehobj"

  private[codegen] def hasCleanupPads: Boolean = cleanupPads.nonEmpty

  /** Entry-block slot identifying the frame of the cleanup landing pads. */
  private[codegen] val cleanupFrameName = "%_cleanup.frame"

  private def unwindHeaderOf(v: nir.Val): Option[String] = v match {
    case nir.Val.Local(id, _) if copies.contains(id) =>
      unwindHeaderOf(copies(id))
    case nir.Val.Local(id, _) if cleanupPads.contains(id) =>
      Some(unwindHeaderName(id))
    case _ => None
  }

  private[codegen] def genBlockLandingPads(block: Block)(implicit
      cfg: CFG,
      fresh: nir.Fresh,
      sb: ShowBuilder,
      debugInfo: DebugInfo,
      metaCtx: MetadataCodeGen.Context,
      defnScoeps: MetadataCodeGen.DefnScopes
  ): Unit = {
    block.insts.foreach {
      case inst @ nir.Inst.Let(_, _, unwind: nir.Next.Unwind) =>
        import inst.{pos, scopeId}
        val nir.Next.Unwind(nir.Val.Local(exc, _), _) = unwind: @unchecked
        if (cleanupPads.contains(exc)) os.genCleanupLandingPad(unwind)
        else os.genLandingPad(unwind)
      case _ => ()
    }
  }

  private[codegen] def genType(ty: nir.Type)(implicit sb: ShowBuilder): Unit = {
    import sb._
    ty match {
      case nir.Type.Vararg =>
        str("...")
      case nir.Type.Unit =>
        str("void")
      case _: nir.Type.RefKind | nir.Type.Ptr | nir.Type.Nothing =>
        str(pointerType)
      case nir.Type.Bool          => str("i1")
      case i: nir.Type.FixedSizeI => str("i"); str(i.width)
      case nir.Type.Size          =>
        str("i")
        str(platform.sizeOfPtrBits)
      case nir.Type.Float             => str("float")
      case nir.Type.Double            => str("double")
      case nir.Type.ArrayValue(ty, n) =>
        str("[")
        str(n)
        str(" x ")
        genType(ty)
        str("]")
      case nir.Type.StructValue(tys) =>
        str("{ ")
        rep(tys, sep = ", ")(genType)
        str(" }")
      case nir.Type.Function(args, ret) =>
        genType(ret)
        str(" (")
        rep(args, sep = ", ")(genType)
        str(")")
      case nir.Type.Virtual | nir.Type.Var(_) => unsupported(ty)
    }
  }

  private val constMap = mutable.Map.empty[ConstantKey, nir.Global.Member]
  private val constTy = mutable.Map.empty[nir.Global.Member, nir.Type]
  private def constFor(
      value: nir.Val,
      section: Option[GlobalSections.Section]
  ): nir.Global.Member =
    constMap.getOrElseUpdate(
      ConstantKey(value, section), {
        val idx = constMap.size
        val name =
          nir.Global
            .Member(nir.Global.Top("__const"), nir.Sig.Generated(idx.toString))
        constTy(name) = value.ty
        name
      }
    )
  private[codegen] def deconstify(v: nir.Val): nir.Val = v match {
    case nir.Val.Local(local, _) if copies.contains(local) =>
      deconstify(copies(local))
    case nir.Val.StructValue(vals) =>
      nir.Val.StructValue(vals.map(deconstify))
    case nir.Val.ArrayValue(elemty, vals) =>
      nir.Val.ArrayValue(elemty, vals.map(deconstify))
    case nir.Val.Const(value) =>
      val section = meta.globalSections.forConstant(value)
      nir.Val.Global(constFor(deconstify(value), section), nir.Type.Ptr)
    case _ =>
      v
  }

  private[codegen] def genJustVal(
      v: nir.Val
  )(implicit sb: ShowBuilder): Unit = {
    import sb._

    deconstify(v) match {
      case nir.Val.True     => str("true")
      case nir.Val.False    => str("false")
      case nir.Val.Null     => str("null")
      case nir.Val.Unit     => str("void")
      case nir.Val.Zero(ty) => str("zeroinitializer")
      case nir.Val.Byte(v)  => str(v)
      case nir.Val.Size(v)  =>
        if (!platform.is32Bit) str(v)
        else if (v.toInt == v) str(v.toInt)
        else unsupported("Emitting size values that exceed the platform bounds")
      case nir.Val.Char(v)         => str(v.toInt)
      case nir.Val.Short(v)        => str(v)
      case nir.Val.Int(v)          => str(v)
      case nir.Val.Long(v)         => str(v)
      case v: nir.Val.Int128       => str(v.bigIntValue)
      case nir.Val.Float(v)        => genFloatHex(v)
      case nir.Val.Double(v)       => genDoubleHex(v)
      case nir.Val.StructValue(vs) =>
        str("{ ")
        rep(vs, sep = ", ")(genVal)
        str(" }")
      case nir.Val.ArrayValue(_, vs) =>
        str("[ ")
        rep(vs, sep = ", ")(genVal)
        str(" ]")
      case nir.Val.ByteString(v) =>
        genByteString(v.toIndexedSeq)
      case nir.Val.Local(n, ty) =>
        str("%")
        genLocal(n)
      case nir.Val.Global(n: nir.Global.Member, ty) =>
        if (useOpaquePointers) {
          lookup(n)
          str("@")
          genGlobal(n)
        } else if (n == ClassReference.BaseName) {
          lookup(n)
          genTypedClassBasePointer()
        } else {
          str("bitcast (")
          genType(lookup(n))
          str("* @")
          genGlobal(n)
          str(" to i8*)")
        }
      case _: nir.Val.Global | _: nir.Val.Const | _: nir.Val.String |
          _: nir.Val.Virtual | _: nir.Val.ClassOf =>
        unsupported(v)
    }
  }

  private[codegen] def genByteString(
      bytes: Seq[scala.Byte]
  )(implicit sb: ShowBuilder): Unit = {
    import sb._

    str("c\"")
    bytes.foreach {
      case '\\'                                   => str("\\\\")
      case c if c < 0x20 || c == '"' || c >= 0x7f =>
        val hex = Integer.toHexString(c & 0xff)
        str {
          if (hex.length < 2) "\\0" + hex
          else "\\" + hex
        }
      case c => str(c.toChar)
    }
    str("\\00\"")
  }

  private[codegen] def genFloatHex(
      value: Float
  )(implicit sb: ShowBuilder): Unit = {
    import sb._
    str("0x")
    str(jl.Long.toHexString(jl.Double.doubleToRawLongBits(value.toDouble)))
  }

  private[codegen] def genDoubleHex(
      value: Double
  )(implicit sb: ShowBuilder): Unit = {
    import sb._
    str("0x")
    str(jl.Long.toHexString(jl.Double.doubleToRawLongBits(value)))
  }

  private[codegen] def genVal(
      value: nir.Val
  )(implicit sb: ShowBuilder): Unit = {
    import sb._
    if (value != nir.Val.Unit) {
      genType(value.ty)
      str(" ")
    }
    genJustVal(value)
  }

  private[codegen] def mangled(g: nir.Global): String = g match {
    case nir.Global.None =>
      unsupported(g)
    case nir.Global.Member(_, sig) if sig.isExtern && !isExternRedirect(g) =>
      val nir.Sig.Extern(id) = sig.unmangled: @unchecked
      id
    case _ =>
      "_S" + g.mangle
  }

  private def isExternRedirect(g: nir.Global): Boolean =
    env.get(g).exists(_.isExternRedirect)

  private[codegen] def genGlobal(
      g: nir.Global
  )(implicit sb: ShowBuilder): Unit = {
    import sb._
    str("\"")
    str(mangled(g))
    str("\"")
  }

  private[codegen] def genLocal(
      local: nir.Local
  )(implicit sb: ShowBuilder): Unit = {
    import sb._
    local match {
      case nir.Local(id) =>
        str("_")
        str(id)
    }
  }

  // Lexical scope of the last instruction generated in the current block:
  // control-flow instructions do not carry one of their own.
  private var currentScopeId: nir.ScopeId = nir.ScopeId.TopLevel

  /** Source position of an instruction that is not a call. A call always has
   *  one, for stack traces; the others only serve a debugger, which can then
   *  stop at and step through every line, so they come with the metadata of
   *  local variables.
   */
  private def genDbgLine(pos: nir.SourcePosition, scopeId: nir.ScopeId)(implicit
      sb: ShowBuilder,
      defnScopes: DefnScopes,
      metaCtx: MetadataCodeGen.Context
  ): Unit =
    if (generateLocalVariables && pos.isDefined)
      dbg(",", toDILocation(pos, scopeId))

  private[codegen] def genInst(inst: nir.Inst)(implicit
      fresh: nir.Fresh,
      sb: ShowBuilder,
      debugInfo: DebugInfo,
      defnScopes: DefnScopes,
      metaCtx: MetadataCodeGen.Context
  ): Unit = {
    import sb._
    inst match {
      case inst: nir.Inst.Let =>
        currentScopeId = inst.scopeId
        genLet(inst)

      case nir.Inst.Unreachable(unwind) =>
        assert(unwind eq nir.Next.None)
        newline()
        str("unreachable")

      case nir.Inst.Ret(value) =>
        newline()
        str("ret ")
        genVal(value)
        genDbgLine(inst.pos, currentScopeId)

      case nir.Inst.Jump(next) =>
        newline()
        str("br ")
        genNext(next)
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
              newline()
              str("%")
              genLocal(id)
              str(" = select ")
              genVal(cond)
              str(", ")
              genVal(thenV)
              str(", ")
              genVal(elseV)
              nir.Val.Local(id, thenV.ty)
          }
          genInst(nir.Inst.Jump(nir.Next.Label(thenId, args))(inst.pos))
        }

      case nir.Inst.If(cond, thenp, elsep) =>
        newline()
        str("br ")
        genVal(cond)
        str(", ")
        genNext(thenp)
        str(", ")
        genNext(elsep)
        genDbgLine(inst.pos, currentScopeId)

      case nir.Inst.Switch(scrut, default, cases) =>
        newline()
        str("switch ")
        genVal(scrut)
        str(", ")
        genNext(default)
        str(" [")
        indent()
        rep(cases) { next =>
          newline()
          genNext(next)
        }
        unindent()
        newline()
        str("]")
        genDbgLine(inst.pos, currentScopeId)

      case cf =>
        unsupported(cf)
    }
  }

  private[codegen] def genLet(inst: nir.Inst.Let)(implicit
      fresh: nir.Fresh,
      sb: ShowBuilder,
      debugInfo: DebugInfo,
      defnScopes: DefnScopes,
      metaCtx: MetadataCodeGen.Context
  ): Unit = {
    import sb._
    def isVoid(ty: nir.Type): Boolean =
      ty == nir.Type.Unit || ty == nir.Type.Nothing

    val op = inst.op
    val id = inst.id
    val unwind = inst.unwind
    val ty = inst.op.resty
    lazy val scope = defnScopes.toDIScope(inst.scopeId)

    def genBind() =
      if (!isVoid(ty)) {
        str("%")
        genLocal(id)
        str(" = ")
      }

    // A throw of an exception received by a cleanup landing pad
    val rethrowHeader =
      if (cleanupPads.isEmpty || (unwind ne nir.Next.None)) None
      else
        op match {
          case call @ nir.Op.Call(_, _, Seq(exc))
              if CleanupLandingPads.isThrow(call) =>
            unwindHeaderOf(exc)
          case _ => None
        }

    op match {
      case _: nir.Op.Copy =>
        dbgLocalCopy(id, ty)(inst.pos, inst.scopeId)

      case nir.Op.Call(_, _, Seq(exc)) if rethrowHeader.isDefined =>
        newline()
        str(s"call void ${os.cleanupRethrow}($pointerType ")
        genJustVal(exc)
        str(
          s", $pointerType ${rethrowHeader.get}, $pointerType $cleanupFrameName)"
        )
        dbg(",", toDILocation(inst.pos, inst.scopeId))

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
        genCall(genBind, callDef, unwind, inst.pos, inst.scopeId)
        dbgLocalValue(id, ty)(inst.pos, inst.scopeId)

      case nir.Op.Load(ty, ptr, memoryOrder) =>
        val pointee = fresh()
        val isAtomic = isMultithreadingEnabled && memoryOrder.isDefined

        if (!useOpaquePointers) {
          newline()
          str("%")
          genLocal(pointee)
          str(" = bitcast ")
          genVal(ptr)
          str(" to ")
          genType(ty)
          str("*")
        }

        newline()
        genBind()
        str("load ")
        if (isAtomic) str("atomic ")
        genType(ty)
        str(", ")
        if (useOpaquePointers) genVal(ptr)
        else {
          genType(ty)
          str("* %")
          genLocal(pointee)
        }
        if (isAtomic) {
          str(" ")
          memoryOrder.foreach(genMemoryOrder)
          str(", align ")
          str(MemoryLayout.accessAlignmentOf(ty))
        } else {
          ty match {
            case nir.Type.Long | nir.Type.Double =>
              str(", align ")
              str(MemoryLayout.accessAlignmentOf(ty))
            case refty: nir.Type.RefKind =>
              val (nonnull, deref, size) = toDereferenceable(refty)
              if (nonnull) {
                str(", !nonnull !{}")
              }
              str(", !")
              str(deref)
              str(" !{i64 ")
              str(size)
              str("}")
            case _ =>
              ()
          }
        }
        genDbgLine(inst.pos, inst.scopeId)
        dbgLocalValue(id, ty)(inst.pos, inst.scopeId)

      case nir.Op.Store(ty, ptr, value, memoryOrder) =>
        val pointee = fresh()
        val isAtomic = isMultithreadingEnabled && memoryOrder.isDefined

        if (!useOpaquePointers) {
          newline()
          str("%")
          genLocal(pointee)
          str(" = bitcast ")
          genVal(ptr)
          str(" to ")
          genType(ty)
          str("*")
        }

        newline()
        genBind()
        str("store ")
        if (isAtomic) str("atomic ")
        genVal(value)
        if (useOpaquePointers) {
          str(", ptr")
          genJustVal(ptr)
        } else {
          str(", ")
          genType(ty)
          str("* %")
          genLocal(pointee)
        }
        if (isAtomic) memoryOrder.foreach {
          str(" ")
          genMemoryOrder(_)
        }
        str(", align ")
        str(MemoryLayout.accessAlignmentOf(ty))
        genDbgLine(inst.pos, inst.scopeId)

      case nir.Op.Elem(ty, ptr, indexes) =>
        val pointee = fresh()
        val derived = fresh()

        if (!useOpaquePointers) {
          newline()
          str("%")
          genLocal(pointee)
          str(" = bitcast ")
          genVal(ptr)
          str(" to ")
          genType(ty)
          str("*")
        }

        newline()
        if (useOpaquePointers) genBind()
        else {
          str("%")
          genLocal(derived)
          str(" = ")
        }
        str("getelementptr ")
        genType(ty)
        str(", ")
        if (ty.isInstanceOf[nir.Type.AggregateKind] || !useOpaquePointers) {
          genType(ty)
          str("*")
        } else str(pointerType)
        str(" ")
        if (useOpaquePointers) genJustVal(ptr)
        else {
          str("%")
          genLocal(pointee)
        }
        str(", ")
        rep(indexes, sep = ", ")(genVal)

        if (!useOpaquePointers) {
          newline()
          genBind()
          str("bitcast ")
          genType(ty.elemty(indexes.tail))
          str("* %")
          genLocal(derived)
          str(" to i8*")
        }
        dbgLocalValue(id, nir.Type.Ptr)(inst.pos, inst.scopeId)

      case nir.Op.Stackalloc(ty, n) =>
        val pointee = fresh()

        newline()
        if (useOpaquePointers) genBind()
        else {
          str("%")
          genLocal(pointee)
          str(" = ")
        }
        str("alloca ")
        genType(ty)
        str(", ")
        genVal(n)
        str(", align ")
        str(platform.sizeOfPtr)

        if (!useOpaquePointers) {
          newline()
          genBind()
          str("bitcast ")
          genType(ty)
          str("* %")
          genLocal(pointee)
          str(" to i8*")
        }
        dbgLocalVariable(inst.id, ty)(inst.pos, inst.scopeId)

      case _ =>
        newline()
        genBind()
        genOp(op)
        genDbgLine(inst.pos, inst.scopeId)
        dbgLocalValue(id, ty)(inst.pos, inst.scopeId)

    }

  }

  private lazy val writeBarrierSlowPaths = Lower.GCWriteBarrierSlowPaths.toSet
  private def usesPreserveMost(name: nir.Global): Boolean =
    meta.buildConfig.gcBarrierPreservesMost && writeBarrierSlowPaths.contains(
      name
    )

  private[codegen] def genCall(
      genBind: () => Unit,
      call: nir.Op.Call,
      unwind: nir.Next,
      srcPos: nir.SourcePosition,
      scopeId: nir.ScopeId
  )(implicit
      fresh: nir.Fresh,
      sb: ShowBuilder,
      metaCtx: MetadataCodeGen.Context,
      defnScopes: DefnScopes
  ): Unit = {
    import sb._

    /** There are situations where the position is empty, for example in
     *  situations where a null check is generated (and the function call is
     *  throwNullPointer) in this case we can only use NoPosition
     */
    lazy val dbgPosition = toDILocation(srcPos, scopeId)
    def genDbgPosition() = dbg(",", dbgPosition)

    val nir.Op.Call(ty, pointee, args) = call
    pointee match {
      // Lower emits an alloc function with exact result type of the class instead of a raw pointer
      // It's probablatic to emit when not using opaque pointers. Retry with simplified signature
      case Lower.alloc | Lower.largeAlloc
          if !useOpaquePointers && ty != Lower.allocSig =>
        genCall(
          genBind,
          call.copy(ty = Lower.allocSig),
          unwind,
          srcPos,
          scopeId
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
        str {
          if (pollClobbersX16)
            s"""|
                |  call void asm sideeffect "ldr x16, [$$0]", "r,~{x16}"($gcYieldTrapType $gcYieldTrap)""".stripMargin
          else
            s"""|
                |  %_${fresh().id} = load volatile $pointerType, $gcYieldTrapType $gcYieldTrap""".stripMargin
        }

      case nir.Val.Global(pointee: nir.Global.Member, _)
          if lookup(pointee) == ty =>
        val nir.Type.Function(argtys, _) = ty
        touch(pointee)

        newline()
        genBind()
        str(if (unwind ne nir.Next.None) "invoke " else "call ")
        if (usesPreserveMost(pointee)) str("preserve_mostcc ")
        genCallFunctionType(ty)
        str(" @")
        genGlobal(pointee)
        str("(")
        rep(args, sep = ", ")(genCallArgument)
        str(")")
        if (unwind eq nir.Next.None) genDbgPosition()
        else {
          str(" to label %")
          currentBlockSplit += 1
          genBlockSplitName()
          str(" unwind ")
          genNext(unwind)
          genDbgPosition()

          unindent()
          genBlockHeader()
          indent()
        }

      case ptr =>
        val nir.Type.Function(_, resty) = ty

        val pointee = fresh()

        if (!useOpaquePointers) {
          newline()
          str("%")
          genLocal(pointee)
          str(" = bitcast ")
          genVal(ptr)
          str(" to ")
          genType(ty)
          str("*")
        }

        newline()
        genBind()
        str(if (unwind ne nir.Next.None) "invoke " else "call ")
        genCallFunctionType(ty)
        str(" ")
        if (useOpaquePointers) genJustVal(ptr)
        else {
          str("%")
          genLocal(pointee)
        }
        str("(")
        rep(args, sep = ", ")(genCallArgument)
        str(")")
        if (unwind eq nir.Next.None) genDbgPosition()
        else {
          str(" to label %")
          currentBlockSplit += 1
          genBlockSplitName()
          str(" unwind ")
          genNext(unwind)
          genDbgPosition()

          unindent()
          genBlockHeader()
          indent()
        }
    }
  }

  private[codegen] def genCallFunctionType(
      ty: nir.Type
  )(implicit sb: ShowBuilder): Unit = {
    ty match {
      case nir.Type.Function(argtys, retty) =>
        val hasVarArgs = argtys.contains(nir.Type.Vararg)
        if (hasVarArgs) {
          genType(ty)
        } else {
          genFunctionReturnType(retty)
        }
      case _ =>
        unreachable
    }
  }

  private[codegen] def genCallArgument(
      v: nir.Val
  )(implicit sb: ShowBuilder): Unit = {
    import sb._
    v match {
      case nir.Val.Local(_, refty: nir.Type.RefKind) =>
        val (nonnull, deref, size) = toDereferenceable(refty)
        // Primitive unit value cannot be passed as argument, probably BoxedUnit is expected
        if (refty == nir.Type.Unit) genType(nir.Type.Ptr)
        else genType(refty)
        if (nonnull) {
          str(" nonnull")
        }
        str(" ")
        str(deref)
        str("(")
        str(size)
        str(")")
        str(" ")
        genJustVal(v)
      case _ =>
        genVal(v)
    }
  }

  private[codegen] def genOp(op: nir.Op)(implicit sb: ShowBuilder): Unit = {
    import sb._
    op match {
      case nir.Op.Extract(aggr, indexes) =>
        str("extractvalue ")
        genVal(aggr)
        str(", ")
        rep(indexes, sep = ", ")(str)
      case nir.Op.Insert(aggr, value, indexes) =>
        str("insertvalue ")
        genVal(aggr)
        str(", ")
        genVal(value)
        str(", ")
        rep(indexes, sep = ", ")(str)
      case nir.Op.Bin(opcode, ty, l, r) =>
        val bin = opcode match {
          case nir.Bin.Iadd => "add"
          case nir.Bin.Isub => "sub"
          case nir.Bin.Imul => "mul"
          case _            => opcode.toString.toLowerCase
        }
        str(bin)
        str(" ")
        genVal(l)
        str(", ")
        genJustVal(r)
      case nir.Op.Comp(opcode, ty, l, r) =>
        val cmp = opcode match {
          case nir.Comp.Ieq => "icmp eq"
          case nir.Comp.Ine => "icmp ne"
          case nir.Comp.Ult => "icmp ult"
          case nir.Comp.Ule => "icmp ule"
          case nir.Comp.Ugt => "icmp ugt"
          case nir.Comp.Uge => "icmp uge"
          case nir.Comp.Slt => "icmp slt"
          case nir.Comp.Sle => "icmp sle"
          case nir.Comp.Sgt => "icmp sgt"
          case nir.Comp.Sge => "icmp sge"
          case nir.Comp.Feq => "fcmp oeq"
          case nir.Comp.Fne => "fcmp une"
          case nir.Comp.Flt => "fcmp olt"
          case nir.Comp.Fle => "fcmp ole"
          case nir.Comp.Fgt => "fcmp ogt"
          case nir.Comp.Fge => "fcmp oge"
        }
        str(cmp)
        str(" ")
        genVal(l)
        str(", ")
        genJustVal(r)
      case nir.Op.Conv(conv, ty, v) =>
        genConv(conv, v.ty, ty)
        str(" ")
        genVal(v)
        str(" to ")
        genType(ty)
      case nir.Op.Fence(memoryOrder) =>
        str("fence ")
        genMemoryOrder(memoryOrder)

      case op =>
        unsupported(op)
    }
  }

  private def genMemoryOrder(
      value: nir.MemoryOrder
  )(implicit sb: ShowBuilder): Unit = {
    import sb._
    str(value match {
      case nir.MemoryOrder.Unordered => "unordered"
      case nir.MemoryOrder.Monotonic => "monotonic"
      case nir.MemoryOrder.Acquire   => "acquire"
      case nir.MemoryOrder.Release   => "release"
      case nir.MemoryOrder.AcqRel    => "acq_rel"
      case nir.MemoryOrder.SeqCst    => "seq_cst"
    })
  }

  private[codegen] def genNext(
      next: nir.Next
  )(implicit sb: ShowBuilder): Unit = {
    import sb._
    next match {
      case nir.Next.Case(v, next) =>
        genVal(v)
        str(", label %")
        genLocal(next.id)
        str(".0")
      case nir.Next.Unwind(nir.Val.Local(exc, _), _) =>
        str("label %_")
        str(exc.id)
        str(".landingpad")
      case next =>
        str("label %")
        genLocal(next.id)
        str(".0")
    }
  }

  private[codegen] def genConv(
      conv: nir.Conv,
      fromType: nir.Type,
      toType: nir.Type
  )(implicit
      sb: ShowBuilder
  ): Unit = conv match {
    case nir.Conv.ZSizeCast | nir.Conv.SSizeCast =>
      val fromSize = fromType match {
        case nir.Type.Size =>
          platform.sizeOfPtrBits
        case i: nir.Type.FixedSizeI =>
          i.width
        case o =>
          unsupported(o)
      }

      val toSize = toType match {
        case nir.Type.Size =>
          platform.sizeOfPtrBits
        case i: nir.Type.FixedSizeI =>
          i.width
        case o =>
          unsupported(o)
      }

      val castOp =
        if (fromSize == toSize) "bitcast"
        else if (fromSize > toSize) "trunc"
        else if (conv == nir.Conv.ZSizeCast) "zext"
        else "sext"

      sb.str(castOp)

    case o => sb.str(o.show)
  }

  private[codegen] def genAttr(attr: nir.Attr)(implicit sb: ShowBuilder): Unit =
    sb.str(attr.show)

}
