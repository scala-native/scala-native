// scalafmt: { maxColumn = 120 }
package scala.scalanative.codegen.llvm.ir

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}

import scala.sys.process._

import org.junit.Assert._
import org.junit.{Assume, Test}

import scala.scalanative.codegen.CodeGenSpec

class BitcodeWriterTest {
  import BitcodeWriterTest._

  // The bitstream

  private def bits(f: BitstreamWriter => Unit): Seq[Int] = {
    val s = new BitstreamWriter(16)
    f(s)
    val out = s.finish()
    (0 until out.size).map(out(_) & 0xff)
  }

  @Test def packsFieldsFromTheLowestBit(): Unit =
    assertEquals(
      Seq(0x42, 0x43, 0xc0, 0xde),
      bits { s =>
        s.emit('B', 8); s.emit('C', 8); s.emit(0x0, 4); s.emit(0xc, 4); s.emit(0xe, 4); s.emit(0xd, 4)
      }
    )

  @Test def writesVBRInChunks(): Unit = {
    // 5 fits in one chunk of VBR6, 100 needs two: 100 = 0b11_00100 -> 1_00100, 0_00011
    assertEquals(Seq(5, 0, 0, 0), bits(_.emitVBR(5, 6)))
    assertEquals(Seq(0x24 | (3 << 6), 0, 0, 0), bits(_.emitVBR(100, 6)))
    // An unsigned 64 bits value: 11 chunks of VBR8
    val s = new BitstreamWriter(16)
    s.emitVBR(-1L, 8)
    assertEquals(64 / 7 * 8 + 8, s.bitPosition.toInt)
  }

  @Test def patchesTheLengthOfBlocks(): Unit = {
    val out = bits { s =>
      s.enterBlock(8, 3)
      s.record += 1
      s.emitRecord(1)
      s.exitBlock()
    }
    // ENTER_SUBBLOCK with a 2 bits code, block 8, width 3, aligned, then the length in words
    assertEquals(Seq(0x21, 0x0c, 0, 0), out.take(4))
    assertEquals(Seq(1, 0, 0, 0), out.slice(4, 8))
    assertEquals(12, out.length)
  }

  @Test def backpatchesWordsAtAnyBit(): Unit = {
    val s = new BitstreamWriter(16)
    s.emit(1, 3)
    val at = s.bitPosition
    s.emit(0, 32)
    s.emit(1, 5)
    // Completes the second word
    s.emit(0, 24)
    s.backpatchWord(at, 0xffffffff)
    val out = s.finish()
    assertEquals(0xf9, out(0) & 0xff)
    assertEquals(0xff, out(3) & 0xff)
    assertEquals(0x0f, out(4) & 0xff)
  }

  @Test def encodesChar6(): Unit = {
    assertEquals(0, BitstreamWriter.char6('a'))
    assertEquals(26, BitstreamWriter.char6('A'))
    assertEquals(52, BitstreamWriter.char6('0'))
    assertEquals(62, BitstreamWriter.char6('.'))
    assertEquals(63, BitstreamWriter.char6('_'))
    assertFalse(BitstreamWriter.isChar6('$'))
  }

  @Test def writesTheBitcodeMagicAndStartsWithIdentification(): Unit = {
    val bc = BitcodeWriter.encode(TextWriterTest.hello())
    assertEquals(Seq(0x42, 0x43, 0xc0, 0xde), (0 until 4).map(bc.get(_) & 0xff))
    // ENTER_SUBBLOCK of IDENTIFICATION_BLOCK (13): 0b01 then VBR8 13
    assertEquals(0x35, bc.get(4) & 0xff)
  }

  @Test def refusesSubrangesWithoutCountOrLowerBound(): Unit =
    for (range <- Seq(
          MetadataNode.DISubrange(MetadataNode.Absent, 0),
          MetadataNode.DISubrange(4, MetadataNode.Absent)
        )) {
      val m = new ModuleBuilder
      m.namedMetadata("ranges", m.metadata.tuple(m.metadata.unique(range)))
      val module = m.finish()
      try {
        BitcodeWriter.encode(module)
        fail(s"encoded $range")
      } catch { case _: UnsupportedOperationException => () }
    }

  private def assertRefused[E <: Exception](m: Module)(implicit tag: scala.reflect.ClassTag[E]): Unit =
    try {
      BitcodeWriter.encode(m)
      fail("encoded")
    } catch { case e: Exception if tag.runtimeClass.isInstance(e) => () }

  @Test def refusesNullCharactersInStringAttributes(): Unit = {
    val m = new ModuleBuilder
    import m.{attributes, types}
    val f = m.function(
      "f",
      types.function(types.void, TypeIds.empty, varargs = false),
      attributeList = attributes.list(fn = attributes.set(Attribute.Str("k", "a\u0000b")))
    )
    m.place(f)
    assertRefused[IllegalArgumentException](m.finish())
  }

  @Test def refusesGlobalsInComdatsNotPlaced(): Unit = {
    val m = new ModuleBuilder
    import m.{constants, types}
    val cd = m.comdat("c")
    val g = m.variable("c", isConstant = true, Value.const(constants.int(types.i32, 1)), GlobalAttrs(comdat = cd))
    m.place(g)
    assertRefused[IllegalArgumentException](m.finish())
  }

  @Test def refusesGetElementPtrWithNoWrapFlagsButNotInbounds(): Unit = {
    val m = new ModuleBuilder
    import m.{constants, types}
    val f = m.function("f", types.function(types.ptr, TypeIds(types.ptr), varargs = false))
    val fb = m.define(f)
    fb.startBlock(fb.newBlock())
    val r = fb.newLocal(types.ptr)
    fb.gep(types.i8, fb.arg(0), Values(Value.const(constants.int(types.i64, 1))), r, InstFlags.GepNUW)
    fb.ret(Value.local(r))
    fb.finish()
    m.place(f)
    assertRefused[UnsupportedOperationException](m.finish())
  }

  @Test def refusesConstantGetElementPtrWithNoWrapFlags(): Unit = {
    val m = new ModuleBuilder
    import m.{constants, types}
    val base = m.variable("base", types.i8, isConstant = true)
    val one = Value.const(constants.int(types.i64, 1))
    val p = m.gepExpr(types.i8, Value.global(base), Values(one), InstFlags.Inbounds | InstFlags.GepNUW)
    val g = m.variable("p", isConstant = true, Value.const(p), GlobalAttrs.default)
    Seq(base, g).foreach(m.place)
    assertRefused[UnsupportedOperationException](m.finish())
  }

  @Test def refusesCastAndCompareFlags(): Unit =
    for (flagged <- Seq(true, false)) {
      val m = new ModuleBuilder
      import m.types
      val f = m.function("f", types.function(types.i64, TypeIds(types.i32), varargs = false))
      val fb = m.define(f)
      fb.startBlock(fb.newBlock())
      val r = fb.newLocal(types.i64)
      if (flagged) fb.cast(CastOp.ZExt, fb.arg(0), types.i64, r, InstFlags.NNeg)
      else {
        val c = fb.newLocal(types.i1)
        fb.icmp(IntPredicate.Ult, fb.arg(0), fb.arg(0), c, InstFlags.SameSign)
        fb.cast(CastOp.ZExt, Value.local(c), types.i64, r)
      }
      fb.ret(Value.local(r))
      fb.finish()
      m.place(f)
      assertRefused[UnsupportedOperationException](m.finish())
    }

  @Test def refusesTheMemoryAttribute(): Unit = {
    val m = new ModuleBuilder
    import m.{attributes, types}
    val f = m.function(
      "f",
      types.function(types.void, TypeIds.empty, varargs = false),
      attributeList = attributes.list(fn = attributes.set(Attribute.IntAttr(AttributeKind.Memory, 0)))
    )
    m.place(f)
    assertRefused[UnsupportedOperationException](m.finish())
  }

  @Test def refusesDisjointOr(): Unit = {
    val m = new ModuleBuilder
    import m.types
    val f = m.function("f", types.function(types.i32, TypeIds(types.i32, types.i32), varargs = false))
    val fb = m.define(f)
    fb.startBlock(fb.newBlock())
    val r = fb.newLocal(types.i32)
    fb.bin(BinaryOp.Or, fb.arg(0), fb.arg(1), r, InstFlags.Disjoint)
    fb.ret(Value.local(r))
    fb.finish()
    m.place(f)
    assertRefused[UnsupportedOperationException](m.finish())
  }

  @Test def shuffleMaskIsCopied(): Unit = {
    val m = new ModuleBuilder
    import m.types
    val vec = types.vector(4, types.i32)
    val f = m.function("f", types.function(vec, TypeIds(vec, vec), varargs = false))
    val fb = m.define(f)
    fb.startBlock(fb.newBlock())
    val mask = Array(0, 1, 2, 3)
    val r = fb.newLocal(vec)
    fb.shuffleVector(fb.arg(0), fb.arg(1), mask, r)
    mask(0) = 4
    fb.ret(Value.local(r))
    val body = fb.finish()
    m.place(f)
    assertEquals(Some(Seq(0, 1, 2, 3)), body.insts.collectFirst { case s: Inst.ShuffleVector => s.mask.toSeq })
    roundTrip(m.finish())
  }

  @Test def isDeterministic(): Unit =
    assertEquals(BitcodeWriter.encode(TextWriterTest.hello()), BitcodeWriter.encode(TextWriterTest.hello()))

  // Modules parsed by LLVM: the bitcode must give the module the text gives

  @Test def helloWorld(): Unit = roundTrip(TextWriterTest.hello())
  @Test def loopWithPhiAndSwitch(): Unit = roundTrip(TextWriterTest.loop())
  @Test def constantsAndExpressions(): Unit = roundTrip(TextWriterTest.constantsModule())
  @Test def exceptionHandling(): Unit = roundTrip(TextWriterTest.exceptionHandling())
  @Test def metadataCycle(): Unit = roundTrip(TextWriterTest.metadataCycle())
  @Test def functionMetadata(): Unit = roundTrip(TextWriterTest.functionMetadata())

  @Test def forwardReferences(): Unit = {
    val m = new ModuleBuilder
    import m.{constants, names, types}
    val i64 = types.i64
    val f = m.function("f", types.function(i64, TypeIds(i64), varargs = false))
    val fb = m.define(f, Names(names.name("n")))
    val entry, late, early = fb.newBlock()
    val sum = fb.newLocal(i64)
    val twice = fb.newLocal(i64)
    fb.startBlock(entry)
    fb.br(late)
    // Laid out before the block defining what it uses
    fb.startBlock(early)
    fb.bin(BinaryOp.Mul, Value.local(sum), Value.local(sum), twice)
    fb.ret(Value.local(twice))
    fb.startBlock(late)
    fb.bin(BinaryOp.Add, fb.arg(0), Value.const(constants.int(i64, 1)), sum, InstFlags.NSW)
    fb.br(early)
    fb.finish()
    m.place(f)
    roundTrip(m.finish())
  }

  @Test def instructions(): Unit = {
    val m = new ModuleBuilder("x86_64-unknown-linux-gnu")
    import m.{constants, names, types}
    val i32 = types.i32
    val i64 = types.i64
    val dbl = types.double
    val ptr = types.ptr
    val vec = types.vector(4, i32)
    val pair = types.struct(i32, dbl)
    val node = types.named("node")
    types.setBody(node, TypeIds(i64, ptr, types.array(2, pair)), packed = false)
    m.placeType(node)
    val fnTy = types.function(i32, TypeIds(i32, ptr, dbl, vec), varargs = false)
    val printf = m.function("printf", types.function(i32, TypeIds(ptr), varargs = true))
    val f = m.function("f", fnTy)
    val fb = m.define(f)
    def c32(v: Long) = Value.const(constants.int(i32, v))
    def c64(v: Long) = Value.const(constants.int(i64, v))
    var n = 0
    def local(t: TypeId) = { n += 1; fb.newLocal(t, names.name("v", n, "")) }
    fb.startBlock(fb.newBlock(names.name("entry")))
    val x = fb.arg(0)
    val p = fb.arg(1)
    val d = fb.arg(2)
    val v = fb.arg(3)
    val slot = local(ptr)
    fb.alloca(node, slot, align = Alignment(16))
    val slots = local(ptr)
    fb.alloca(i32, slots, count = c64(4))
    val a = local(i32); fb.bin(BinaryOp.Add, x, c32(7), a, InstFlags.NUW | InstFlags.NSW)
    val b = local(i32); fb.bin(BinaryOp.SDiv, Value.local(a), c32(3), b, InstFlags.Exact)
    val e = local(dbl); fb.bin(BinaryOp.FMul, d, d, e, InstFlags.Fast)
    val e2 = local(dbl); fb.bin(BinaryOp.FAdd, Value.local(e), d, e2, InstFlags.NoNaNs | InstFlags.AllowContract)
    val neg = local(dbl); fb.fneg(Value.local(e2), neg)
    val w = local(i64); fb.cast(CastOp.SExt, Value.local(b), i64, w)
    val fi = local(i32); fb.cast(CastOp.FPToSI, Value.local(neg), i32, fi)
    val cmp = local(types.i1); fb.icmp(IntPredicate.Slt, Value.local(fi), x, cmp)
    val fcmp = local(types.i1); fb.fcmp(FloatPredicate.Une, d, Value.const(constants.double(0.0)), fcmp)
    val sel = local(i32); fb.select(Value.local(cmp), Value.local(a), Value.local(b), sel)
    val field = local(ptr)
    fb.gep(node, Value.local(slot), Values(c64(0), c32(2), c64(1), c32(1)), field, InstFlags.Inbounds)
    fb.store(Value.local(e2), Value.local(field), align = Alignment(8))
    val loaded = local(dbl); fb.load(dbl, Value.local(field), loaded, volatile = true)
    val vol = local(i32)
    fb.load(i32, p, vol, align = Alignment(4), ordering = AtomicOrdering.Acquire)
    fb.store(
      Value.local(vol),
      p,
      align = Alignment(4),
      ordering = AtomicOrdering.SeqCst,
      scope = SyncScope.SingleThread
    )
    fb.fence(AtomicOrdering.SeqCst)
    val old = local(i32)
    fb.atomicRMW(AtomicRMWOp.Add, p, c32(1), old, align = Alignment(4), ordering = AtomicOrdering.Monotonic)
    val xchg = local(types.struct(i32, types.i1))
    fb.cmpXchg(
      p,
      Value.local(old),
      c32(0),
      xchg,
      align = Alignment(4),
      success = AtomicOrdering.AcqRel,
      failure = AtomicOrdering.Acquire
    )
    val got = local(i32); fb.extractValue(Value.local(xchg), Array(0), got)
    val agg = local(pair)
    fb.insertValue(Value.const(constants.undef(pair)), Value.local(got), Array(0), agg)
    val elem = local(i32); fb.extractElement(v, c32(2), elem)
    val vec2 = local(vec); fb.insertElement(v, Value.local(elem), c32(0), vec2)
    val shuffled = local(vec); fb.shuffleVector(v, Value.local(vec2), Array(0, 4, -1, 3), shuffled)
    val frozen = local(i32); fb.freeze(Value.local(sel), frozen)
    val fmt = m.variable(
      "fmt",
      isConstant = true,
      Value.const(constants.data(types.array(4, types.i8), "%d\n\u0000".getBytes(UTF_8))),
      GlobalAttrs(linkage = Linkage.Private, unnamedAddr = UnnamedAddr.Global)
    )
    fb.call(
      m.global(printf).valueType,
      Value.global(printf),
      Values(Value.global(fmt), Value.local(frozen), Value.local(loaded)),
      local(i32),
      tail = TailCallKind.Tail
    )
    val ret = local(i32); fb.bin(BinaryOp.Xor, Value.local(frozen), Value.local(got), ret)
    fb.ret(Value.local(ret))
    fb.finish()
    Seq(printf, fmt, f).foreach(m.place)
    roundTrip(m.finish())
  }

  @Test def vectorOperations(): Unit = {
    val m = new ModuleBuilder("x86_64-unknown-linux-gnu")
    import m.{constants, names, types}
    val ints = types.vector(4, types.i32)
    val floats = types.vector(4, types.float)
    val f = m.function("f", types.function(ints, TypeIds(ints, floats, types.i32), varargs = false))
    val fb = m.define(f)
    var n = 0
    def local(t: TypeId) = { n += 1; fb.newLocal(t, names.name("v", n, "")) }
    fb.startBlock(fb.newBlock(names.name("entry")))
    val a = fb.arg(0)
    val x = fb.arg(1)
    val mask = types.vector(4, types.i1)
    val less = local(mask); fb.icmp(IntPredicate.Slt, a, a, less)
    val equal = local(mask); fb.fcmp(FloatPredicate.Oeq, x, x, equal)
    val both = local(mask); fb.bin(BinaryOp.And, Value.local(less), Value.local(equal), both)
    val wide = local(ints); fb.cast(CastOp.SExt, Value.local(both), ints, wide)
    val asFloat = local(floats); fb.cast(CastOp.SIToFP, Value.local(wide), floats, asFloat)
    val narrow = local(types.vector(4, types.i8))
    fb.cast(CastOp.Trunc, Value.local(wide), types.vector(4, types.i8), narrow)
    val longs = types.vector(2, types.i64)
    val bits = local(longs); fb.cast(CastOp.BitCast, Value.local(asFloat), longs, bits)
    val back = local(ints); fb.cast(CastOp.BitCast, Value.local(bits), ints, back)
    val one = Value.const(m.aggregate(ints, Values((1 to 4).map(i => Value.const(constants.int(types.i32, i))): _*)))
    val sum = local(ints); fb.bin(BinaryOp.Add, Value.local(back), one, sum)
    val changed = local(ints); fb.insertElement(Value.local(sum), fb.arg(2), fb.arg(2), changed)
    fb.ret(Value.local(changed))
    fb.finish()
    m.place(f)
    roundTrip(m.finish())
  }

  @Test def globalsAndAttributes(): Unit = {
    val m = new ModuleBuilder("x86_64-unknown-linux-gnu")
    import m.{attributes, constants, types}
    val i32 = types.i32
    val cd = m.comdat("shared", ComdatKind.Any)
    m.placeComdat(cd)
    val shared = m.variable(
      "shared",
      isConstant = false,
      Value.const(constants.int(i32, 3)),
      GlobalAttrs(linkage = Linkage.LinkOnceODR, comdat = cd, align = Alignment(8), section = "__DATA,__data")
    )
    val tls = m.variable(
      "tls",
      isConstant = false,
      Value.const(constants.zero(i32)),
      GlobalAttrs(threadLocal = ThreadLocalMode.InitialExec, visibility = Visibility.Hidden, dsoLocal = true)
    )
    val text = m.variable(
      "π \"quoted\"",
      isConstant = true,
      Value.const(constants.data(types.array(5, types.i8), Array[Byte](1, 0, 2, -1, 0))),
      GlobalAttrs(linkage = Linkage.Internal)
    )
    val word = m.variable(
      "word",
      isConstant = true,
      Value.const(constants.data(types.array(6, types.i8), "hello\u0000".getBytes(UTF_8))),
      GlobalAttrs(linkage = Linkage.Private)
    )
    val empty = m.variable(
      "empty",
      isConstant = true,
      Value.const(constants.data(types.array(0, types.i8), Array.emptyByteArray)),
      GlobalAttrs.default
    )
    val zeros = m.variable(
      "zeros",
      isConstant = true,
      Value.const(constants.data(types.array(2, types.i8), new Array[Byte](2))),
      GlobalAttrs.default
    )
    val wide = m.variable(
      "wide",
      isConstant = true,
      Value.const(constants.wideInt(types.int(128), Array(-2L))),
      GlobalAttrs.default
    )
    val fnAttrs = attributes.set(
      Attribute.Enum(AttributeKind.NoUnwind),
      Attribute.Enum(AttributeKind.NoInline),
      Attribute.Str("frame-pointer", "all"),
      Attribute.Str("no-builtins", "")
    )
    val paramAttrs = attributes.set(
      Attribute.Enum(AttributeKind.NonNull),
      Attribute.IntAttr(AttributeKind.Dereferenceable, 16),
      Attribute.IntAttr(AttributeKind.Align, 8)
    )
    val retAttrs = attributes.set(Attribute.Enum(AttributeKind.NoAlias))
    val byval = attributes.set(Attribute.TypeAttr(AttributeKind.ByVal, types.array(4, i32)))
    val fnTy = types.function(types.ptr, TypeIds(types.ptr, types.ptr), varargs = false)
    val g = m.function(
      "g",
      fnTy,
      attributeList = attributes.list(fnAttrs, retAttrs, Seq(paramAttrs, byval)),
      attrs = GlobalAttrs(dllStorage = DLLStorageClass.Export),
      callingConv = CallingConv.Fast
    )
    val fb = m.define(g)
    fb.startBlock(fb.newBlock())
    fb.ret(fb.arg(0))
    fb.finish()
    val alias = m.variable("alias", types.ptr, isConstant = true)
    m.defineAlias(alias, i32, Value.global(shared), GlobalAttrs(linkage = Linkage.Internal))
    val asm = m.function("asm", types.function(types.void, TypeIds.empty, varargs = false))
    val ab = m.define(asm)
    ab.startBlock(ab.newBlock())
    ab.call(
      types.function(types.void, TypeIds.empty, varargs = false),
      Value.const(
        constants.inlineAsm(types.function(types.void, TypeIds.empty, varargs = false), "nop", "~{memory}", true)
      ),
      Values.empty
    )
    ab.retVoid()
    ab.finish()
    Seq(shared, tls, text, word, empty, zeros, wide, g, alias, asm).foreach(m.place)
    roundTrip(m.finish())
  }

  @Test def windowsExceptionHandling(): Unit = {
    val m = new ModuleBuilder("x86_64-pc-windows-msvc")
    import m.{constants, names, types}
    val ptr = types.ptr
    val personality = m.function("__CxxFrameHandler3", types.function(types.i32, TypeIds.empty, varargs = true))
    val throws = m.function("throws", types.function(types.void, TypeIds.empty, varargs = false))
    val f = m.function(
      "f",
      types.function(types.void, TypeIds.empty, varargs = false),
      personality = Value.global(personality)
    )
    val fb = m.define(f)
    val entry = fb.newBlock(names.name("entry"))
    val ok = fb.newBlock(names.name("ok"))
    val dispatch = fb.newBlock(names.name("dispatch"))
    val handler = fb.newBlock(names.name("handler"))
    val cleanup = fb.newBlock(names.name("cleanup"))
    fb.startBlock(entry)
    fb.invoke(m.global(throws).valueType, Value.global(throws), Values.empty, ok, dispatch)
    fb.startBlock(ok)
    fb.retVoid()
    fb.startBlock(dispatch)
    val cs = fb.newLocal(types.token, names.name("cs"))
    fb.catchSwitch(Value.None, new BlockIds(Array(handler.raw)), cleanup, cs)
    fb.startBlock(handler)
    val cp = fb.newLocal(types.token, names.name("cp"))
    fb.catchPad(
      Value.local(cs),
      Values(
        Value.const(constants.nullOf(ptr)),
        Value.const(constants.int(types.i32, 64)),
        Value.const(constants.nullOf(ptr))
      ),
      cp
    )
    fb.catchRet(Value.local(cp), ok)
    fb.startBlock(cleanup)
    val cl = fb.newLocal(types.token, names.name("cl"))
    fb.cleanupPad(Value.None, Values.empty, cl)
    fb.cleanupRet(Value.local(cl))
    fb.finish()
    Seq(personality, throws, f).foreach(m.place)
    roundTrip(m.finish())
  }

  @Test def debugInfo(): Unit = {
    val m = new ModuleBuilder("x86_64-unknown-linux-gnu")
    import m.{metadata => md, names, types}
    val file = md.unique(MetadataNode.DIFile("Main.scala", "/src"))
    val cu = md.distinct(MetadataNode.DICompileUnit(DW.LANG_C_plus_plus, file, "Scala Native", false, DW.FullDebug))
    val int = md.unique(MetadataNode.DIBasicType("Int", 32, MetadataNode.Absent, DW.ATE_signed))
    val ref = md.reserve()
    val fields = md.tuple(
      md.unique(
        MetadataNode.DIDerivedType(DW.TAG_member, "x", ref, file, 3, int, 32, 64, DIFlags.Public, MetadataRef.None)
      )
    )
    md.define(
      ref,
      MetadataNode.DICompositeType(
        DW.TAG_class_type,
        "Point",
        "_Point",
        MetadataRef.None,
        file,
        2,
        96,
        fields,
        DIFlags.Zero,
        MetadataRef.None,
        MetadataRef.None
      ),
      distinct = true
    )
    val range = md.unique(MetadataNode.DISubrange(4, 0))
    val arrayTy = md.unique(
      MetadataNode.DICompositeType(
        DW.TAG_array_type,
        null,
        null,
        MetadataRef.None,
        MetadataRef.None,
        MetadataNode.Absent,
        128,
        md.tuple(range),
        DIFlags.Zero,
        int,
        MetadataRef.None
      )
    )
    val sig = md.unique(MetadataNode.DISubroutineType(md.tuple(MetadataRef.None, ref, arrayTy)))
    md.distinct(
      MetadataNode.Tuple(
        MetadataRefs(md.str("Dwarf Version"), md.value(Value.const(m.constants.int(types.i32, 4)))),
        false
      )
    )
    val flags = md.tuple(
      md.value(Value.const(m.constants.int(types.i32, 2))),
      md.str("Debug Info Version"),
      md.value(Value.const(m.constants.int(types.i32, 3)))
    )
    m.namedMetadata("llvm.module.flags", flags)
    val declare = m.function(
      "llvm.dbg.declare",
      types.function(types.void, TypeIds(types.metadata, types.metadata, types.metadata), varargs = false)
    )
    val f = m.function("f", types.function(types.i32, TypeIds(types.ptr), varargs = false))
    val fb = m.define(f, Names(names.name("self")))
    val retained = fb.metadata.reserve()
    val sp = fb.metadata.distinct(
      MetadataNode.DISubprogram(
        "f",
        "_SM5Point1fEO",
        ref,
        file,
        5,
        sig,
        5,
        cu,
        DIFlags.Prototyped,
        DISPFlags.Definition | DISPFlags.Optimized,
        retained
      )
    )
    val variable =
      fb.metadata.unique(MetadataNode.DILocalVariable("this", 1, sp, file, 5, ref, DIFlags.Artificial))
    val block = fb.metadata.distinct(MetadataNode.DILexicalBlock(sp, file, 6, 3))
    val local =
      fb.metadata.unique(MetadataNode.DILocalVariable("y", MetadataNode.Absent, block, file, 6, int, DIFlags.Zero))
    fb.metadata.define(retained, MetadataNode.Tuple(MetadataRefs(variable, local), false))
    val inlined = fb.metadata.unique(MetadataNode.DILocation(9, 1, sp, MetadataRef.None))
    val expr = md.unique(MetadataNode.DIExpression(Array(DIExpressionOps.Deref, DIExpressionOps.PlusUconst, 8)))
    fb.startBlock(fb.newBlock(names.name("entry")))
    val address = fb.metadata.unique(MetadataNode.LocalAsMD(LocalId(0)))
    val slot = fb.newLocal(types.ptr, names.name("slot"))
    fb.alloca(types.i32, slot)
    fb.setDebugLoc(fb.debugLoc(5, 1, sp))
    fb.call(
      m.global(declare).valueType,
      Value.global(declare),
      Values(Value.metadata(address), Value.metadata(variable), Value.metadata(expr))
    )
    fb.setDebugLoc(fb.debugLoc(5, 1, sp))
    val slotMd = fb.metadata.unique(MetadataNode.LocalAsMD(slot))
    fb.call(
      m.global(declare).valueType,
      Value.global(declare),
      Values(
        Value.metadata(slotMd),
        Value.metadata(local),
        Value.metadata(md.unique(MetadataNode.DIExpression(Array.emptyLongArray)))
      )
    )
    fb.setDebugLoc(fb.debugLoc(6, 3, block, inlined))
    val x = fb.newLocal(types.i32, names.name("x"))
    fb.load(types.i32, fb.arg(0), x)
    fb.setDebugLoc(fb.debugLoc(6, 3, block))
    fb.attach(
      MetadataKind.Range,
      md.tuple(
        md.value(Value.const(m.constants.int(types.i32, 0))),
        md.value(Value.const(m.constants.int(types.i32, 10)))
      )
    )
    fb.ret(Value.local(x))
    fb.setDebugLoc(fb.debugLoc(7, 3, block))
    fb.finish(sp)
    Seq(declare, f).foreach(m.place)
    m.namedMetadata("llvm.dbg.cu", cu)
    roundTrip(m.finish())
  }
}

object BitcodeWriterTest {

  private[codegen] lazy val clang: Option[String] =
    scala.scalanative.build.Discover.tryDiscover("clang", "LLVM_BIN").toOption.map(_.toString)

  /** The llvm-dis next to clang, if any. */
  private lazy val llvmDis: Option[String] =
    clang
      .map { c =>
        val exe = if (scala.util.Properties.isWin) "llvm-dis.exe" else "llvm-dis"
        java.nio.file.Paths.get(c).toRealPath().resolveSibling(exe)
      }
      .filter(Files.isExecutable(_))
      .map(_.toString)

  /** The module LLVM reads from the file, as text. */
  private[codegen] def disassemble(file: Path): List[String] = {
    val out = file.resolveSibling(file.getFileName.toString + ".out.ll")
    val err = new StringBuilder
    val command = Seq(
      clang.get,
      "-S",
      "-emit-llvm",
      "-Xclang",
      "-disable-llvm-passes",
      "-Wno-override-module",
      "-x",
      "ir",
      file.toString,
      "-o",
      out.toString
    )
    val code = command.!(ProcessLogger(_ => (), e => err.append(e).append('\n')))
    if (code != 0) fail(s"clang rejected $file:\n$err")
    CodeGenSpec
      .readLines(out)
      .filterNot(l => l.startsWith("; ModuleID") || l.startsWith("source_filename"))
  }

  /** Checks that LLVM reads the same module from the bitcode as from the text. */
  def roundTrip(m: Module): Unit = {
    Assume.assumeTrue("clang not found", clang.isDefined)
    val dir = Files.createTempDirectory("bitcode")
    try {
      val ll = dir.resolve("m.ll")
      val bc = dir.resolve("m.bc")
      // Bitcode has no names of locals
      Files.write(ll, TextWriter.show(m, TextOptions(localNaming = LocalNaming.Discard)).getBytes(UTF_8))
      val out = Files.newOutputStream(bc)
      try BitcodeWriter.write(m, out)
      finally out.close()
      assertEquals(disassemble(ll).mkString("\n"), disassemble(bc).mkString("\n"))
      // clang replaces the triple of the module by its own target: read it with llvm-dis
      if (m.triple != null) llvmDis.foreach { dis =>
        // Of the same LLVM as clang: an older one may not read opaque pointers
        val text = Seq(dis, bc.toString, "-o", "-").!!(ProcessLogger(_ => ()))
        assertTrue(text, text.contains("target triple = \"" + m.triple + "\""))
      }
    } finally scala.scalanative.build.IO.deleteRecursive(dir)
  }
}
