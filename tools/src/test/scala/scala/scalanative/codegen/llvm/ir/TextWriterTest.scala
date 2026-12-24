// scalafmt: { maxColumn = 120 }
package scala.scalanative.codegen.llvm.ir

import org.junit.Assert._
import org.junit.Test

class TextWriterTest {
  import TextWriterTest._

  @Test def writesNameHints(): Unit =
    assertEquals(
      """|target triple = "x86_64-unknown-linux-gnu"
         |@"str" = private unnamed_addr constant [3 x i8] c"hi\00"
         |@"ext" = external global ptr
         |declare i32 @"puts"(ptr) nounwind
         |
         |define i32 @"main"() "frame-pointer"="non-leaf" {
         |entry:
         |  %_1 = call i32 @"puts"(ptr @"str")
         |  ret i32 %_1
         |}""".stripMargin,
      TextWriter.show(hello())
    )

  @Test def discardsNames(): Unit =
    assertEquals(
      """|define i32 @"main"() "frame-pointer"="non-leaf" {
         |0:
         |  %1 = call i32 @"puts"(ptr @"str")
         |  ret i32 %1
         |}""".stripMargin,
      TextWriter
        .show(hello(), TextOptions(localNaming = LocalNaming.Discard))
        .split("\n\n")(1)
    )

  @Test def writesWholeNamesLikeNamesInParts(): Unit = {
    val m = new ModuleBuilder
    import m.{names, types}
    val f = m.function("f", types.function(types.void, TypeIds.empty, varargs = false))
    val fb = m.define(f)
    val parts = fb.newBlock(names.name("_", 1, ".0"))
    val whole = fb.newBlock(names.whole("_1.3000"))
    fb.startBlock(parts)
    fb.br(whole)
    fb.startBlock(whole)
    fb.retVoid()
    fb.finish()
    m.place(f)
    val text = TextWriter.show(m.finish())
    assertTrue(text, text.contains("_1.0:\n  br label %_1.3000\n_1.3000:"))
  }

  @Test def numbersUnnamedValues(): Unit =
    assertEquals(
      """|
         |
         |define i32 @"loop"(i32 %n, ptr %0) {
         |1:
         |  br label %body
         |body:
         |  %2 = phi i32 [0, %1], [%next, %body]
         |  %next = add i32 %2, 1
         |  store i32 %next, ptr %0, align 4
         |  switch i32 %next, label %body [
         |    i32 10, label %3
         |    i32 20, label %3
         |  ]
         |3:
         |  ret i32 %n
         |}""".stripMargin,
      TextWriter.show(loop())
    )

  @Test def discardsAllNames(): Unit = {
    val text =
      TextWriter.show(loop(), TextOptions(localNaming = LocalNaming.Discard))
    assertTrue(text, text.contains("define i32 @\"loop\"(i32 %0, ptr %1) {\n2:"))
    assertTrue(text, text.contains("%4 = phi i32 [0, %2], [%5, %3]"))
    assertTrue(text, text.contains("%5 = add i32 %4, 1"))
    assertTrue(text, text.contains("i32 20, label %6"))
  }

  @Test def countsResultsNotUsed(): Unit = {
    val m = new ModuleBuilder
    import m.types
    val g =
      m.function("g", types.function(types.ptr, TypeIds.empty, varargs = false))
    val f =
      m.function("f", types.function(types.ptr, TypeIds.empty, varargs = false))
    val fb = m.define(f)
    fb.startBlock(fb.newBlock())
    // LLVM numbers the result of the first call, not named
    fb.call(m.global(g).valueType, Value.global(g), Values.empty)
    val r = fb.newLocal(types.ptr)
    fb.call(m.global(g).valueType, Value.global(g), Values.empty, r)
    fb.ret(Value.local(r))
    fb.finish()
    m.place(g)
    m.place(f)
    val text = TextWriter.show(m.finish())
    assertTrue(text, text.contains("0:\n  call ptr @\"g\"()\n  %2 = call ptr @\"g\"()\n  ret ptr %2"))
  }

  @Test def quotesNamesThatNeedIt(): Unit = {
    assertFalse(TextOutput.needsQuotes("_S12java.lang$G4type"))
    assertFalse(TextOutput.needsQuotes("rtti.TypeDescriptor34"))
    assertTrue(TextOutput.needsQuotes("class.std::exception"))
    assertTrue(TextOutput.needsQuotes("1x"))
    assertTrue(TextOutput.needsQuotes(""))
    val m = new ModuleBuilder
    import m.types
    val t = types.named("class.std::exception")
    types.setBody(t, TypeIds(types.ptr), packed = false)
    m.placeType(t)
    val g = m.variable("a\"b\\c", t, isConstant = true)
    m.place(g)
    assertEquals(
      """|
         |%"class.std::exception" = type { ptr }
         |@"a\22b\5Cc" = external constant %"class.std::exception"""".stripMargin,
      TextWriter.show(m.finish())
    )
  }

  @Test def writesConstants(): Unit =
    assertEquals(
      """|
         |@"all" = constant { i1, i16, i128, double, float, [2 x i32], i8, [0 x ptr], <{ i32, i32 }> } { i1 true, i16 -1, i128 18446744073709551616, double 0x3ff0000000000000, float 0x3fe0000000000000, [2 x i32] zeroinitializer, i8 undef, [0 x ptr] [  ], <{ i32, i32 }> <{ i32 1, i32 2 }> }
         |@"self" = external constant ptr
         |@"rel" = constant i32 trunc (i64 sub (i64 ptrtoint (ptr @"all" to i64), i64 ptrtoint (ptr @"self" to i64)) to i32), align 4""".stripMargin,
      TextWriter.show(constantsModule())
    )

  @Test def writesExceptionHandling(): Unit = {
    val text = TextWriter.show(exceptionHandling())
    assertTrue(text, text.contains("""define void @"f"() personality ptr @"pers" {"""))
    assertTrue(text, text.contains("""invoke void @"throws"() to label %ok unwind label %pad"""))
    assertTrue(text, text.contains("%rec = landingpad { ptr, i32 } cleanup catch ptr null"))
    assertTrue(text, text.contains("resume { ptr, i32 } %rec"))
  }

  @Test def writesMetadataInTheOrderDefined(): Unit =
    assertEquals(
      """|
         |!0 = !DIFile(filename: "a.scala", directory: "/src")
         |!2 = !DIDerivedType(tag: DW_TAG_pointer_type, baseType: !1, size: 64)
         |!3 = !{!2}
         |!1 = distinct !DICompositeType(tag: DW_TAG_structure_type, name: "Node", file: !0, elements: !3)
         |!4 = !DIDerivedType(tag: DW_TAG_pointer_type, baseType: !1, size: 64)
         |!named = !{!1}""".stripMargin,
      TextWriter.show(metadataCycle())
    )

  @Test def reservedNodesAreGivenBackWhenKnown(): Unit = {
    val m = new ModuleBuilder
    import m.{metadata => md}
    val file = md.unique(MetadataNode.DIFile("a.scala", "/src"))
    val r = md.reserve()
    assertEquals(file, md.uniqueAt(r, MetadataNode.DIFile("a.scala", "/src")))
    // Its number is given back too
    val other = md.unique(MetadataNode.DIFile("b.scala", "/src"))
    assertEquals(1, md.slot(other))
    // Only the last reserved node can be given back
    val a = md.reserve()
    md.reserve()
    try {
      md.release(a)
      fail("released a node reserved before the last one")
    } catch { case _: IllegalArgumentException => () }
  }

  @Test def functionMetadataRefersToModuleMetadata(): Unit =
    assertEquals(
      """|
         |declare void @"llvm.dbg.declare"(metadata, metadata, metadata)
         |
         |define void @"f"(ptr %p) !dbg !1 {
         |entry:
         |  call void @"llvm.dbg.declare"(metadata ptr %p, metadata !2, metadata !3), !dbg !4
         |  %x = load ptr, ptr %p, !nonnull !{}, !dereferenceable !{i64 16}, !dbg !4
         |  ret void
         |}
         |!0 = !DIFile(filename: "a.scala", directory: "/src")
         |!1 = distinct !DISubprogram(name: "f", linkageName: "f", scope: !0, file: !0, line: 3, spFlags: DISPFlagDefinition)
         |!2 = !DILocalVariable(name: "p", arg: 1, scope: !1, file: !0, line: 3, flags: DIFlagArtificial)
         |!3 = !DIExpression()
         |!4 = !DILocation(line: 4, column: 7, scope: !1)""".stripMargin,
      TextWriter.show(functionMetadata())
    )

  @Test def writesFlagsInBitOrder(): Unit = {
    def show(flags: DIFlags) = {
      val sb = new java.lang.StringBuilder
      DIFlags.show(flags, sb)
      sb.toString
    }
    assertEquals("DIFlagPublic | DIFlagStaticMember", show(DIFlags.StaticMember | DIFlags.Public))
    assertEquals(
      "DIFlagArtificial | DIFlagTypePassByReference | DIFlagNonTrivial",
      show(DIFlags.NonTrivial | DIFlags.Artificial | DIFlags.TypePassByReference)
    )
    assertEquals("DIFlagPrivate", show(DIFlags.Private))
  }
}

object TextWriterTest {

  /** `str`, `ext`, `puts` and `main`, a call of `puts`. */
  def hello(): Module = {
    val m = new ModuleBuilder("x86_64-unknown-linux-gnu")
    import m.{attributes, constants, names, types}
    val i32 = types.i32
    val str = m.variable(
      "str",
      isConstant = true,
      Value.const(constants.data(types.array(3, types.i8), "hi\u0000".getBytes("UTF-8"))),
      GlobalAttrs(linkage = Linkage.Private, unnamedAddr = UnnamedAddr.Global)
    )
    val ext = m.variable("ext", types.ptr, isConstant = false)
    val putsTy = types.function(i32, TypeIds(types.ptr), varargs = false)
    val puts = m.function(
      "puts",
      putsTy,
      attributeList = attributes.list(fn = attributes.set(Attribute.Enum(AttributeKind.NoUnwind)))
    )
    val main = m.function(
      "main",
      types.function(i32, TypeIds.empty, varargs = false),
      attributeList = attributes.list(fn = attributes.set(Attribute.Str("frame-pointer", "non-leaf")))
    )
    val fb = m.define(main)
    fb.startBlock(fb.newBlock(names.name("entry")))
    val r = fb.newLocal(i32, names.name("_", 1, ""))
    fb.call(putsTy, Value.global(puts), Values(Value.global(str)), r)
    fb.ret(Value.local(r))
    fb.finish()
    Seq(str, ext, puts, main).foreach(m.place)
    m.finish()
  }

  /** A loop over the arguments `n` and `p`, a phi and a switch. */
  def loop(): Module = {
    val m = new ModuleBuilder
    import m.{constants, names, types}
    val i32 = types.i32
    val f = m.function("loop", types.function(i32, TypeIds(i32, types.ptr), varargs = false))
    val fb = m.define(f, Names(names.name("n"), Name.None))
    val entry = fb.newBlock()
    val body = fb.newBlock(names.name("body"))
    val exit = fb.newBlock()
    val i = fb.newLocal(i32)
    val next = fb.newLocal(i32, names.name("next"))
    fb.startBlock(entry)
    fb.br(body)
    fb.startBlock(body)
    fb.phi(
      i32,
      Values(Value.const(constants.int(i32, 0)), Value.local(next)),
      new BlockIds(Array(entry.raw, body.raw)),
      i
    )
    fb.bin(BinaryOp.Add, Value.local(i), Value.const(constants.int(i32, 1)), next)
    fb.store(Value.local(next), fb.arg(1), align = Alignment(4))
    fb.switch(
      Value.local(next),
      body,
      Values(Value.const(constants.int(i32, 10)), Value.const(constants.int(i32, 20))),
      new BlockIds(Array(exit.raw, exit.raw))
    )
    fb.startBlock(exit)
    fb.ret(fb.arg(0))
    fb.finish()
    m.place(f)
    m.finish()
  }

  def constantsModule(): Module = {
    val m = new ModuleBuilder
    import m.{constants, types}
    def c(id: ConstId) = Value.const(id)
    val i64 = types.i64
    val entry = types.struct(TypeIds(types.i32, types.i32), packed = true)
    val elems = Seq(
      c(constants.bool(true)),
      c(constants.int(types.i16, -1)),
      c(constants.wideInt(types.i128, Array(0L, 1L))),
      c(constants.double(1.0)),
      c(constants.float(0.5f)),
      c(constants.zero(types.array(2, types.i32))),
      c(constants.undef(types.i8)),
      c(m.aggregate(types.array(0, types.ptr), Values.empty)),
      c(m.aggregate(entry, Values(c(constants.int(types.i32, 1)), c(constants.int(types.i32, 2)))))
    )
    val ty = types.struct(new TypeIds(elems.map(v => m.typeOfConstant(v).raw).toArray), packed = false)
    val all = m.variable("all", isConstant = true, c(m.aggregate(ty, Values(elems: _*))), GlobalAttrs.default)
    val self = m.variable("self", types.ptr, isConstant = true)
    val diff = m.castExpr(
      CastOp.Trunc,
      c(
        m.binExpr(
          BinaryOp.Sub,
          c(m.castExpr(CastOp.PtrToInt, Value.global(all), i64)),
          c(m.castExpr(CastOp.PtrToInt, Value.global(self), i64))
        )
      ),
      types.i32
    )
    val rel =
      m.variable("rel", isConstant = true, c(diff), GlobalAttrs(align = Alignment(4)))
    Seq(all, self, rel).foreach(m.place)
    m.finish()
  }

  def exceptionHandling(): Module = {
    val m = new ModuleBuilder
    import m.{constants, names, types}
    val ptr = types.ptr
    val personality = m.function("pers", types.function(types.i32, TypeIds.empty, varargs = true))
    val throws = m.function("throws", types.function(types.void, TypeIds.empty, varargs = false))
    val f = m.function(
      "f",
      types.function(types.void, TypeIds.empty, varargs = false),
      personality = Value.global(personality)
    )
    val fb = m.define(f)
    val entry = fb.newBlock(names.name("entry"))
    val ok = fb.newBlock(names.name("ok"))
    val pad = fb.newBlock(names.name("pad"))
    fb.startBlock(entry)
    fb.invoke(m.global(throws).valueType, Value.global(throws), Values.empty, ok, pad)
    fb.startBlock(ok)
    fb.retVoid()
    fb.startBlock(pad)
    val recTy = types.struct(ptr, types.i32)
    val rec = fb.newLocal(recTy, names.name("rec"))
    fb.landingPad(recTy, cleanup = true, Values(Value.const(constants.nullOf(ptr))), Array(false), rec)
    fb.resume(Value.local(rec))
    fb.finish()
    Seq(personality, throws, f).foreach(m.place)
    m.finish()
  }

  def metadataCycle(): Module = {
    val m = new ModuleBuilder
    import m.{metadata => md}
    val file = md.unique(MetadataNode.DIFile("a.scala", "/src"))
    // A struct with a pointer to itself: a cycle
    val node = md.reserve()
    val pointer = MetadataNode.DIDerivedType(
      DW.TAG_pointer_type,
      null,
      MetadataRef.None,
      MetadataRef.None,
      MetadataNode.Absent,
      node,
      64,
      MetadataNode.Absent,
      DIFlags.Zero,
      MetadataRef.None
    )
    val p1 = md.unique(pointer)
    val elems = md.tuple(p1)
    md.define(
      node,
      MetadataNode.DICompositeType(
        DW.TAG_structure_type,
        "Node",
        null,
        MetadataRef.None,
        file,
        MetadataNode.Absent,
        MetadataNode.Absent,
        elems,
        DIFlags.Zero,
        MetadataRef.None,
        MetadataRef.None
      ),
      distinct = true
    )
    // Made while the struct was a placeholder: the pointer is not merged
    val p2 = md.unique(pointer)
    assertNotEquals(p1, p2)
    assertEquals(p2, md.unique(pointer))
    m.namedMetadata("named", node)
    m.finish()
  }

  def functionMetadata(): Module = {
    val m = new ModuleBuilder
    import m.{names, types}
    val f = m.function("f", types.function(types.void, TypeIds(types.ptr), varargs = false))
    val fb = m.define(f, Names(names.name("p")))
    val file = m.metadata.unique(MetadataNode.DIFile("a.scala", "/src"))
    val sp = fb.metadata.distinct(
      MetadataNode.DISubprogram(
        "f",
        "f",
        file,
        file,
        3,
        MetadataRef.None,
        MetadataNode.Absent,
        MetadataRef.None,
        DIFlags.Zero,
        DISPFlags.Definition,
        MetadataRef.None
      )
    )
    assertTrue(sp.isLocal)
    // The module cannot refer to function metadata
    try {
      m.metadata.tuple(sp)
      fail("module metadata referred to function metadata")
    } catch { case _: IllegalArgumentException => () }
    val variable =
      fb.metadata.unique(MetadataNode.DILocalVariable("p", 1, sp, file, 3, MetadataRef.None, DIFlags.Artificial))
    val expr =
      m.metadata.unique(MetadataNode.DIExpression(Array.emptyLongArray))
    val declare = m.function(
      "llvm.dbg.declare",
      types.function(types.void, TypeIds(types.metadata, types.metadata, types.metadata), varargs = false)
    )
    fb.startBlock(fb.newBlock(names.name("entry")))
    val address = fb.metadata.unique(MetadataNode.LocalAsMD(LocalId(0)))
    fb.call(
      m.global(declare).valueType,
      Value.global(declare),
      Values(Value.metadata(address), Value.metadata(variable), Value.metadata(expr))
    )
    fb.setDebugLoc(fb.debugLoc(4, 7, sp))
    val loaded = fb.newLocal(types.ptr, names.name("x"))
    fb.load(types.ptr, fb.arg(0), loaded)
    fb.attach(MetadataKind.NonNull, m.metadata.inlineTuple())
    fb.attach(
      MetadataKind.Dereferenceable,
      m.metadata.inlineTuple(m.metadata.value(Value.const(m.constants.int(types.i64, 16))))
    )
    // The same location again
    fb.setDebugLoc(fb.debugLoc(4, 7, sp))
    fb.retVoid()
    fb.finish(sp)
    m.place(declare)
    m.place(f)
    m.finish()
  }
}
