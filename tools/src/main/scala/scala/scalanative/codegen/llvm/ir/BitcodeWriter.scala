// scalafmt: { maxColumn = 120 }
package scala.scalanative.codegen.llvm.ir

import java.io.OutputStream

/** Writes a [[Module]] as LLVM bitcode, readable by LLVM 15 and every later release.
 *
 *  The records and the order of values follow LLVM's own writer (`BitcodeWriter.cpp`, `ValueEnumerator.cpp`): types,
 *  attribute groups, globals, module constants, module metadata, then one block per function body with its constants,
 *  its metadata (the function's partition) and its instructions, then a value symbol table of the function blocks and
 *  the string table of global names. Operands are relative to the instruction. Record forms are those LLVM 17 writes,
 *  readable by older and newer readers alike, except where an instruction uses a flag added since (`nusw`, `nuw`,
 *  `nneg`, `disjoint`, `samesign`).
 *
 *  Not written: names of locals and blocks (LLVM drops them too unless asked to keep them), the SYMTAB block (LTO
 *  rebuilds it when missing), the metadata index used for lazy loading, use-list orders and operand bundle tags.
 */
private[scalanative] object BitcodeWriter extends ModuleWriter {

  def fileExtension: String = "bc"

  /** The producer written in the identification block */
  final val Producer = "ScalaNative"

  /** The oldest LLVM release that reads the bitcode written: codes and attributes of later ones are refused */
  final val OldestReader = 15

  def write(module: Module, out: OutputStream): Unit = {
    val bytes = new BitcodeEncoder(module).encode()
    out.write(bytes.array, 0, bytes.size)
  }

  override def encode(module: Module): java.nio.ByteBuffer = {
    val bytes = new BitcodeEncoder(module).encode()
    java.nio.ByteBuffer.wrap(bytes.array, 0, bytes.size)
  }
}

/** Encodes one module. Every table the records refer to by number is computed first: the order of types, the value
 *  numbers of globals and constants, the numbers of metadata and attribute groups.
 */
private[ir] final class BitcodeEncoder(m: Module) {
  import scala.scalanative.codegen.llvm.ir.{BitcodeCodes => Code}

  import m.{attributes, constants, types}

  import BitcodeEncoder._
  import BitstreamWriter.{abbrev, array, bitsFor, blob, char6Op, fixed, isChar6, literal}

  private val s = new BitstreamWriter(initialBytes = 1 << 16)
  private val rec = s.record
  // Scratch bytes of strings
  private val bytes = new ByteBuf(256)

  // Types: written operands first, as the reader only accepts forward references to named structs

  private val typeIndex = new Array[TypeIndex](types.size)
  private val typeOrder = new IntBuf(math.max(types.size, 1))
  java.util.Arrays.fill(typeIndex, -1)
  locally {
    var t = 0
    while (t < types.size) { enumerateType(t); t += 1 }
  }
  private val typeBits = bitsFor(types.size)

  private def enumerateType(t: Int): Unit = if (typeIndex(t) == -1) {
    // A named struct being enumerated can be referred to before it is numbered
    typeIndex(t) = -2
    types(TypeId(t)) match {
      case Type.ArrayOf(_, e)     => enumerateType(e.raw)
      case Type.VectorOf(_, e, _) => enumerateType(e.raw)
      case Type.Struct(fields, _) => enumerateTypes(fields)
      case _: Type.Named          =>
        val body = types.bodyOf(TypeId(t))
        if (body != null) enumerateTypes(body.fields)
      case Type.Function(ret, params, _) =>
        enumerateType(ret.raw)
        enumerateTypes(params)
      case _ => ()
    }
    typeIndex(t) = typeOrder.size
    typeOrder += t
  }
  private def enumerateTypes(ts: TypeIds): Unit = {
    var i = 0
    while (i < ts.length) { enumerateType(ts(i).raw); i += 1 }
  }

  @inline private def ty(t: TypeId): TypeIndex = typeIndex(t.raw)

  // Values: the globals, then the module constants

  // The order of constants: grouped by type, as LLVM does, integers first so that the indices of constant
  // `getelementptr`s come before them
  private val bucketOfType = new Array[Int](types.size)
  private val bucketStamp = new Array[Int](types.size)
  private var stamp = 0
  private val bucketType = new IntBuf(16)
  private val bucketStart = new IntBuf(16)

  private val numGlobals = m.globals.length

  /** The globals in the order text writes them, which is the order of the module LLVM reads from text */
  private val globalOrder: Array[Int] = {
    val order = new IntBuf(math.max(numGlobals, 1))
    var i = 0
    while (i < m.entities.length) {
      val e = new Entity(m.entities(i))
      if (e.kind == Entity.Kind.Global) order += e.index
      i += 1
    }
    order.toArray
  }

  private val globalValue: Array[ValueId] = {
    val values = new Array[Int](numGlobals)
    var i = 0
    while (i < globalOrder.length) { values(globalOrder(i)) = i; i += 1 }
    values
  }
  private val moduleConstIndex = new Array[Int](constants.size)
  java.util.Arrays.fill(moduleConstIndex, -1)
  private val moduleConsts: Array[Int] = {
    val found = new IntBuf(256)
    val marks = new Array[Int](constants.size)
    def add(v: Value): Unit = if (v.isConst) collectConstant(v.index, marks, 1, found)
    var i = 0
    while (i < numGlobals) {
      m.globals(globalOrder(i)) match {
        case v: Global.Variable => if (!v.init.isNone) add(v.init)
        case f: Global.Function => if (!f.personality.isNone) add(f.personality)
        case a: Global.Alias    => add(a.aliasee)
      }
      i += 1
    }
    i = 0
    while (i < m.metadata.size) {
      m.metadata.node(i) match {
        case MetadataNode.ConstAsMD(v) => add(v)
        case _                         => ()
      }
      i += 1
    }
    val ordered = groupByType(found)
    i = 0
    while (i < ordered.length) { moduleConstIndex(ordered(i)) = i; i += 1 }
    ordered
  }
  private val numModuleValues = numGlobals + moduleConsts.length

  /** Adds `c` to `into` after the constants it refers to, unless marked with `mark` or a module constant. */
  private def collectConstant(c: Int, marks: Array[Int], mark: Int, into: IntBuf): Unit =
    if (marks(c) != mark && moduleConstIndex(c) < 0) {
      marks(c) = mark
      def operands(vs: Values): Unit = {
        var i = 0
        while (i < vs.length) {
          val v = vs(i)
          if (v.isConst) collectConstant(v.index, marks, mark, into)
          i += 1
        }
      }
      constants(ConstId(c)) match {
        case Constant.Aggregate(_, elems)   => operands(elems)
        case Constant.Expr(_, _, ops, _, _) => operands(ops)
        case _                              => ()
      }
      into += c
    }

  private def groupByType(cs: IntBuf): Array[Int] = {
    stamp += 1
    bucketType.clear()
    bucketStart.clear()
    var i = 0
    while (i < cs.size) {
      val t = constants.typeOf(ConstId(cs(i))).raw
      if (bucketStamp(t) != stamp) {
        bucketStamp(t) = stamp
        bucketOfType(t) = bucketType.size
        bucketType += t
        bucketStart += 0
      }
      val b = bucketOfType(t)
      bucketStart(b) = bucketStart(b) + 1
      i += 1
    }
    // Integers first, then the other types in the order of first use: counts to start offsets
    var offset = 0
    var pass = 0
    while (pass < 2) {
      var b = 0
      while (b < bucketType.size) {
        if (types.isInteger(TypeId(bucketType(b))) == (pass == 0)) {
          val n = bucketStart(b)
          bucketStart(b) = offset
          offset += n
        }
        b += 1
      }
      pass += 1
    }
    val ordered = new Array[Int](cs.size)
    i = 0
    while (i < cs.size) {
      val c = cs(i)
      val b = bucketOfType(constants.typeOf(ConstId(c)).raw)
      ordered(bucketStart(b)) = c
      bucketStart(b) = bucketStart(b) + 1
      i += 1
    }
    ordered
  }

  // The function being written
  private var body: FunctionBody = null
  private var functionBase: ValueId = 0
  private var firstConstant: ValueId = 0
  private var localValue = new Array[ValueId](256)
  private var blockIndex = new Array[BlockIndex](64)
  private val functionConstMarks = new Array[Int](constants.size)
  private val functionConstIndex = new Array[Int](constants.size)
  private var instId: ValueId = 0
  private val functionConstants = new IntBuf(256)
  // Of each instruction of the function, whether it has a value number
  private var producesValue = new Array[Boolean](1024)

  /** The value number of `v` in the function being written. */
  private def valueId(v: Value): ValueId = v.kind match {
    case Value.Kind.Local  => functionBase + localValue(v.index)
    case Value.Kind.Global => globalValue(v.index)
    case Value.Kind.Const  =>
      val c = v.index
      val mi = moduleConstIndex(c)
      if (mi >= 0) numGlobals + mi else firstConstant + functionConstIndex(c)
    case _ => metadataId(v.metadata)
  }

  private def typeOfValue(v: Value): TypeId =
    if (v.isLocal) body.localType(v.local) else m.operandType(v)

  /** Pushes `v` relative to the instruction, and its type if a forward reference; returns whether it is one. */
  private def pushValueAndType(v: Value): Boolean = {
    val id = valueId(v)
    rec += (instId - id) & 0xffffffffL
    if (id >= instId && !v.isMetadata) { rec += ty(typeOfValue(v)); true }
    else false
  }

  private def pushValue(v: Value): Unit =
    rec += (instId - valueId(v)) & 0xffffffffL

  /** A signed VBR field: the magnitude shifted left, the sign in bit 0 */
  private def pushSigned(v: Long): Unit =
    rec += (if (v >= 0) v << 1 else (-v << 1) | 1)

  // Metadata: strings first, then the other nodes of the partition in its order; a function's after the module's

  private val moduleStrings = new java.util.ArrayList[String]()
  private val moduleStringIds = new StringIntMap(64)
  private val moduleMetadataId = new Array[MetadataId](m.metadata.size)
  private val numModuleMetadata = numberMetadata(m.metadata, 0, moduleStrings, moduleStringIds, moduleMetadataId)

  private val functionStrings = new java.util.ArrayList[String]()
  private val metadataChars = new ByteBuf(1024)
  private val metadataBlob = new ByteBuf(1024)
  private val functionStringIds = new StringIntMap(32)
  private var functionMetadataId = new Array[MetadataId](64)

  /** Numbers the strings and nodes of a partition from `base`, returns the number of the next one. */
  private def numberMetadata(
      part: MetadataPartition,
      base: Int,
      strings: java.util.ArrayList[String],
      ids: StringIntMap,
      numbers: Array[Int]
  ): Int = {
    def string(s: String): Unit =
      if (s != null && stringId(s) < 0) {
        ids.put(s, base + strings.size)
        strings.add(s)
      }
    var i = 0
    while (i < part.size) {
      part.node(i) match {
        case MetadataNode.Str(v)             => string(v)
        case n: MetadataNode.DIFile          => string(n.filename); string(n.directory)
        case n: MetadataNode.DICompileUnit   => string(n.producer)
        case n: MetadataNode.DISubprogram    => string(n.name); string(n.linkageName)
        case n: MetadataNode.DILocalVariable => string(n.name)
        case n: MetadataNode.DIBasicType     => string(n.name)
        case n: MetadataNode.DIDerivedType   => string(n.name)
        case n: MetadataNode.DICompositeType => string(n.name); string(n.identifier)
        case _                               => ()
      }
      i += 1
    }
    var next = base + strings.size
    i = 0
    while (i < part.size) {
      numbers(i) = part.node(i) match {
        case MetadataNode.Str(v) => stringId(v)
        case _                   => next += 1; next - 1
      }
      i += 1
    }
    next
  }

  /** The number of the string, -1 if not numbered. */
  private def stringId(s: String): MetadataId = {
    if (body != null) {
      val f = functionStringIds.get(s)
      if (f >= 0) return f
    }
    moduleStringIds.get(s)
  }

  private def metadataId(r: MetadataRef): MetadataId =
    if (r.isLocal) functionMetadataId(r.index) else moduleMetadataId(r.index)

  /** The number of the node plus one, 0 for none. */
  private def metadataOrNull(r: MetadataRef): Long =
    if (r.isNone) 0 else metadataId(r) + 1

  private def stringOrNull(s: String): Long =
    if (s == null) 0 else stringId(s) + 1

  private def node(r: MetadataRef): MetadataNode =
    if (r.isLocal) body.metadata.node(r.index) else m.metadata.node(r.index)

  // Attribute groups: a set at an index (the function, its result or a parameter), numbered from 1

  private val groupIds = new LongIntMap(64)
  private val groupSet = new IntBuf(64)
  private val groupIndex = new LongBuf(64)
  locally {
    def group(set: AttributeSetId, index: Long): Unit =
      if (!set.isEmpty) {
        val key = groupKey(set, index)
        if (groupIds.get(key) == LongIntMap.Absent) {
          groupIds(key) = groupSet.size + 1
          groupSet += set.raw
          groupIndex += index
        }
      }
    var l = 1
    while (l < attributes.listCount) {
      val list = attributes(AttributeListId(l))
      group(list.fn, Code.ParamAttr.FunctionIndex)
      group(list.ret, 0)
      var p = 0
      while (p < list.params.length) { group(AttributeSetId(list.params(p)), p + 1); p += 1 }
      l += 1
    }
  }
  private def groupKey(set: AttributeSetId, index: Long): Long = set.raw.toLong << 32 | index
  private def groupId(set: AttributeSetId, index: Long): AttributeGroupId = groupIds.get(groupKey(set, index))

  // The names of globals and comdats
  private val strtab = new ByteBuf(1 << 12)

  /** Adds the name to the string table, pushes its offset and length. */
  private def pushName(name: String): Unit = {
    val offset = strtab.size
    rec += offset
    rec += strtab.utf8(name)
  }

  /** Pushes the bytes of the string, returns whether they are all char6. */
  private def pushChars(str: String): Boolean = {
    bytes.clear()
    val n = bytes.utf8(str)
    var char6 = true
    var i = 0
    while (i < n) {
      val b = bytes(i) & 0xff
      rec += b
      char6 &&= isChar6(b)
      i += 1
    }
    char6
  }

  /** Pushes the length of the string in bytes, then its bytes. */
  private def pushSizedChars(str: String): Unit = {
    bytes.clear()
    val n = bytes.utf8(str)
    rec += n
    var i = 0
    while (i < n) { rec += bytes(i) & 0xff; i += 1 }
  }

  private def encodedAlign(a: Alignment): Int =
    if (!a.isSpecified) 0 else Integer.numberOfTrailingZeros(a.bytes) + 1

  private def syncScope(scope: SyncScope): Int = scope match {
    case SyncScope.System       => Code.SyncScope.System
    case SyncScope.SingleThread => Code.SyncScope.SingleThread
  }

  // The abbreviations of FUNCTION_BLOCK and CONSTANTS_BLOCK, defined in BLOCKINFO
  private var constSetTypeAbbrev, constIntegerAbbrev, constCastAbbrev, constNullAbbrev: Code.Abbrev = 0
  private var loadAbbrev, unopAbbrev, unopFlagsAbbrev, binopAbbrev, binopFlagsAbbrev, castAbbrev: Code.Abbrev = 0
  private var retVoidAbbrev, retValueAbbrev, unreachableAbbrev, gepAbbrev: Code.Abbrev = 0
  private var storeAbbrev, icmpAbbrev, brAbbrev, condBrAbbrev, callAbbrev: Code.Abbrev = 0
  private val attrListBits: Int = math.max(1, bitsFor(math.max(0, attributes.listCount - 1)))

  def encode(): ByteBuf = {
    s.emit(Code.Magic, 32)
    writeIdentification()
    s.enterBlock(Code.Block.Module, CodeWidth.Module)
    rec += Code.Module.CurrentVersion
    s.emitRecord(Code.Module.Version)
    writeBlockInfo()
    writeTypes()
    writeAttributes()
    writeComdats()
    val vstOffsetAt = writeGlobals()
    if (moduleConsts.length > 0) writeConstants(moduleConsts, isModule = true)
    writeMetadataKinds()
    writeModuleMetadata()
    writeSyncScopeNames()
    val functionOffsets = new IntBuf(math.max(m.bodies.length, 1))
    var i = 0
    while (i < numGlobals) {
      m.globals(globalOrder(i)) match {
        case f: Global.Function if !f.isDeclaration =>
          // In words from the start, as the value symbol table holds it
          functionOffsets += (s.bitPosition / 32).toInt
          writeFunction(f)
        case _ => ()
      }
      i += 1
    }
    writeValueSymbolTable(vstOffsetAt, functionOffsets)
    s.exitBlock()
    writeStrtab()
    s.finish()
  }

  private def writeIdentification(): Unit = {
    s.enterBlock(Code.Block.Identification, CodeWidth.Identification)
    // [producer: char6 array]
    val stringAbbrev = s.defineAbbrev(abbrev(literal(Code.Identification.String), array, char6Op))
    // [epoch]
    val epochAbbrev = s.defineAbbrev(abbrev(literal(Code.Identification.Epoch), Field.small))
    pushChars(BitcodeWriter.Producer)
    s.emitRecord(Code.Identification.String, stringAbbrev)
    rec += Code.Identification.CurrentEpoch
    s.emitRecord(Code.Identification.Epoch, epochAbbrev)
    s.exitBlock()
  }

  private def writeBlockInfo(): Unit = {
    s.enterBlockInfo()
    // The abbreviations of every constants and function block, as LLVM defines them. Operands of instructions are
    // value ids relative to the instruction, types are type indices, opcodes those of `BitcodeCodes`.

    // [type]
    constSetTypeAbbrev =
      s.defineBlockInfoAbbrev(Code.Block.Constants, abbrev(literal(Code.Constant.SetType), fixed(typeBits)))
    // [value: signed VBR]
    constIntegerAbbrev =
      s.defineBlockInfoAbbrev(Code.Block.Constants, abbrev(literal(Code.Constant.Integer), Field.large))
    // [opcode, operand type, operand: absolute value id]
    constCastAbbrev = s.defineBlockInfoAbbrev(
      Code.Block.Constants,
      abbrev(literal(Code.Constant.ExprCast), Field.opcode, fixed(typeBits), Field.large)
    )
    // []
    constNullAbbrev = s.defineBlockInfoAbbrev(Code.Block.Constants, abbrev(literal(Code.Constant.Null)))
    // [pointer, loaded type, alignment: log2 + 1, volatile]
    loadAbbrev = s.defineBlockInfoAbbrev(
      Code.Block.Function,
      abbrev(literal(Code.Function.Load), Field.relativeValue, fixed(typeBits), Field.alignment, Field.flag)
    )
    // [operand, opcode]
    unopAbbrev = s.defineBlockInfoAbbrev(
      Code.Block.Function,
      abbrev(literal(Code.Function.Unop), Field.relativeValue, Field.opcode)
    )
    // [operand, opcode, flags]
    unopFlagsAbbrev = s.defineBlockInfoAbbrev(
      Code.Block.Function,
      abbrev(literal(Code.Function.Unop), Field.relativeValue, Field.opcode, Field.operatorFlags)
    )
    // [lhs, rhs, opcode]
    binopAbbrev = s.defineBlockInfoAbbrev(
      Code.Block.Function,
      abbrev(literal(Code.Function.Binop), Field.relativeValue, Field.relativeValue, Field.opcode)
    )
    // [lhs, rhs, opcode, flags]
    binopFlagsAbbrev = s.defineBlockInfoAbbrev(
      Code.Block.Function,
      abbrev(literal(Code.Function.Binop), Field.relativeValue, Field.relativeValue, Field.opcode, Field.operatorFlags)
    )
    // [operand, result type, opcode]
    castAbbrev = s.defineBlockInfoAbbrev(
      Code.Block.Function,
      abbrev(literal(Code.Function.Cast), Field.relativeValue, fixed(typeBits), Field.opcode)
    )
    // []
    retVoidAbbrev = s.defineBlockInfoAbbrev(Code.Block.Function, abbrev(literal(Code.Function.Ret)))
    // [value]
    retValueAbbrev =
      s.defineBlockInfoAbbrev(Code.Block.Function, abbrev(literal(Code.Function.Ret), Field.relativeValue))
    // []
    unreachableAbbrev = s.defineBlockInfoAbbrev(Code.Block.Function, abbrev(literal(Code.Function.Unreachable)))
    // [inbounds, source element type, n x operand]
    gepAbbrev = s.defineBlockInfoAbbrev(
      Code.Block.Function,
      abbrev(literal(Code.Function.GEP), Field.flag, fixed(typeBits), array, Field.relativeValue)
    )
    // [ptr, val, align: log2 + 1, volatile]
    storeAbbrev = s.defineBlockInfoAbbrev(
      Code.Block.Function,
      abbrev(literal(Code.Function.Store), Field.relativeValue, Field.relativeValue, Field.alignment, Field.flag)
    )
    // [lhs, rhs, predicate]
    icmpAbbrev = s.defineBlockInfoAbbrev(
      Code.Block.Function,
      abbrev(literal(Code.Function.Cmp2), Field.relativeValue, Field.relativeValue, fixed(6))
    )
    // [target block]
    brAbbrev = s.defineBlockInfoAbbrev(
      Code.Block.Function,
      abbrev(literal(Code.Function.Br), Field.small)
    )
    // [true block, false block, cond]
    condBrAbbrev = s.defineBlockInfoAbbrev(
      Code.Block.Function,
      abbrev(literal(Code.Function.Br), Field.small, Field.small, Field.relativeValue)
    )
    // [attrListId, ccv, fnTy, callee, n x arg] (no fast-math, non-varargs, no forward refs)
    callAbbrev = s.defineBlockInfoAbbrev(
      Code.Block.Function,
      abbrev(
        literal(Code.Function.Call),
        fixed(attrListBits),
        fixed(18),
        fixed(typeBits),
        Field.relativeValue,
        array,
        Field.relativeValue
      )
    )
    s.exitBlock()
  }

  private def writeTypes(): Unit = {
    s.enterBlock(Code.Block.Type, CodeWidth.Type)
    // [address space: 0]
    val pointerAbbrev = s.defineAbbrev(abbrev(literal(Code.Type.OpaquePointer), literal(AddressSpace.Default.number)))
    // [varargs, return type then n x parameter type]
    val functionAbbrev = s.defineAbbrev(abbrev(literal(Code.Type.Function), Field.flag, array, fixed(typeBits)))
    // [packed, n x field type]
    val structAbbrev = s.defineAbbrev(abbrev(literal(Code.Type.StructAnon), Field.flag, array, fixed(typeBits)))
    // [name: char6 array]
    val nameAbbrev = s.defineAbbrev(abbrev(literal(Code.Type.StructName), array, char6Op))
    // [packed, n x field type]
    val namedAbbrev = s.defineAbbrev(abbrev(literal(Code.Type.StructNamed), Field.flag, array, fixed(typeBits)))
    // [length, element type]
    val arrayAbbrev = s.defineAbbrev(abbrev(literal(Code.Type.Array), Field.large, fixed(typeBits)))
    rec += typeOrder.size
    s.emitRecord(Code.Type.NumEntry)
    def fields(ts: TypeIds): Unit = {
      var i = 0
      while (i < ts.length) { rec += ty(ts(i)); i += 1 }
    }
    var i = 0
    while (i < typeOrder.size) {
      val t = TypeId(typeOrder(i))
      types(t) match {
        case Type.Integer(bits) =>
          rec += bits
          s.emitRecord(Code.Type.Integer)
        case Type.Ptr(as) =>
          rec += as.number
          s.emitRecord(Code.Type.OpaquePointer, if (as.isDefault) pointerAbbrev else 0)
        case Type.ArrayOf(n, e) =>
          rec += n
          rec += ty(e)
          s.emitRecord(Code.Type.Array, arrayAbbrev)
        case Type.VectorOf(n, e, scalable) =>
          rec += n
          rec += ty(e)
          if (scalable) rec += 1 // scalable, absent if not
          s.emitRecord(Code.Type.Vector)
        case Type.Struct(fs, packed) =>
          rec += (if (packed) 1 else 0)
          fields(fs)
          s.emitRecord(Code.Type.StructAnon, structAbbrev)
        case Type.Named(name) =>
          val char6 = pushChars(name)
          s.emitRecord(Code.Type.StructName, if (char6) nameAbbrev else 0)
          val b = types.bodyOf(t)
          if (b == null) {
            rec += 0
            s.emitRecord(Code.Type.Opaque)
          } else {
            rec += (if (b.packed) 1 else 0)
            fields(b.fields)
            s.emitRecord(Code.Type.StructNamed, namedAbbrev)
          }
        case Type.Function(ret, params, varargs) =>
          rec += (if (varargs) 1 else 0)
          rec += ty(ret)
          fields(params)
          s.emitRecord(Code.Type.Function, functionAbbrev)
        case Type.Half     => s.emitRecord(Code.Type.Half)
        case Type.BFloat   => s.emitRecord(Code.Type.BFloat)
        case Type.Float    => s.emitRecord(Code.Type.Float)
        case Type.Double   => s.emitRecord(Code.Type.Double)
        case Type.Void     => s.emitRecord(Code.Type.Void)
        case Type.Label    => s.emitRecord(Code.Type.Label)
        case Type.Token    => s.emitRecord(Code.Type.Token)
        case Type.Metadata => s.emitRecord(Code.Type.Metadata)
      }
      i += 1
    }
    s.exitBlock()
  }

  /** The code of `k`; older readers reject a kind they do not know */
  private def kindCode(k: AttributeKind): Int = {
    if (k.since > BitcodeWriter.OldestReader)
      throw new UnsupportedOperationException(s"bitcode of the $k attribute, LLVM ${k.since}+")
    k.code
  }

  private def writeAttributes(): Unit = if (groupSet.size > 0) {
    s.enterBlock(Code.Block.ParamAttrGroup, CodeWidth.ParamAttrGroup)
    var g = 0
    while (g < groupSet.size) {
      rec += g + 1
      rec += groupIndex(g)
      val attrs = attributes.attributes(AttributeSetId(groupSet(g)))
      var i = 0
      while (i < attrs.length) {
        attrs(i) match {
          case Attribute.Enum(k) =>
            rec += Code.ParamAttr.Enum
            rec += kindCode(k)
          case Attribute.IntAttr(k, v) =>
            rec += Code.ParamAttr.Int
            rec += kindCode(k)
            rec += v
          case Attribute.TypeAttr(k, t) =>
            rec += Code.ParamAttr.Type
            rec += kindCode(k)
            rec += ty(t)
          case Attribute.Str(key, value) =>
            // Null-terminated in the record
            if (key.indexOf(0) >= 0 || value.indexOf(0) >= 0)
              throw new IllegalArgumentException(s"string attribute with a null character: $key")
            rec += (if (value.isEmpty) Code.ParamAttr.String else Code.ParamAttr.StringWithValue)
            pushChars(key)
            rec += 0
            if (value.nonEmpty) {
              pushChars(value)
              rec += 0
            }
        }
        i += 1
      }
      s.emitRecord(Code.ParamAttr.GroupEntry)
      g += 1
    }
    s.exitBlock()

    s.enterBlock(Code.Block.ParamAttr, CodeWidth.ParamAttr)
    val paramAttrEntryAbbrev = s.defineAbbrev(
      abbrev(literal(Code.ParamAttr.Entry), array, fixed(math.max(1, bitsFor(groupSet.size))))
    )
    var l = 1
    while (l < attributes.listCount) {
      val list = attributes(AttributeListId(l))
      if (!list.fn.isEmpty) rec += groupId(list.fn, Code.ParamAttr.FunctionIndex)
      if (!list.ret.isEmpty) rec += groupId(list.ret, Code.ParamAttr.ReturnIndex)
      var p = 0
      while (p < list.params.length) {
        val set = AttributeSetId(list.params(p))
        if (!set.isEmpty) rec += groupId(set, Code.ParamAttr.FirstParameterIndex + p)
        p += 1
      }
      s.emitRecord(Code.ParamAttr.Entry, paramAttrEntryAbbrev)
      l += 1
    }
    s.exitBlock()
  }

  /** The number of the record of each comdat plus one, 0 if not placed: text writes only those placed. */
  private val comdatRecord = new Array[Int](m.comdats.length)

  private def writeComdats(): Unit = {
    var written = 0
    var i = 0
    while (i < m.entities.length) {
      val e = new Entity(m.entities(i))
      if (e.kind == Entity.Kind.Comdat) {
        val c = m.comdats(e.index)
        pushName(c.name)
        rec += c.kind.code
        s.emitRecord(Code.Module.Comdat)
        written += 1
        comdatRecord(e.index) = written
      }
      i += 1
    }
  }

  /** Writes the triple, the section names and the globals, returns the position of the offset of the value symbol table
   *  to patch.
   */
  private def writeGlobals(): Long = {
    if (m.triple != null) {
      pushChars(m.triple)
      s.emitRecord(Code.Module.Triple)
    }
    val sections = new StringIntMap(16)
    var maxAlign = 0
    var maxVariableType = 0
    var hasVariables = false
    var i = 0
    while (i < numGlobals) {
      val g = m.globals(globalOrder(i))
      val a = g.attrs
      maxAlign = math.max(maxAlign, encodedAlign(a.align))
      g match {
        case v: Global.Variable =>
          hasVariables = true
          maxVariableType = math.max(maxVariableType, ty(v.valueType))
        case _ => ()
      }
      if (a.section != null && !g.isInstanceOf[Global.Alias] && !sections.contains(a.section)) {
        pushChars(a.section)
        s.emitRecord(Code.Module.SectionName)
        sections.put(a.section, sections.size + 1)
      }
      i += 1
    }
    def section(a: GlobalAttrs): Int = if (a.section == null) 0 else sections.get(a.section)
    def comdat(a: GlobalAttrs): Int =
      if (a.comdat.isNone) 0
      else if (comdatRecord(a.comdat.raw) > 0) comdatRecord(a.comdat.raw)
      else throw new IllegalArgumentException(s"comdat ${m.comdat(a.comdat).name} is not placed")

    // A variable without visibility, thread-local mode, unnamed_addr, DLL storage, comdat or dso_local: its record ends
    // after the section, the reader takes the defaults for the rest. The fixed fields are as wide as the largest
    // value of any global, a field always 0 is a literal and takes no bits.
    val simpleVariableAbbrev =
      if (!hasVariables) 0
      else
        s.defineAbbrev(
          abbrev(
            literal(Code.Module.GlobalVar),
            Field.large, // name: offset in the string table
            Field.large, // name: length
            fixed(bitsFor(maxVariableType)), // value type
            Field.small, // Code.GlobalVar flags and address space
            Field.small, // initializer: value id + 1, 0 if none
            Field.linkage,
            if (maxAlign == 0) Field.zero else fixed(bitsFor(maxAlign)), // alignment: log2 + 1, 0 if none
            if (sections.isEmpty) Field.zero else fixed(bitsFor(sections.size)) // section: index + 1, 0 if none
          )
        )

    i = 0
    while (i < numGlobals) {
      m.globals(globalOrder(i)) match {
        case v: Global.Variable =>
          val a = v.attrs
          pushName(v.name)
          rec += ty(v.valueType)
          rec += a.addrSpace.number.toLong << Code.GlobalVar.AddressSpaceShift | Code.GlobalVar.ExplicitType |
            (if (v.isConstant) Code.GlobalVar.IsConstant else 0)
          rec += (if (v.init.isNone) 0 else valueId(v.init) + 1)
          rec += a.linkage.code
          rec += encodedAlign(a.align)
          rec += section(a)
          val simple = a.visibility == Visibility.Default && a.threadLocal == ThreadLocalMode.NotThreadLocal &&
            a.unnamedAddr == UnnamedAddr.None && a.dllStorage == DLLStorageClass.Default && a.comdat.isNone &&
            !a.dsoLocal
          if (simple) s.emitRecord(Code.Module.GlobalVar, simpleVariableAbbrev)
          else {
            rec += a.visibility.code
            rec += a.threadLocal.code
            rec += a.unnamedAddr.code
            rec += 0 // externally initialized
            rec += a.dllStorage.code
            rec += comdat(a)
            rec += 0 // attributes
            rec += (if (a.dsoLocal) 1 else 0)
            s.emitRecord(Code.Module.GlobalVar)
          }
        case f: Global.Function =>
          val a = f.attrs
          pushName(f.name)
          rec += ty(f.valueType)
          rec += f.callingConv.code
          rec += (if (f.isDeclaration) 1 else 0)
          rec += a.linkage.code
          rec += f.attributeList.raw
          rec += encodedAlign(a.align)
          rec += section(a)
          rec += a.visibility.code
          rec += 0 // gc
          rec += a.unnamedAddr.code
          rec += 0 // prologue data
          rec += a.dllStorage.code
          rec += comdat(a)
          rec += 0 // prefix data
          rec += (if (f.personality.isNone) 0 else valueId(f.personality) + 1)
          rec += (if (a.dsoLocal) 1 else 0)
          rec += a.addrSpace.number
          s.emitRecord(Code.Module.Function)
        case al: Global.Alias =>
          val a = al.attrs
          pushName(al.name)
          rec += ty(al.valueType)
          rec += a.addrSpace.number
          rec += valueId(al.aliasee)
          rec += a.linkage.code
          rec += a.visibility.code
          rec += a.dllStorage.code
          rec += a.threadLocal.code
          rec += a.unnamedAddr.code
          rec += (if (a.dsoLocal) 1 else 0)
          s.emitRecord(Code.Module.Alias)
      }
      i += 1
    }

    // [offset of the value symbol table in words], patched once written: a fixed field, as its size is not known yet
    val vstOffsetAbbrev = s.defineAbbrev(abbrev(literal(Code.Module.VSTOffset), Field.word))
    rec += 0
    s.emitRecord(Code.Module.VSTOffset, vstOffsetAbbrev)
    s.bitPosition - 32
  }

  private def writeConstants(cs: Array[Int], isModule: Boolean): Unit = {
    s.enterBlock(Code.Block.Constants, CodeWidth.Constants)
    var aggregateAbbrev, string8Abbrev, cstring7Abbrev, cstring6Abbrev = 0
    if (isModule) {
      // [n x element: absolute value id]
      aggregateAbbrev = s.defineAbbrev(abbrev(literal(Code.Constant.Aggregate), array, fixed(bitsFor(numModuleValues))))
      // [n x byte]
      string8Abbrev = s.defineAbbrev(abbrev(literal(Code.Constant.String), array, Field.char8))
      // [n x 7-bit char], the terminating NUL implied
      cstring7Abbrev = s.defineAbbrev(abbrev(literal(Code.Constant.CString), array, Field.char7))
      // [n x char6], the terminating NUL implied
      cstring6Abbrev = s.defineAbbrev(abbrev(literal(Code.Constant.CString), array, char6Op))
    }
    var lastType = -1
    var i = 0
    while (i < cs.length) {
      val c = constants(ConstId(cs(i)))
      val t = ty(c.ty)
      if (t != lastType) {
        rec += t
        s.emitRecord(Code.Constant.SetType, constSetTypeAbbrev)
        lastType = t
      }
      c match {
        case Constant.Int(_, v) =>
          if (v == 0) s.emitRecord(Code.Constant.Null, constNullAbbrev)
          else {
            pushSigned(v)
            s.emitRecord(Code.Constant.Integer, constIntegerAbbrev)
          }
        case Constant.WideInt(_, words) =>
          // Trailing zero words dropped, as LLVM does
          var n = words.length
          while (n > 0 && words(n - 1) == 0) n -= 1
          if (n == 0) s.emitRecord(Code.Constant.Null, constNullAbbrev)
          else {
            var w = 0
            while (w < n) { pushSigned(words(w)); w += 1 }
            s.emitRecord(Code.Constant.WideInteger)
          }
        case Constant.FloatingPoint(_, bits) =>
          if (bits == 0) s.emitRecord(Code.Constant.Null, constNullAbbrev)
          else {
            rec += bits
            s.emitRecord(Code.Constant.Float)
          }
        case _: Constant.Null | _: Constant.ZeroInitializer => s.emitRecord(Code.Constant.Null, constNullAbbrev)
        case _: Constant.Undef                              => s.emitRecord(Code.Constant.Undef)
        case _: Constant.Poison                             => s.emitRecord(Code.Constant.Poison)
        // `[]` is `undef` in text
        case Constant.Aggregate(_, elems) if elems.isEmpty => s.emitRecord(Code.Constant.Undef)
        case Constant.Aggregate(_, elems)                  =>
          var e = 0
          while (e < elems.length) { rec += valueId(elems(e)); e += 1 }
          s.emitRecord(Code.Constant.Aggregate, aggregateAbbrev)
        // All zeros (empty included) is zeroinitializer; a string record cannot be empty
        case Constant.DataArray(_, data) if isZero(data) => s.emitRecord(Code.Constant.Null, constNullAbbrev)
        case Constant.DataArray(_, data)                 =>
          // A C string: its only zero is the last byte, which is not written
          val isCString = indexOfZero(data) == data.length - 1
          val n = if (isCString) data.length - 1 else data.length
          var char6 = isCString
          var ascii = isCString
          var k = 0
          while (k < n) {
            val b = data(k) & 0xff
            rec += b
            char6 &&= isChar6(b)
            ascii &&= b < 0x80
            k += 1
          }
          if (isCString)
            s.emitRecord(Code.Constant.CString, if (char6) cstring6Abbrev else if (ascii) cstring7Abbrev else 0)
          else s.emitRecord(Code.Constant.String, string8Abbrev)
        case Constant.Expr(op, _, operands, flags, srcTy) =>
          op match {
            case ExprOp.Cast(cast) =>
              rec += cast.code
              rec += ty(typeOfValue(operands(0)))
              rec += valueId(operands(0))
              s.emitRecord(Code.Constant.ExprCast, constCastAbbrev)
            case ExprOp.Binary(binary) =>
              rec += binary.code
              rec += valueId(operands(0))
              rec += valueId(operands(1))
              val f = binaryFlags(binary, flags)
              if (f != 0) rec += f
              s.emitRecord(Code.Constant.ExprBinop)
            case ExprOp.GetElementPtr =>
              rec += ty(srcTy)
              // The record of `nusw` and `nuw` is LLVM 19's: older readers take it for `undef`
              val code = gepFlags(flags) match {
                case 0                      => Code.Constant.ExprGEPNoFlags
                case Code.Flags.GEPInbounds => Code.Constant.ExprInboundsGEP
                case _                      =>
                  throw new UnsupportedOperationException("bitcode of a constant getelementptr with nusw or nuw")
              }
              var o = 0
              while (o < operands.length) {
                rec += ty(typeOfValue(operands(o)))
                rec += valueId(operands(o))
                o += 1
              }
              s.emitRecord(code)
          }
        case a: Constant.InlineAsm =>
          rec += ty(a.fnTy)
          rec += (if (a.sideEffect) Code.InlineAsm.SideEffect else 0) |
            (if (a.alignStack) Code.InlineAsm.AlignStack else 0) |
            (if (a.intelDialect) Code.InlineAsm.IntelDialect else 0)
          pushSizedChars(a.asm)
          pushSizedChars(a.constraints)
          s.emitRecord(Code.Constant.InlineAsm)
      }
      i += 1
    }
    s.exitBlock()
  }

  private def writeMetadataKinds(): Unit = {
    s.enterBlock(Code.Block.MetadataKind, CodeWidth.MetadataKind)
    var i = 0
    while (i < MetadataKind.all.length) {
      val k = MetadataKind.all(i)
      rec += k.id
      pushChars(k.name)
      s.emitRecord(Code.Metadata.Kind)
      i += 1
    }
    s.exitBlock()
  }

  private def writeModuleMetadata(): Unit =
    if (m.metadata.size > 0 || m.namedMetadata.nonEmpty) {
      s.enterBlock(Code.Block.Metadata, CodeWidth.Metadata)
      writeMetadataStrings(moduleStrings)
      writeMetadataNodes(m.metadata)
      if (m.namedMetadata.nonEmpty) {
        // [name: n x byte]
        val nameAbbrev = s.defineAbbrev(abbrev(literal(Code.Metadata.Name), array, Field.char8))
        var i = 0
        while (i < m.namedMetadata.length) {
          val (name, refs) = m.namedMetadata(i)
          pushChars(name)
          s.emitRecord(Code.Metadata.Name, nameAbbrev)
          var k = 0
          while (k < refs.length) { rec += metadataId(refs(k)); k += 1 }
          s.emitRecord(Code.Metadata.NamedNode)
          i += 1
        }
      }
      s.exitBlock()
    }

  /** All the strings in one record: their lengths as VBR6 then their bytes, in a blob. */
  private def writeMetadataStrings(strings: java.util.ArrayList[String]): Unit = if (!strings.isEmpty) {
    val chars = metadataChars
    val blobBytes = metadataBlob
    chars.clear()
    blobBytes.clear()
    // The lengths as VBR6 fields, packed from the lowest bit, then padded to a word
    var i = 0
    while (i < strings.size) {
      var n = chars.utf8(strings.get(i))
      while (n >= 32) { emitBlob6((n & 31) | 32); n >>>= 5 }
      emitBlob6(n)
      i += 1
    }
    if (blobPendingBits > 0) blobBytes += blobPending.toInt
    blobPending = 0L
    blobPendingBits = 0
    while ((blobBytes.size & 3) != 0) blobBytes += 0
    val offset = blobBytes.size
    blobBytes ++= (chars.array, 0, chars.size)
    // [count, offset of the characters in the blob, blob: the lengths then the characters]
    val stringsAbbrev = s.defineAbbrev(abbrev(literal(Code.Metadata.Strings), Field.small, Field.small, blob))
    rec += strings.size
    rec += offset
    s.emitRecordWithBlob(Code.Metadata.Strings, stringsAbbrev, blobBytes.array, blobBytes.size)
  }

  private var blobPending = 0L
  private var blobPendingBits = 0
  private def emitBlob6(v: Int): Unit = {
    blobPending |= v.toLong << blobPendingBits
    blobPendingBits += 6
    while (blobPendingBits >= 8) {
      metadataBlob += blobPending.toInt
      blobPending >>>= 8
      blobPendingBits -= 8
    }
  }

  /** The nodes of the partition but strings, in its order. */
  private def writeMetadataNodes(part: MetadataPartition): Unit = {
    var i = 0
    while (i < part.size) {
      val distinct = part.isDistinct(i)
      val d = if (distinct) Code.MetadataFlags.Distinct else 0
      part.node(i) match {
        case _: MetadataNode.Str       => ()
        case MetadataNode.ConstAsMD(v) =>
          rec += ty(m.operandType(v))
          rec += valueId(v)
          s.emitRecord(Code.Metadata.Value)
        case MetadataNode.LocalAsMD(l) =>
          rec += ty(body.localType(l))
          rec += functionBase + localValue(l.raw)
          s.emitRecord(Code.Metadata.Value)
        case MetadataNode.Tuple(elems, _) =>
          var k = 0
          while (k < elems.length) { rec += metadataOrNull(elems(k)); k += 1 }
          s.emitRecord(if (distinct) Code.Metadata.DistinctNode else Code.Metadata.Node)
        case MetadataNode.DIExpression(ops) =>
          rec += d | 3 << 1 // version 3
          var k = 0
          while (k < ops.length) { rec += ops(k); k += 1 }
          s.emitRecord(Code.Metadata.Expression)
        case n: MetadataNode.DIFile =>
          rec += d
          rec += stringOrNull(n.filename)
          rec += stringOrNull(n.directory)
          rec += 0 // checksum kind
          rec += 0 // checksum
          s.emitRecord(Code.Metadata.File)
        case n: MetadataNode.DICompileUnit =>
          rec += Code.MetadataFlags.Distinct // always
          rec += n.language
          rec += metadataOrNull(n.file)
          rec += stringOrNull(n.producer)
          rec += (if (n.isOptimized) 1 else 0)
          rec += 0 // flags
          rec += 0 // runtime version
          rec += 0 // split debug file name
          rec += n.emissionKind
          rec += 0 // enums
          rec += 0 // retained types
          rec += 0 // subprograms
          rec += 0 // globals
          rec += 0 // imported entities
          rec += 0 // DWO id
          rec += 0 // macros
          rec += 1 // split debug inlining
          rec += 0 // debug info for profiling
          rec += 0 // name table kind
          rec += 0 // ranges base address
          rec += 0 // sysroot
          rec += 0 // SDK
          s.emitRecord(Code.Metadata.CompileUnit)
        case n: MetadataNode.DISubprogram =>
          rec += d | Code.MetadataFlags.HasUnit | Code.MetadataFlags.HasSPFlags
          rec += metadataOrNull(n.scope)
          rec += stringOrNull(n.name)
          rec += stringOrNull(n.linkageName)
          rec += metadataOrNull(n.file)
          rec += orZero(n.line)
          rec += metadataOrNull(n.tpe)
          rec += orZero(n.scopeLine)
          rec += 0 // containing type
          rec += n.spFlags.bits
          rec += 0 // virtual index
          rec += n.flags.bits
          rec += metadataOrNull(n.unit)
          rec += 0 // template parameters
          rec += 0 // declaration
          rec += metadataOrNull(n.retainedNodes)
          rec += 0 // this adjustment
          rec += 0 // thrown types
          rec += 0 // annotations
          rec += 0 // target function name
          s.emitRecord(Code.Metadata.Subprogram)
        case n: MetadataNode.DILexicalBlock =>
          rec += d
          rec += metadataOrNull(n.scope)
          rec += metadataOrNull(n.file)
          rec += orZero(n.line)
          rec += orZero(n.column)
          s.emitRecord(Code.Metadata.LexicalBlock)
        case n: MetadataNode.DILocation =>
          rec += d
          rec += orZero(n.line)
          rec += orZero(n.column)
          rec += metadataId(n.scope)
          rec += metadataOrNull(n.inlinedAt)
          rec += 0 // implicit code
          s.emitRecord(Code.Metadata.Location)
        case n: MetadataNode.DILocalVariable =>
          rec += d | Code.MetadataFlags.HasAlignment
          rec += metadataOrNull(n.scope)
          rec += stringOrNull(n.name)
          rec += metadataOrNull(n.file)
          rec += orZero(n.line)
          rec += metadataOrNull(n.tpe)
          rec += orZero(n.arg)
          rec += n.flags.bits
          rec += 0 // alignment
          rec += 0 // annotations
          s.emitRecord(Code.Metadata.LocalVar)
        case n: MetadataNode.DIBasicType =>
          rec += d
          rec += DW.TAG_base_type
          rec += stringOrNull(n.name)
          rec += orZero(n.size)
          rec += orZero(n.align)
          rec += n.encoding
          rec += 0 // flags
          s.emitRecord(Code.Metadata.BasicType)
        case n: MetadataNode.DIDerivedType =>
          rec += d
          rec += n.tag
          rec += stringOrNull(n.name)
          rec += metadataOrNull(n.file)
          rec += orZero(n.line)
          rec += metadataOrNull(n.scope)
          rec += metadataOrNull(n.baseType)
          rec += orZero(n.size)
          rec += 0 // alignment
          rec += orZero(n.offset)
          rec += n.flags.bits
          rec += metadataOrNull(n.extraData)
          rec += 0 // DWARF address space
          rec += 0 // annotations
          s.emitRecord(Code.Metadata.DerivedType)
        case n: MetadataNode.DICompositeType =>
          rec += d | Code.MetadataFlags.NotUsedInOldTypeRef
          rec += n.tag
          rec += stringOrNull(n.name)
          rec += metadataOrNull(n.file)
          rec += orZero(n.line)
          rec += metadataOrNull(n.scope)
          rec += metadataOrNull(n.baseType)
          rec += orZero(n.size)
          rec += 0 // alignment
          rec += 0 // offset
          rec += n.flags.bits
          rec += metadataOrNull(n.elements)
          rec += 0 // runtime language
          rec += 0 // vtable holder
          rec += 0 // template parameters
          rec += stringOrNull(n.identifier)
          rec += 0 // discriminator
          rec += metadataOrNull(n.dataLocation)
          rec += 0 // associated
          rec += 0 // allocated
          rec += 0 // rank
          rec += 0 // annotations
          s.emitRecord(Code.Metadata.CompositeType)
        case n: MetadataNode.DISubroutineType =>
          rec += d | Code.MetadataFlags.NotUsedInOldTypeRef
          rec += 0 // flags
          rec += metadataOrNull(n.types)
          rec += 0 // calling convention
          s.emitRecord(Code.Metadata.SubroutineType)
        case n: MetadataNode.DISubrange =>
          // Version 0: the count and the lower bound as integers. Omitting either needs version 2, whose
          // operands are `i64` constants as metadata; code generation always gives both
          if (n.count == MetadataNode.Absent || n.lowerBound == MetadataNode.Absent)
            throw new UnsupportedOperationException("bitcode of a DISubrange without a count or a lower bound")
          rec += d
          rec += n.count
          pushSigned(n.lowerBound)
          s.emitRecord(Code.Metadata.Subrange)
      }
      i += 1
    }
  }

  private def isZero(data: Array[Byte]): Boolean = {
    var i = 0
    while (i < data.length && data(i) == 0) i += 1
    i == data.length
  }

  /** The index of the first zero byte, -1 if none. */
  private def indexOfZero(data: Array[Byte]): Int = {
    var i = 0
    while (i < data.length && data(i) != 0) i += 1
    if (i == data.length) -1 else i
  }

  @inline private def orZero(v: Long): Long = if (v == MetadataNode.Absent) 0 else v

  private def writeSyncScopeNames(): Unit = {
    // In the order of their ids: singlethread, then the system scope
    s.enterBlock(Code.Block.SyncScopeNames, CodeWidth.SyncScopeNames)
    pushChars(SyncScope.SingleThread.name)
    s.emitRecord(Code.SyncScope.Name)
    s.emitRecord(Code.SyncScope.Name)
    s.exitBlock()
  }

  // Functions

  private def writeFunction(f: Global.Function): Unit = {
    val b = f.body
    body = b
    s.enterBlock(Code.Block.Function, CodeWidth.Function)

    // Blocks are numbered in the order of their instructions
    blockIndex = atLeast(blockIndex, b.blocks.length)
    var l = 0
    while (l < b.blockOrder.length) { blockIndex(b.blockOrder(l)) = l; l += 1 }
    rec += b.blockOrder.length
    s.emitRecord(Code.Function.DeclareBlocks)

    // Constants not in the module's: those of the instructions and of function metadata, and their operands
    val mark = b.ordinal + 1
    val found = functionConstants
    found.clear()
    var i = 0
    while (i < b.constantsUsed.length) {
      collectConstant(b.constantsUsed(i), functionConstMarks, mark, found)
      i += 1
    }
    i = 0
    while (i < b.metadata.size) {
      b.metadata.node(i) match {
        case MetadataNode.ConstAsMD(v) if v.isConst =>
          collectConstant(v.index, functionConstMarks, mark, found)
        case _ => ()
      }
      i += 1
    }
    val cs = groupByType(found)
    i = 0
    while (i < cs.length) { functionConstIndex(cs(i)) = i; i += 1 }

    // Values: the arguments, the constants, then the results of instructions
    functionBase = numModuleValues
    firstConstant = functionBase + b.numParams
    localValue = atLeast(localValue, b.numLocals)
    i = 0
    while (i < b.numParams) { localValue(i) = i; i += 1 }
    var next = b.numParams + cs.length
    if (producesValue.length < b.insts.length) producesValue = new Array[Boolean](b.insts.length * 2)
    i = 0
    while (i < b.insts.length) {
      val produces = Inst.producesValue(b.insts(i), types)
      producesValue(i) = produces
      if (produces) {
        val r = b.results(i)
        if (r >= 0) localValue(r) = next
        next += 1
      }
      i += 1
    }

    if (cs.length > 0) writeConstants(cs, isModule = false)

    functionStrings.clear()
    functionStringIds.clear()
    functionMetadataId = atLeast(functionMetadataId, b.metadata.size)
    numberMetadata(b.metadata, numModuleMetadata, functionStrings, functionStringIds, functionMetadataId)
    if (b.metadata.size > 0) {
      s.enterBlock(Code.Block.Metadata, CodeWidth.FunctionMetadata)
      writeMetadataStrings(functionStrings)
      writeMetadataNodes(b.metadata)
      s.exitBlock()
    }

    instId = firstConstant + cs.length
    var lastLoc = -1
    i = 0
    while (i < b.insts.length) {
      val inst = b.insts(i)
      writeInstruction(inst)
      if (producesValue(i)) instId += 1
      val loc = b.debugLocs(i)
      if (loc >= 0) {
        if (loc == lastLoc) s.emitRecord(Code.Function.DebugLocAgain)
        else {
          rec += b.locLine(loc)
          rec += b.locColumn(loc)
          rec += metadataOrNull(MetadataRef(b.locScope(loc)))
          rec += metadataOrNull(MetadataRef(b.locInlinedAt(loc)))
          rec += 0 // implicit code
          s.emitRecord(Code.Function.DebugLoc)
          lastLoc = loc
        }
      }
      i += 1
    }

    if (f.subprogram.isDefined || b.attachments != null) {
      s.enterBlock(Code.Block.MetadataAttachment, CodeWidth.MetadataAttachment)
      if (f.subprogram.isDefined) {
        rec += MetadataKind.Dbg.id
        rec += metadataId(f.subprogram)
        s.emitRecord(Code.Metadata.Attachment)
      }
      if (b.attachments != null) {
        i = 0
        while (i < b.insts.length) {
          val start = b.attachments(i)
          if (start >= 0) {
            rec += i
            val count = b.attachmentPool(start)
            var k = 0
            while (k < count) {
              rec += b.attachmentPool(start + 1 + 2 * k)
              rec += metadataId(MetadataRef(b.attachmentPool(start + 2 + 2 * k)))
              k += 1
            }
            s.emitRecord(Code.Metadata.Attachment)
          }
          i += 1
        }
      }
      s.exitBlock()
    }

    s.exitBlock()
    body = null
  }

  /** `a`, or a larger array if shorter than `n`: the scratch arrays of functions. */
  private def atLeast(a: Array[Int], n: Int): Array[Int] =
    if (a.length >= n) a else new Array[Int](math.max(n, a.length * 2))

  private def block(id: BlockId): BlockIndex = blockIndex(id.raw)

  private def fastMathFlags(flags: InstFlags): Code.Flags = {
    val b = flags.bits
    var f = 0
    if ((b & InstFlags.Reassoc.bits) != 0) f |= Code.Flags.AllowReassoc
    if ((b & InstFlags.NoNaNs.bits) != 0) f |= Code.Flags.NoNaNs
    if ((b & InstFlags.NoInfs.bits) != 0) f |= Code.Flags.NoInfs
    if ((b & InstFlags.NoSignedZeros.bits) != 0) f |= Code.Flags.NoSignedZeros
    if ((b & InstFlags.AllowReciprocal.bits) != 0) f |= Code.Flags.AllowReciprocal
    if ((b & InstFlags.AllowContract.bits) != 0) f |= Code.Flags.AllowContract
    if ((b & InstFlags.ApproxFunc.bits) != 0) f |= Code.Flags.ApproxFunc
    f
  }

  /** Fast-math flags if float, the integer flags otherwise. */
  private def binaryFlags(op: BinaryOp, flags: InstFlags): Code.Flags =
    if (op.isFloat) fastMathFlags(flags) else integerFlags(flags)

  private def integerFlags(flags: InstFlags): Code.Flags = {
    val b = flags.bits
    var f = 0
    if ((b & InstFlags.NUW.bits) != 0) f |= Code.Flags.NoUnsignedWrap
    if ((b & InstFlags.NSW.bits) != 0) f |= Code.Flags.NoSignedWrap
    if ((b & InstFlags.Exact.bits) != 0) f |= Code.Flags.Exact
    if ((b & InstFlags.Disjoint.bits) != 0) f |= Code.Flags.Disjoint
    if ((b & InstFlags.NNeg.bits) != 0) f |= Code.Flags.NonNeg
    if ((b & InstFlags.SameSign.bits) != 0) f |= Code.Flags.SameSign
    f
  }

  private def gepFlags(flags: InstFlags): Code.Flags = {
    val b = flags.bits
    var f = 0
    if ((b & InstFlags.Inbounds.bits) != 0) f |= Code.Flags.GEPInbounds
    else if ((b & InstFlags.GepNUSW.bits) != 0) f |= Code.Flags.GEPNoUnsignedSignedWrap
    if ((b & InstFlags.GepNUW.bits) != 0) f |= Code.Flags.GEPNoUnsignedWrap
    f
  }

  private def pushAtomic(ordering: AtomicOrdering, scope: SyncScope): Unit = {
    rec += ordering.code
    rec += syncScope(scope)
  }

  private def pushArgs(fnTy: TypeId, args: Values): Unit = {
    val params = types.functionType(fnTy).params.length
    var i = 0
    while (i < args.length) {
      if (i < params) pushValue(args(i)) else pushValueAndType(args(i))
      i += 1
    }
  }

  /** The parent pad, `none` as the token constant the builder interned for it. */
  private def pushParentPad(parent: Value): Unit =
    if (parent.isNone) pushValue(Value.const(FunctionBuilder.noneToken(constants)))
    else pushValue(parent)

  private def writeInstruction(inst: Inst): Unit = inst match {
    case Inst.Binary(op, lhs, rhs, flags) =>
      // Readers before LLVM 18 drop `disjoint`
      if (flags.contains(InstFlags.Disjoint))
        throw new UnsupportedOperationException("bitcode of an or with disjoint")
      val forward = pushValueAndType(lhs)
      pushValue(rhs)
      rec += op.code
      val f = binaryFlags(op, flags)
      if (f != 0) rec += f
      s.emitRecord(Code.Function.Binop, if (forward) 0 else if (f != 0) binopFlagsAbbrev else binopAbbrev)
    case Inst.FNeg(v, flags) =>
      val forward = pushValueAndType(v)
      rec += 0 // fneg
      val f = fastMathFlags(flags)
      if (f != 0) rec += f
      s.emitRecord(Code.Function.Unop, if (forward) 0 else if (f != 0) unopFlagsAbbrev else unopAbbrev)
    case Inst.Cast(op, v, to, flags) =>
      val forward = pushValueAndType(v)
      rec += ty(to)
      rec += op.code
      // Readers before LLVM 18 reject the field of `nneg` and of `trunc`'s wrap flags
      if (!flags.isEmpty) throw new UnsupportedOperationException(s"bitcode of a ${op.name} with flags")
      s.emitRecord(Code.Function.Cast, if (forward) 0 else castAbbrev)
    case Inst.ICmp(pred, lhs, rhs, flags) =>
      val forward = pushValueAndType(lhs)
      val forwardRhs = valueId(rhs) >= instId
      pushValue(rhs)
      rec += pred.code
      // Readers before LLVM 20 reject the field of `samesign`
      if (!flags.isEmpty) throw new UnsupportedOperationException("bitcode of an icmp with flags")
      s.emitRecord(Code.Function.Cmp2, if (forward || forwardRhs) 0 else icmpAbbrev)
    case Inst.FCmp(pred, lhs, rhs, flags) =>
      pushValueAndType(lhs)
      pushValue(rhs)
      rec += pred.code
      val f = fastMathFlags(flags)
      if (f != 0) rec += f
      s.emitRecord(Code.Function.Cmp2)
    case Inst.Select(cond, ifTrue, ifFalse, flags) =>
      pushValueAndType(ifTrue)
      pushValue(ifFalse)
      pushValueAndType(cond)
      val f = fastMathFlags(flags)
      if (f != 0) rec += f
      s.emitRecord(Code.Function.VSelect)
    case Inst.ExtractValue(agg, indices) =>
      pushValueAndType(agg)
      pushInts(indices)
      s.emitRecord(Code.Function.ExtractValue)
    case Inst.InsertValue(agg, v, indices) =>
      pushValueAndType(agg)
      pushValueAndType(v)
      pushInts(indices)
      s.emitRecord(Code.Function.InsertValue)
    case Inst.ExtractElement(vec, idx) =>
      pushValueAndType(vec)
      pushValueAndType(idx)
      s.emitRecord(Code.Function.ExtractElement)
    case Inst.InsertElement(vec, v, idx) =>
      pushValueAndType(vec)
      pushValue(v)
      pushValueAndType(idx)
      s.emitRecord(Code.Function.InsertElement)
    case Inst.ShuffleVector(a, b, mask) =>
      pushValueAndType(a)
      pushValue(b)
      pushValue(Value.const(FunctionBuilder.shuffleMask(constants, mask)))
      s.emitRecord(Code.Function.ShuffleVector)
    case Inst.Alloca(t, count, align, addrSpace) =>
      val n = if (count.isNone) Value.const(FunctionBuilder.oneElement(constants)) else count
      rec += ty(t)
      rec += ty(typeOfValue(n))
      rec += valueId(n)
      val a = encodedAlign(align)
      rec += (a & ((1 << Code.Alloca.AlignLowerBits) - 1)) | Code.Alloca.ExplicitType |
        (a >> Code.Alloca.AlignLowerBits) << Code.Alloca.AlignUpperShift
      if (!addrSpace.isDefault) rec += addrSpace.number
      s.emitRecord(Code.Function.Alloca)
    case Inst.Load(t, ptr, align, volatile, ordering, scope) =>
      val forward = pushValueAndType(ptr)
      rec += ty(t)
      rec += encodedAlign(align)
      rec += (if (volatile) 1 else 0)
      if (ordering != AtomicOrdering.NotAtomic) {
        pushAtomic(ordering, scope)
        s.emitRecord(Code.Function.LoadAtomic)
      } else s.emitRecord(Code.Function.Load, if (forward) 0 else loadAbbrev)
    case Inst.Store(v, ptr, align, volatile, ordering, scope) =>
      val forwardPtr = pushValueAndType(ptr)
      val forwardVal = pushValueAndType(v)
      rec += encodedAlign(align)
      rec += (if (volatile) 1 else 0)
      if (ordering != AtomicOrdering.NotAtomic) {
        pushAtomic(ordering, scope)
        s.emitRecord(Code.Function.StoreAtomic)
      } else s.emitRecord(Code.Function.Store, if (forwardPtr || forwardVal) 0 else storeAbbrev)
    case Inst.Fence(ordering, scope) =>
      pushAtomic(ordering, scope)
      s.emitRecord(Code.Function.Fence)
    case Inst.CmpXchg(ptr, cmp, newValue, align, volatile, weak, success, failure, scope) =>
      pushValueAndType(ptr)
      pushValueAndType(cmp)
      pushValue(newValue)
      rec += (if (volatile) 1 else 0)
      pushAtomic(success, scope)
      rec += failure.code
      rec += (if (weak) 1 else 0)
      rec += encodedAlign(align)
      s.emitRecord(Code.Function.CmpXchg)
    case Inst.AtomicRMW(op, ptr, v, align, volatile, ordering, scope) =>
      pushValueAndType(ptr)
      pushValueAndType(v)
      rec += op.code
      rec += (if (volatile) 1 else 0)
      pushAtomic(ordering, scope)
      rec += encodedAlign(align)
      s.emitRecord(Code.Function.AtomicRMW)
    case Inst.GetElementPtr(source, base, indices, flags) =>
      val f = gepFlags(flags)
      // Readers before LLVM 19 read the field as `inbounds`: `nusw` or `nuw` alone would add it
      if (f != 0 && (f & Code.Flags.GEPInbounds) == 0)
        throw new UnsupportedOperationException("bitcode of a getelementptr with nusw or nuw without inbounds")
      rec += f
      rec += ty(source)
      pushValueAndType(base)
      var i = 0
      while (i < indices.length) { pushValueAndType(indices(i)); i += 1 }
      // The abbreviation's flags field is 1 bit
      s.emitRecord(Code.Function.GEP, if (f <= 1) gepAbbrev else 0)
    case Inst.Phi(t, values, from, flags) =>
      rec += ty(t)
      var i = 0
      while (i < values.length) {
        pushSigned(instId.toLong - valueId(values(i)))
        rec += block(from(i))
        i += 1
      }
      val f = fastMathFlags(flags)
      if (f != 0) rec += f
      s.emitRecord(Code.Function.Phi)
    case Inst.Call(fnTy, callee, args, cc, attrs, tail, flags) =>
      rec += attrs.raw
      val f = fastMathFlags(flags)
      val ccv = Code.Call.packFlags(
        cc.code,
        isTail = tail == TailCallKind.Tail,
        isMustTail = tail == TailCallKind.MustTail,
        isNoTail = tail == TailCallKind.NoTail,
        hasFastMath = f != 0
      )
      rec += ccv
      if (f != 0) rec += f
      rec += ty(fnTy)
      val forwardCallee = pushValueAndType(callee)
      val paramCount = types.functionType(fnTy).params.length
      var canAbbrev = f == 0 && ccv < (1L << 18) && !forwardCallee && args.length == paramCount
      var ai = 0
      while (ai < args.length) {
        val a = args(ai)
        if (ai < paramCount) {
          if (canAbbrev && valueId(a) >= instId) canAbbrev = false
          pushValue(a)
        } else {
          pushValueAndType(a)
        }
        ai += 1
      }
      s.emitRecord(Code.Function.Call, if (canAbbrev) callAbbrev else 0)
    case Inst.Invoke(fnTy, callee, args, cc, attrs, normal, unwind) =>
      rec += attrs.raw
      rec += Code.Call.packInvokeFlags(cc.code)
      rec += block(normal)
      rec += block(unwind)
      rec += ty(fnTy)
      pushValueAndType(callee)
      pushArgs(fnTy, args)
      s.emitRecord(Code.Function.Invoke)
    case Inst.LandingPad(t, cleanup, clauses, filters) =>
      rec += ty(t)
      rec += (if (cleanup) 1 else 0)
      rec += clauses.length
      var i = 0
      while (i < clauses.length) {
        rec += (if (filters(i)) Code.LandingPad.Filter else Code.LandingPad.Catch)
        pushValueAndType(clauses(i))
        i += 1
      }
      s.emitRecord(Code.Function.LandingPad)
    case Inst.CatchSwitch(parent, handlers, unwind) =>
      pushParentPad(parent)
      rec += handlers.length
      var i = 0
      while (i < handlers.length) { rec += block(handlers(i)); i += 1 }
      if (!unwind.isNone) rec += block(unwind)
      s.emitRecord(Code.Function.CatchSwitch)
    case Inst.CatchPad(catchSwitch, args) =>
      pushValue(catchSwitch)
      pushPadArgs(args)
      s.emitRecord(Code.Function.CatchPad)
    case Inst.CleanupPad(parent, args) =>
      pushParentPad(parent)
      pushPadArgs(args)
      s.emitRecord(Code.Function.CleanupPad)
    case Inst.CatchRet(pad, to) =>
      pushValue(pad)
      rec += block(to)
      s.emitRecord(Code.Function.CatchRet)
    case Inst.CleanupRet(pad, unwind) =>
      pushValue(pad)
      if (!unwind.isNone) rec += block(unwind)
      s.emitRecord(Code.Function.CleanupRet)
    case Inst.Resume(v) =>
      pushValueAndType(v)
      s.emitRecord(Code.Function.Resume)
    case Inst.VAArg(list, t) =>
      rec += ty(typeOfValue(list))
      pushValue(list)
      rec += ty(t)
      s.emitRecord(Code.Function.VAArg)
    case Inst.Freeze(v) =>
      pushValueAndType(v)
      s.emitRecord(Code.Function.Freeze)
    case Inst.Ret(v) =>
      if (v.isNone) s.emitRecord(Code.Function.Ret, retVoidAbbrev)
      else {
        val forward = pushValueAndType(v)
        s.emitRecord(Code.Function.Ret, if (forward) 0 else retValueAbbrev)
      }
    case Inst.Branch(to) =>
      rec += block(to)
      s.emitRecord(Code.Function.Br, brAbbrev)
    case Inst.CondBranch(cond, ifTrue, ifFalse) =>
      rec += block(ifTrue)
      rec += block(ifFalse)
      val forwardCond = valueId(cond) >= instId
      pushValue(cond)
      s.emitRecord(Code.Function.Br, if (forwardCond) 0 else condBrAbbrev)
    case Inst.Switch(cond, default, cases, targets) =>
      rec += ty(typeOfValue(cond))
      pushValue(cond)
      rec += block(default)
      var i = 0
      while (i < cases.length) {
        rec += valueId(cases(i))
        rec += block(targets(i))
        i += 1
      }
      s.emitRecord(Code.Function.Switch)
    case Inst.Unreachable =>
      s.emitRecord(Code.Function.Unreachable, unreachableAbbrev)
  }

  private def pushInts(is: Array[Int]): Unit = {
    var i = 0
    while (i < is.length) { rec += is(i); i += 1 }
  }

  private def pushPadArgs(args: Values): Unit = {
    rec += args.length
    var i = 0
    while (i < args.length) { pushValueAndType(args(i)); i += 1 }
  }

  private def writeValueSymbolTable(vstOffsetAt: Long, functionOffsets: IntBuf): Unit = {
    // In words from the start of the bitcode
    s.backpatchWord(vstOffsetAt, (s.bitPosition / 32).toInt)
    s.enterBlock(Code.Block.ValueSymtab, CodeWidth.ValueSymtab)
    // [function: value id, offset of its block in words]
    val entryAbbrev = s.defineAbbrev(abbrev(literal(Code.ValueSymtab.FunctionEntry), Field.large, Field.large))
    var i = 0
    var k = 0
    while (i < numGlobals) {
      m.globals(globalOrder(i)) match {
        case f: Global.Function if !f.isDeclaration =>
          rec += i
          rec += functionOffsets(k)
          s.emitRecord(Code.ValueSymtab.FunctionEntry, entryAbbrev)
          k += 1
        case _ => ()
      }
      i += 1
    }
    s.exitBlock()
  }

  private def writeStrtab(): Unit = {
    s.enterBlock(Code.Block.Strtab, CodeWidth.Strtab)
    // [blob: the names, not terminated]
    val blobAbbrev = s.defineAbbrev(abbrev(literal(Code.Strtab.Blob), blob))
    s.emitRecordWithBlob(Code.Strtab.Blob, blobAbbrev, strtab.array, strtab.size)
    s.exitBlock()
  }
}

private[ir] object BitcodeEncoder {

  /** The number of a value: a global, a constant, an argument or the result of an instruction */
  type ValueId = Int

  /** The number of a type in the type table written */
  type TypeIndex = Int

  /** The number of a metadata string or node */
  type MetadataId = Int

  /** The number of an attribute group, from 1 */
  type AttributeGroupId = Int

  /** The number of a basic block in its function, in the order of its instructions */
  type BlockIndex = Int

  /** The width of the abbreviation ids of each block, as LLVM writes them: room for its fixed and defined ones */
  object CodeWidth {
    final val Identification = 5
    final val Module = 3
    final val ParamAttr = 3
    final val ParamAttrGroup = 3
    final val Type = 4
    final val Constants = 4
    final val MetadataKind = 3
    final val Metadata = 4
    final val FunctionMetadata = 3
    final val SyncScopeNames = 2
    final val Function = 5
    final val MetadataAttachment = 3
    final val ValueSymtab = 4
    final val Strtab = 3
  }

  /** The encodings of the fields of abbreviations, as LLVM writes them. A VBR's chunk is as wide as the usual value. */
  object Field {
    import BitstreamWriter.{Operand, fixed, literal, vbr}

    /** A boolean */
    val flag: Operand = fixed(1)

    /** A cast, unary or binary opcode: all are below 16 */
    val opcode: Operand = fixed(4)

    /** The optional or fast-math flags of an instruction */
    val operatorFlags: Operand = fixed(8)

    /** A linkage: all are below 32 */
    val linkage: Operand = fixed(5)

    /** A byte of a string */
    val char8: Operand = fixed(8)

    /** A character of a string all of whose characters are 7-bit */
    val char7: Operand = fixed(7)

    /** A word, so that it can be patched once its value is known */
    val word: Operand = fixed(32)

    /** An operand of an instruction: a value id relative to it */
    val relativeValue: Operand = vbr(6)

    /** An alignment: log2 + 1, 0 if none */
    val alignment: Operand = vbr(4)

    /** A number usually small */
    val small: Operand = vbr(6)

    /** A number usually large: an absolute value id, an offset, a length */
    val large: Operand = vbr(8)

    /** A field always 0: it takes no bits */
    val zero: Operand = literal(0)
  }

  /** Zero-boxing open-addressing String -> non-negative Int map (-1 indicates absent). */
  private final class StringIntMap(initialCap: Int = 16) {
    private var cap = {
      var c = 16
      while (c < initialCap) c <<= 1
      c
    }
    private var keys = new Array[String](cap)
    private var values = {
      val a = new Array[Int](cap)
      java.util.Arrays.fill(a, -1)
      a
    }
    private var _size = 0

    def size: Int = _size
    def isEmpty: Boolean = _size == 0

    private def slot(h: Int): Int = {
      val mixed = h ^ (h >>> 16)
      mixed & (cap - 1)
    }

    def get(key: String): Int = {
      if (key == null) return -1
      var i = slot(key.hashCode)
      while (true) {
        val k = keys(i)
        if (k == null) return -1
        if ((k eq key) || k == key) return values(i)
        i = (i + 1) & (cap - 1)
      }
      -1
    }

    def contains(key: String): Boolean = get(key) >= 0

    def put(key: String, value: Int): Unit = {
      assert(value >= 0, s"StringIntMap value must be non-negative: $value")
      var i = slot(key.hashCode)
      while (true) {
        val k = keys(i)
        if (k == null) {
          if (_size * 10 >= cap * 7) {
            rehash(cap << 1)
            i = slot(key.hashCode)
            while (keys(i) != null) i = (i + 1) & (cap - 1)
          }
          keys(i) = key
          values(i) = value
          _size += 1
          return
        }
        if ((k eq key) || k == key) {
          values(i) = value
          return
        }
        i = (i + 1) & (cap - 1)
      }
    }

    def clear(): Unit = {
      if (_size > 0) {
        java.util.Arrays.fill(keys.asInstanceOf[Array[AnyRef]], null)
        java.util.Arrays.fill(values, -1)
        _size = 0
      }
    }

    private def rehash(newCap: Int): Unit = {
      val oldKeys = keys
      val oldValues = values
      cap = newCap
      keys = new Array[String](cap)
      values = new Array[Int](cap)
      java.util.Arrays.fill(values, -1)
      var i = 0
      while (i < oldKeys.length) {
        val k = oldKeys(i)
        if (k != null) {
          var idx = slot(k.hashCode)
          while (keys(idx) != null) idx = (idx + 1) & (cap - 1)
          keys(idx) = k
          values(idx) = oldValues(i)
        }
        i += 1
      }
    }
  }
}
