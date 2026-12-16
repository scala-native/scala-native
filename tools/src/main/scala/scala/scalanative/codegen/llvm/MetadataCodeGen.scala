package scala.scalanative
package codegen
package llvm

import scala.collection.mutable

import scala.scalanative.linker.{
  ArrayRef, ClassRef, ReachabilityAnalysis, ScopeRef, TraitRef
}
import scala.scalanative.nir.Defn.Define.DebugInfo
import scala.scalanative.nir.SourceFile.Relative
import scala.scalanative.util.unsupported

/** Debug information, built into the module's metadata.
 *
 *  Nodes are numbered in the order this code meets them, each before the nodes
 *  it refers to: a node is reserved, then the nodes it refers to are built,
 *  then it is defined, unless an equal node exists, which is used instead. A
 *  composite type is recognized as known from its fields but its elements,
 *  before its elements are built. A type met again while it is being built is a
 *  cycle: a pointer to it refers to the node not defined yet, and is a node of
 *  its own.
 */
// scalafmt: { maxColumn = 100}
private[codegen] trait MetadataCodeGen { self: AbstractCodeGen =>
  import self.meta.platform

  import MetadataCodeGen._

  final val generateDebugMetadata = self.meta.config.sourceLevelDebuggingConfig.enabled
  final val generateLocalVariables =
    self.meta.config.sourceLevelDebuggingConfig.generateLocalVariables

  /* Without optimizations LLVM tracks a `llvm.dbg.value` only until the
   * register holding it is reused, so most locals are unavailable to the
   * debugger a few instructions later. Like clang at -O0, keep every named
   * value in a stack slot described with `llvm.dbg.declare` instead.
   */
  final val spillLocalVariables = self.meta.buildConfig.isDebuggerBuild

  /** Named values of the function being generated that live in a stack slot, with the type of their
   *  slot.
   */
  protected val spilledLocals = mutable.LinkedHashMap.empty[nir.Local, nir.Type]

  /** Names of the `var`s of the function being generated, see
   *  [[DebugVariables.mutableVariableNames]].
   */
  protected var mutableVariableNames = Set.empty[nir.LocalName]

  private def namesMutableVariable(id: nir.Local, debugInfo: DebugInfo): Boolean =
    mutableVariableNames.nonEmpty &&
      debugInfo.localNames.get(id).exists(mutableVariableNames.contains)

  protected def collectLocalVariables(insts: Seq[nir.Inst], debugInfo: DebugInfo): Unit =
    if (generateLocalVariables) {
      mutableVariableNames = DebugVariables.mutableVariableNames(insts, debugInfo.localNames)
      def spill(id: nir.Local, ty: nir.Type): Unit =
        if (debugInfo.localNames.contains(id) && canHaveDebugValue(ty))
          spilledLocals(id) = ty
      val it = insts.iterator
      if (spillLocalVariables) while (it.hasNext) it.next() match {
        case nir.Inst.Label(_, params) =>
          val paramsIt = params.iterator
          while (paramsIt.hasNext) {
            val nir.Val.Local(id, ty) = paramsIt.next(): @unchecked
            spill(id, ty)
          }
        // Described by its own alloca
        case nir.Inst.Let(_, _: nir.Op.Stackalloc, _)                                   => ()
        case nir.Inst.Let(id, _: nir.Op.Copy, _) if namesMutableVariable(id, debugInfo) => ()
        case nir.Inst.Let(id, op, _) => spill(id, op.resty)
        case _                       => ()
      }
    }

  protected def clearLocalVariables(): Unit = {
    spilledLocals.clear()
    spillSlots.clear()
    mutableVariableNames = Set.empty
  }

  /** Allocates the slots of the spilled locals, to be called at the start of the entry block. Slots
   *  are zeroed: a debugger can read them before the value is defined.
   */
  protected def genSpillSlots(): Unit =
    spilledLocals.foreach {
      case (id, ty) =>
        val t = llvmType(ty)
        val slot = spillSlot(id)
        functionBuilder.alloca(t, slot)
        functionBuilder.store(ir.Value.const(moduleBuilder.constants.zero(t)), ir.Value.local(slot))
    }

  private val spillSlots = new ir.LongIntMap()

  /** The stack slot of a spilled local, `%_<id>.dbg`. */
  private def spillSlot(id: nir.Local): ir.LocalId = {
    val known = spillSlots.get(id.id)
    if (known >= 0) ir.LocalId(known)
    else {
      val slot = functionBuilder.newLocal(
        moduleBuilder.types.ptr,
        nirName(id.id, ".dbg")
      )
      spillSlots(id.id) = slot.raw
      slot
    }
  }

  def sourceCodeCache: SourceCodeCache

  private def canHaveDebugValue(ty: nir.Type) = ty match {
    case nir.Type.Unit | nir.Type.Nothing => false
    case _                                => true
  }

  /** Named metadata, if debug metadata is generated. */
  def dbg(name: String)(values: ir.MetadataRef*): Unit =
    if (generateDebugMetadata) moduleBuilder.namedMetadata(name, values: _*)

  /** Gives the last instruction the location, if debug metadata is generated. */
  def dbgLocation(pos: nir.SourcePosition, scopeId: nir.ScopeId): Unit =
    if (generateDebugMetadata) functionBuilder.setDebugLoc(toDILocation(pos, scopeId))

  def dbgLocalValue(id: nir.Local, ty: nir.Type, argIdx: Option[Int] = None)(
      srcPosition: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): Unit = createVarDebugInfo(isVar = false, argIdx = argIdx)(id, ty, srcPosition, scopeId)

  /** A named copy: a `val` bound to a constant or to a cast. The value is inlined into its uses,
   *  but is a local variable all the same.
   */
  def dbgLocalCopy(id: nir.Local, ty: nir.Type)(
      srcPosition: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): Unit =
    if (!namesMutableVariable(id, debugInfo)) dbgLocalValue(id, ty)(srcPosition, scopeId)

  def dbgLocalVariable(id: nir.Local, ty: nir.Type)(
      srcPosition: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): Unit = createVarDebugInfo(isVar = true, argIdx = None)(id, ty, srcPosition, scopeId)

  private def createVarDebugInfo(
      isVar: Boolean,
      argIdx: Option[Int]
  )(id: nir.Local, ty: nir.Type, srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit =
    if (generateLocalVariables && canHaveDebugValue(ty)) {
      debugInfo.localNames.get(id).foreach { localName =>
        val flags = if (localName == "this") ir.DIFlags.Artificial else ir.DIFlags.Zero

        def description(): ir.MetadataRef = {
          val v = functionBuilder.metadata.reserve()
          val retained = defnScopes.retained
          retained += v
          val scope = defnScopes.toDIScope(scopeId)
          val file = toDIFile(srcPosition)
          val tpe = toMetadataType(ty)
          val node = ir.MetadataNode.DILocalVariable(
            name = localName,
            arg = argIdx.fold(ir.MetadataNode.Absent)(_.toLong),
            scope = scope,
            file = file,
            line = toDILine(srcPosition.line),
            tpe = tpe,
            flags = flags
          )
          val r = functionBuilder.metadata.uniqueAt(v, node)
          // An equal variable is described, and retained already
          if (r != v) retained.remove(retained.size - 1)
          r
        }

        def localAsMetadata(v: ir.Value): ir.Value = ir.Value.metadata(
          if (v.isLocal) functionBuilder.metadata.unique(ir.MetadataNode.LocalAsMD(v.local))
          else moduleBuilder.metadata.value(v)
        )

        if (isVar) {
          val address = localAsMetadata(value(nir.Val.Local(id, nir.Type.Ptr)))
          `llvm.dbg.declare`(address, description(), srcPosition, scopeId)
        } else
          spilledLocals.get(id) match {
            case Some(slotTy) =>
              val slot = spillSlot(id)
              functionBuilder.store(value(nir.Val.Local(id, slotTy)), ir.Value.local(slot))
              val address = localAsMetadata(ir.Value.local(slot))
              `llvm.dbg.declare`(address, description(), srcPosition, scopeId)
            case None =>
              val address = localAsMetadata(value(nir.Val.Local(id, ty)))
              `llvm.dbg.value`(address, description(), srcPosition, scopeId)
          }
      }
    }

  private def `llvm.dbg.value`(
      address: ir.Value,
      description: ir.MetadataRef,
      pos: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): Unit = dbgIntrinsic(dbgValue, address, description, pos, scopeId)

  private def `llvm.dbg.declare`(
      address: ir.Value,
      description: ir.MetadataRef,
      pos: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): Unit = dbgIntrinsic(dbgDeclare, address, description, pos, scopeId)

  private def dbgIntrinsic(
      intrinsic: ir.GlobalId,
      address: ir.Value,
      description: ir.MetadataRef,
      pos: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): Unit = {
    functionBuilder.call(
      intrinsic,
      ir.Values(address, ir.Value.metadata(description), ir.Value.metadata(emptyExpression))
    )
    dbgLocation(pos, scopeId)
  }

  private lazy val emptyExpression =
    moduleBuilder.metadata.unique(ir.MetadataNode.DIExpression(Array.emptyLongArray))

  private lazy val dbgIntrinsicType = {
    val metadata = moduleBuilder.types.metadata
    moduleBuilder.types.function(
      moduleBuilder.types.void,
      ir.TypeIds(metadata, metadata, metadata),
      varargs = false
    )
  }

  /** The intrinsics describing local variables, declared with the prelude. */
  protected lazy val dbgDeclare: ir.GlobalId =
    moduleBuilder.function("llvm.dbg.declare", dbgIntrinsicType)
  protected lazy val dbgValue: ir.GlobalId =
    moduleBuilder.function("llvm.dbg.value", dbgIntrinsicType)

  // Compile units, in the order of the hash map the code generator kept them in
  private val compileUnits = mutable.Map.empty[DICompileUnit, ir.MetadataRef]

  def compilationUnits: Seq[ir.MetadataRef] = compileUnits.values.toSeq

  def toDIFile(pos: nir.SourcePosition): ir.MetadataRef = {
    val (filename, directory) = fileNames(pos)
    moduleBuilder.metadata.unique(ir.MetadataNode.DIFile(filename, directory))
  }

  private def fileNames(pos: nir.SourcePosition): (String, String) =
    Some(pos.source)
      .flatMap {
        case source: Relative => sourceCodeCache.findSources(source, pos)
        case _                => None
      }
      .map(sourcePath => (sourcePath.getFileName().toString(), sourcePath.getParent().toString()))
      .getOrElse(("unknown", "unknown"))

  private def compileUnit(pos: nir.SourcePosition, isOptimized: Boolean): ir.MetadataRef = {
    val cu = moduleBuilder.metadata.reserve()
    val file = toDIFile(pos)
    val (filename, directory) = fileNames(pos)
    val key = DICompileUnit(DIFile(filename, directory), Producer, isOptimized)
    compileUnits.get(key) match {
      case Some(known) =>
        moduleBuilder.metadata.release(cu)
        known
      case None =>
        moduleBuilder.metadata.define(
          cu,
          ir.MetadataNode
            .DICompileUnit(ir.DW.LANG_C_plus_plus, file, Producer, isOptimized, ir.DW.FullDebug),
          distinct = true
        )
        compileUnits(key) = cu
        cu
    }
  }

  /** The debug location, in the function's table. */
  def toDILocation(pos: nir.SourcePosition, scopeId: nir.ScopeId): ir.DebugLocId = {
    val loc = functionBuilder.reserveDebugLoc()
    val scope = defnScopes.toDIScope(scopeId)
    functionBuilder.debugLocAt(loc, toDILine(pos.line), toDIColumn(pos.column), scope)
  }

  // Types

  // The types built, by normalized type
  private val diTypes = mutable.HashMap.empty[nir.Type, ir.MetadataRef]
  // The types being built
  private var backtrace = List.empty[(nir.Type, ir.MetadataRef)]
  // Pointers to types made while they were being built
  private val delayedPointers = mutable.HashMap.empty[nir.Type, ir.MetadataRef]
  // Composite types, by all their fields but the elements
  private val composites = mutable.HashMap.empty[CompositeKey, ir.MetadataRef]
  private val namedTypes = mutable.HashMap.empty[String, ir.MetadataRef]

  private def sizeInBits(bytes: Long): Long = (bytes.toInt * 8).toLong

  private def derived(
      tag: Int,
      baseType: ir.MetadataRef,
      size: Long = ir.MetadataNode.Absent,
      offset: Long = ir.MetadataNode.Absent,
      name: String = null,
      scope: ir.MetadataRef = ir.MetadataRef.None,
      file: ir.MetadataRef = ir.MetadataRef.None,
      line: Long = ir.MetadataNode.Absent,
      flags: ir.DIFlags = ir.DIFlags.Zero,
      extraData: ir.MetadataRef = ir.MetadataRef.None
  ) = ir.MetadataNode.DIDerivedType(
    tag,
    name,
    scope,
    file,
    line,
    baseType,
    size,
    offset,
    flags,
    extraData
  )

  /** A derived type: numbered, then its fields built, then defined. */
  private def derivedType(build: => ir.MetadataNode.DIDerivedType): ir.MetadataRef = {
    val r = moduleBuilder.metadata.reserve()
    moduleBuilder.metadata.uniqueAt(r, build)
  }

  /** A basic type, or the typedef of one. */
  private def basicType(ty: nir.Type): ir.MetadataRef = {
    import nir.Type._
    val name = ty.show
    val nameCapitalize = name.head.toUpper.toString + name.tail
    def basic = ir.MetadataNode.DIBasicType(
      name = nameCapitalize,
      size = sizeInBits(MemoryLayout.sizeOf(ty)),
      align = sizeInBits(MemoryLayout.alignmentOf(ty)),
      encoding = ty match {
        case Bool           => ir.DW.ATE_boolean
        case Float | Double => ir.DW.ATE_float
        case Ptr            => ir.DW.ATE_address
        case Char           => ir.DW.ATE_UTF
        case _              => ir.DW.ATE_signed
      }
    )
    ty match {
      // Debuggers show an 8-bit integer as a C character. The typedef gives
      // them a name to format as a number instead, see ScalaNativeLLDBFormatter.py
      case Byte =>
        derivedType(
          derived(
            ir.DW.TAG_typedef,
            baseType = moduleBuilder.metadata.unique(basic),
            name = "scala.Byte"
          )
        )
      case Char | Short | Int | Long | Size | Float | Double | Bool | Ptr =>
        moduleBuilder.metadata.unique(basic)
      case _ => unsupported(ty)
    }
  }

  protected def toFunctionMetadataType(ty: nir.Type): ir.MetadataRef = ty match {
    case nir.Type.Unit => ir.MetadataRef.None
    case _             => toMetadataType(ty)
  }

  protected def toMetadataType(ty: nir.Type, underlyingType: Boolean = false): ir.MetadataRef = {
    val tpe = nir.Type.normalize(ty)
    tpe match {
      case _: nir.Type.RefKind if !underlyingType =>
        val pointer = moduleBuilder.metadata.reserve()
        val (base, delayed) = underlying(tpe)
        val node =
          derived(ir.DW.TAG_pointer_type, baseType = base, size = sizeInBits(platform.sizeOfPtr))
        if (!delayed) moduleBuilder.metadata.uniqueAt(pointer, node)
        else
          delayedPointers.get(tpe) match {
            case Some(known) =>
              moduleBuilder.metadata.release(pointer)
              known
            case None =>
              moduleBuilder.metadata.define(pointer, node)
              delayedPointers(tpe) = pointer
              pointer
          }
      case _ => underlying(tpe)._1
    }
  }

  /** The type, and whether it is still being built. */
  private def underlying(tpe: nir.Type): (ir.MetadataRef, Boolean) =
    diTypes.get(tpe) match {
      case Some(known) => (known, false)
      case None        =>
        backtrace.collectFirst { case (t, r) if t == tpe => r } match {
          case Some(building) => (building, true)
          case None           => (generateMetadataType(tpe), false)
        }
    }

  /** A composite type: numbered, then its fields but the elements built. If an equal type exists,
   *  that one; else its elements are built and it is defined. `building` is the type it describes.
   */
  private def compositeType(
      tag: Int,
      building: nir.Type = null,
      size: Long = ir.MetadataNode.Absent,
      name: String = null,
      identifier: String = null,
      scope: => ir.MetadataRef = ir.MetadataRef.None,
      file: => ir.MetadataRef = ir.MetadataRef.None,
      line: Long = ir.MetadataNode.Absent,
      flags: ir.DIFlags = ir.DIFlags.Zero,
      baseType: => ir.MetadataRef = ir.MetadataRef.None
  )(elements: ir.MetadataRef => Seq[ir.MetadataRef]): ir.MetadataRef = {
    val r = moduleBuilder.metadata.reserve()
    val scopeRef = scope
    val fileRef = file
    val baseRef = baseType
    val key = CompositeKey(tag, size, name, identifier, scopeRef, fileRef, line, flags, baseRef)
    composites.get(key) match {
      case Some(known) =>
        moduleBuilder.metadata.release(r)
        known
      case None =>
        composites(key) = r
        if (building != null) backtrace = (building, r) :: backtrace
        val elems =
          try {
            val tuple = moduleBuilder.metadata.reserve()
            val es = elements(r)
            moduleBuilder.metadata.uniqueAt(
              tuple,
              ir.MetadataNode.Tuple(ir.MetadataRefs(es: _*), isInline = false)
            )
          } finally if (building != null) backtrace = backtrace.tail
        val node = ir.MetadataNode.DICompositeType(
          tag,
          name,
          identifier,
          scopeRef,
          fileRef,
          line,
          size,
          elems,
          flags,
          baseRef,
          ir.MetadataRef.None
        )
        moduleBuilder.metadata.define(r, node, distinct = scopeRef.isDefined || identifier != null)
    }
  }

  private def cachedByName(name: String)(create: String => ir.MetadataRef): ir.MetadataRef =
    namedTypes.get(name) match {
      case Some(known) => known
      case None        =>
        val r = create(name)
        namedTypes(name) = r
        r
    }

  private lazy val BasicMonitorObjectType =
    nir.Global.Top("scala.scalanative.runtime.monitor.BasicMonitor$")

  private def ObjectMonitorUnionType: ir.MetadataRef =
    cachedByName("scala.scalanative.runtime.ObjectMonitorUnion") { name =>
      implicit def analysis: ReachabilityAnalysis.Result = meta.analysis
      val ClassRef(basicMonitorClass) = BasicMonitorObjectType: @unchecked
      compositeType(
        ir.DW.TAG_union_type,
        name = name,
        size = sizeInBits(platform.sizeOfPtr),
        file = toDIFile(basicMonitorClass.position),
        flags = ir.DIFlags.Artificial
      ) { _ =>
        Seq(
          derivedType(
            derived(
              ir.DW.TAG_member,
              name = "thinLock",
              baseType = basicType(nir.Type.Size),
              size = sizeInBits(platform.sizeOfPtr)
            )
          ),
          derivedType(
            derived(
              ir.DW.TAG_member,
              name = "fatLock",
              baseType = toMetadataType(nir.Rt.RuntimeObjectMonitor),
              size = sizeInBits(platform.sizeOfPtr)
            )
          )
        )
      }
    }

  private def ObjectHeaderType: ir.MetadataRef =
    cachedByName("scala.scalanative.runtime.ObjectHeader") { name =>
      import meta.layouts.ObjectHeader.{layout, size, _}
      compositeType(
        ir.DW.TAG_structure_type,
        name = name,
        size = sizeInBits(size),
        flags = ir.DIFlags.Artificial
      ) { headerRef =>
        MemoryLayout(layout.tys).tys.zipWithIndex.map {
          case (MemoryLayout.PositionedType(ty, offset), idx) =>
            val name = idx match {
              case RttiIdx     => "class"
              case LockWordIdx => "objectMonitor"
            }
            derivedType {
              val baseType = idx match {
                case RttiIdx if meta.usesCompactClassRefs =>
                  toMetadataType(nir.Type.Long)
                case RttiIdx     => toMetadataType(nir.Rt.Class)
                case LockWordIdx => ObjectMonitorUnionType
              }
              derived(
                ir.DW.TAG_member,
                name = name,
                baseType = baseType,
                size = sizeInBits(MemoryLayout.sizeOf(ty)),
                offset = sizeInBits(offset),
                scope = headerRef
              )
            }
        }
      }
    }

  private def ArrayHeaderType: ir.MetadataRef =
    cachedByName("scala.scalanative.runtime.ArrayHeader") { name =>
      import meta.layouts.ArrayHeader.{layout, size, _}
      compositeType(ir.DW.TAG_structure_type, name = name, size = sizeInBits(size)) { headerRef =>
        val objectHeader = derivedType(
          derived(
            ir.DW.TAG_inheritance,
            baseType = ObjectHeaderType,
            size = sizeInBits(meta.layouts.ObjectHeader.size)
          )
        )
        objectHeader +:
          MemoryLayout(layout.tys).tys.zipWithIndex
            .drop(meta.layouts.ObjectHeader.layout.tys.size)
            .map {
              case (MemoryLayout.PositionedType(ty, offset), idx) =>
                val name = idx match {
                  case LengthIdx => "length"
                  case StrideIdx => "stride"
                }
                derivedType(
                  derived(
                    ir.DW.TAG_member,
                    name = name,
                    baseType = toMetadataType(ty),
                    size = sizeInBits(MemoryLayout.sizeOf(ty)),
                    offset = sizeInBits(offset),
                    scope = headerRef
                  )
                )
            }
      }
    }

  private def generateMetadataType(ty: nir.Type): ir.MetadataRef = {
    import nir.Type._
    implicit def analysis: ReachabilityAnalysis.Result = meta.analysis
    val generated = ty match {
      case nir.Type.Unit    => toMetadataType(nir.Rt.BoxedUnit)
      case StructValue(tys) =>
        compositeType(
          ir.DW.TAG_structure_type,
          building = ty,
          size = sizeInBits(MemoryLayout.sizeOf(ty))
        ) { structRef =>
          MemoryLayout(tys).tys.zipWithIndex.map {
            case (MemoryLayout.PositionedType(ty, offset), idx) =>
              derivedType(
                derived(
                  ir.DW.TAG_member,
                  name = s"_$idx",
                  baseType = toMetadataType(ty),
                  scope = structRef,
                  size = sizeInBits(MemoryLayout.sizeOf(ty)),
                  offset = sizeInBits(offset)
                )
              )
          }
        }

      case ArrayValue(elemTy, n) =>
        compositeType(
          ir.DW.TAG_array_type,
          building = ty,
          baseType = toMetadataType(elemTy),
          size = sizeInBits(MemoryLayout.sizeOf(ty))
        )(_ =>
          Seq(
            moduleBuilder.metadata.unique(
              ir.MetadataNode.DISubrange(count = n.toLong, lowerBound = 0L)
            )
          )
        )

      case ty: nir.Type.ValueKind => basicType(ty)

      case ArrayRef(componentCls, _) =>
        val ClassRef(arrayClass) = nir.Rt.GenericArray: @unchecked
        val componentName = componentCls match {
          case ref: nir.Type.RefKind => ref.className.id
          case ty                    => ty.show
        }
        val headerSize = sizeInBits(meta.layouts.ArrayHeader.size)
        compositeType(
          ir.DW.TAG_class_type,
          building = ty,
          name = s"scala.Array[$componentName]",
          file = toDIFile(arrayClass.position),
          identifier = ty.mangle,
          size = headerSize,
          flags = ir.DIFlags.Artificial | ir.DIFlags.TypePassByReference | ir.DIFlags.NonTrivial
        ) { structRef =>
          Seq(
            derivedType(
              derived(
                ir.DW.TAG_inheritance,
                baseType = ArrayHeaderType,
                scope = structRef,
                name = "header",
                size = headerSize
              )
            ),
            derivedType(
              derived(
                ir.DW.TAG_member,
                name = "values",
                offset = headerSize,
                scope = structRef,
                baseType = compositeType(
                  ir.DW.TAG_array_type,
                  scope = structRef,
                  baseType = toMetadataType(componentCls)
                )(_ => Nil)
              )
            )
          )
        }

      case ScopeRef(cls) =>
        val (fieldsLayout, clsParent, traits) = cls.name match {
          case ClassRef(clazz) => (meta.layout.get(clazz), clazz.parent, clazz.traits)
          case TraitRef(clazz) => (None, None, clazz.traits)
          case _               => util.unreachable
        }
        compositeType(
          ir.DW.TAG_class_type,
          building = ty,
          name = cls.name.id,
          identifier = cls.name.mangle,
          file = toDIFile(cls.position),
          line = toDILine(cls.position.line),
          size = fieldsLayout.fold(ir.MetadataNode.Absent)(l => sizeInBits(l.size)),
          flags = ir.DIFlags.ObjectPointer | ir.DIFlags.NonTrivial
        ) { clsRef =>
          val parent: Option[() => ir.MetadataRef] =
            clsParent.map(cls => () => toMetadataType(cls.ty, underlyingType = true)).orElse {
              if (cls.name == nir.Rt.Object.name) Some(() => ObjectHeaderType)
              else None
            }
          val bases =
            parent.toList ++ traits.map(cls => () => toMetadataType(cls.ty, underlyingType = true))
          val inheritance = bases.map { baseType =>
            derivedType(
              derived(
                ir.DW.TAG_inheritance,
                baseType = baseType(),
                scope = clsRef,
                flags = ir.DIFlags.Public,
                extraData = moduleBuilder.metadata.value(
                  ir.Value.const(moduleBuilder.constants.int(moduleBuilder.types.i32, 0))
                )
              )
            )
          }

          val fields = fieldsLayout.fold(List.empty[ir.MetadataRef]) { layout =>
            val offsets = layout.layout.fieldOffsets
            val parentFieldsCount = clsParent.map(meta.layout(_).entries.size)
            layout.entries
              .zip(offsets)
              .drop(parentFieldsCount.getOrElse(0))
              .map {
                case (field, offset) =>
                  val ty = field.ty
                  val (name, flags) = field.name.sig.unmangled match {
                    case nir.Sig.Field(id, scope) => id -> sigAccessibilityFlags(scope)
                    case nir.Sig.Generated(id)    => id -> ir.DIFlags.Artificial
                    case nir.Sig.Extern(id)       => id -> ir.DIFlags.Zero
                    case other                    => scala.scalanative.util.unsupported(other)
                  }
                  derivedType {
                    val baseType = toMetadataType(field.ty)
                    derived(
                      ir.DW.TAG_member,
                      name = name,
                      scope = clsRef,
                      file = toDIFile(field.position),
                      line = toDILine(field.position.line),
                      offset = sizeInBits(offset),
                      baseType = baseType,
                      size = sizeInBits(MemoryLayout.sizeOf(ty)),
                      flags = flags
                    )
                  }
              }
              .toList
          }
          inheritance ::: fields
        }

      case Null | Nothing => basicType(Ptr)

      case other =>
        throw new NotImplementedError(s"No idea how to dwarfise ${other.getClass().getName} $other")
    }
    diTypes(ty) = generated
    generated
  }

  private[llvm] def sigAccessibilityFlags(scope: nir.Sig.Scope): ir.DIFlags = scope match {
    case nir.Sig.Scope.Public           => ir.DIFlags.Public
    case nir.Sig.Scope.PublicStatic     => ir.DIFlags.Public | ir.DIFlags.StaticMember
    case _: nir.Sig.Scope.Private       => ir.DIFlags.Private
    case _: nir.Sig.Scope.PrivateStatic => ir.DIFlags.Private | ir.DIFlags.StaticMember
  }

  /** The scopes of the function being generated. */
  class DefnScopes(val defn: nir.Defn.Define) {
    private val scopes = mutable.Map.empty[nir.ScopeId, ir.MetadataRef]

    /** The local variables described, see [[retainLocalVariables]] */
    val retained = mutable.ArrayBuffer.empty[ir.MetadataRef]

    private var subprogram = ir.MetadataRef.None
    private var subprogramNode: ir.MetadataNode.DISubprogram = _

    /** Numbers the subprogram, to refer to it before it is built. */
    def reserveSubprogram(): ir.MetadataRef = {
      if (subprogram.isNone) subprogram = functionBuilder.metadata.reserve()
      subprogram
    }

    /** The subprogram, built when first referred to. */
    def getDISubprogramScope: ir.MetadataRef = {
      reserveSubprogram()
      if (subprogramNode eq null) defineSubprogram()
      subprogram
    }

    /** Makes the subprogram retain its local variables, once all are described. Nodes referring to
     *  the subprogram are merged only once it is defined, so it is defined first and retains them
     *  last.
     */
    def retainLocalVariables(): Unit =
      if ((subprogramNode ne null) && retained.nonEmpty) {
        val retainedNodes = functionBuilder.metadata.unique(
          ir.MetadataNode.Tuple(ir.MetadataRefs(retained.toSeq: _*), isInline = false)
        )
        functionBuilder.metadata.redefine(
          subprogram,
          subprogramNode.copy(retainedNodes = retainedNodes)
        )
      }

    private def defineSubprogram(): Unit = {
      val pos = defn.pos
      val isOptimized = defn.attrs.opt == nir.Attr.DidOpt
      val linkageName = (defn.name: nir.Global) match {
        case nir.Global.None =>
          unsupported(defn.name)
        case nir.Global.Member(_, sig) if sig.isExtern && !defn.isExternRedirect =>
          val nir.Sig.Extern(id) = sig.unmangled: @unchecked
          id
        case _ =>
          // We add an extra `_` to match the procedure names
          // generated without debug information.
          // This makes demangling work regardless of the debug setting
          "__S" + defn.name.mangle
      }
      val ownerName = defn.name.owner.id

      // On Windows stack traces are resolved from embedded DWARF (__SM linkage
      // names). DISubprogram names are fully qualified so SymbolFormatter can
      // recover the class name when file:line is missing from the DIE.
      val useFQCName = meta.buildConfig.targetsWindows
      def fqcn(methodName: String) = s"$ownerName.$methodName"
      def maybeFQCName(methodName: String) = if (useFQCName) fqcn(methodName) else methodName
      def methodNameInfo(sig: nir.Sig.Unmangled): (String, ir.DIFlags) = sig match {
        case nir.Sig.Extern(id)           => id -> ir.DIFlags.Zero
        case nir.Sig.Method(id, _, scope) => maybeFQCName(id) -> sigAccessibilityFlags(scope)
        case nir.Sig.Duplicate(of, _)     => methodNameInfo(of.unmangled)
        case nir.Sig.Clinit               => "<clinit>" -> ir.DIFlags.Private
        case nir.Sig.Generated(id)        => maybeFQCName(id) -> ir.DIFlags.Artificial
        case nir.Sig.Ctor(_)              => maybeFQCName("<init>") -> ir.DIFlags.Zero
        case nir.Sig.Proxy(id, _)         => maybeFQCName(id) -> ir.DIFlags.Zero
        case _: nir.Sig.Field             => util.unreachable
      }
      val nir.Type.Function(argtys, retty) = defn.ty: @unchecked
      val (name, flags) = methodNameInfo(defn.name.sig.unmangled)

      val unit = compileUnit(pos, isOptimized)
      val file = toDIFile(pos)
      val tpe = {
        val subroutine = moduleBuilder.metadata.reserve()
        val types = moduleBuilder.metadata.reserve()
        val ret = toFunctionMetadataType(retty)
        val args = argtys.map(toMetadataType(_))
        val typesRef = moduleBuilder.metadata.uniqueAt(
          types,
          ir.MetadataNode.Tuple(ir.MetadataRefs(ret +: args: _*), isInline = false)
        )
        moduleBuilder.metadata.uniqueAt(subroutine, ir.MetadataNode.DISubroutineType(typesRef))
      }
      val line = toDILine(pos.line)
      subprogramNode = ir.MetadataNode.DISubprogram(
        name = name,
        linkageName = linkageName,
        scope = unit,
        file = file,
        line = line,
        tpe = tpe,
        // For a debugger: the line of the prologue, where a breakpoint on
        // the function stops
        scopeLine = if (generateLocalVariables) line else ir.MetadataNode.Absent,
        unit = unit,
        flags = flags,
        spFlags = ir.DISPFlags.Definition,
        retainedNodes = ir.MetadataRef.None
      )
      functionBuilder.metadata.define(subprogram, subprogramNode, distinct = true)
    }

    def toDIScope(scopeId: nir.ScopeId): ir.MetadataRef =
      if (scopeId.isTopLevel) getDISubprogramScope
      else
        scopes.get(scopeId) match {
          case Some(known) => known
          case None        =>
            val r = toDILexicalBlock(scopeId)
            scopes(scopeId) = r
            r
        }

    // A lexical block equal to another is that block
    private val lexicalBlocks =
      mutable.HashMap.empty[(ir.MetadataRef, ir.MetadataRef, Long, Long), ir.MetadataRef]

    private def toDILexicalBlock(scopeId: nir.ScopeId): ir.MetadataRef = {
      val scope = defn.debugInfo.lexicalScopeOf(scopeId)
      val srcPosition = scope.srcPosition
      val r = functionBuilder.metadata.reserve()
      val parent = toDIScope(scope.parent)
      val file = toDIFile(srcPosition)
      val line = toDILine(srcPosition.line)
      val column = toDIColumn(srcPosition.column)
      val key = (parent, file, line, column)
      lexicalBlocks.get(key) match {
        case Some(known) =>
          functionBuilder.metadata.release(r)
          known
        case None =>
          functionBuilder.metadata.define(
            r,
            ir.MetadataNode.DILexicalBlock(parent, file, line, column),
            distinct = true
          )
          lexicalBlocks(key) = r
          r
      }
    }
  }
}

private[codegen] object MetadataCodeGen {
  final val Producer = "Scala Native"
  final val DWARF_VERSION = 4
  final val DEBUG_INFO_VERSION = 3
  final val PIC_LEVEL = 2
  final val PIE_LEVEL = 2

  // Module flag behaviors
  final val ModFlagWarning = 2
  final val ModFlagMax = 7
  final val ModFlagMin = 8

  private final val PositionLimit = 65535
  def toDILine(line: Int): Long = PositionLimit.min(line + 1).toLong
  def toDIColumn(column: Int): Long = PositionLimit.min(column + 1).toLong

  /* Keys of the map of compile units, named and shaped as the nodes the code
   * generator described them with before: their hashes decide the order of
   * `llvm.dbg.cu`.
   */
  final case class DIFile(filename: String, directory: String)
  final case class DICompileUnit(file: DIFile, producer: String, isOptimized: Boolean)

  final case class CompositeKey(
      tag: Int,
      size: Long,
      name: String,
      identifier: String,
      scope: ir.MetadataRef,
      file: ir.MetadataRef,
      line: Long,
      flags: ir.DIFlags,
      baseType: ir.MetadataRef
  )
}
