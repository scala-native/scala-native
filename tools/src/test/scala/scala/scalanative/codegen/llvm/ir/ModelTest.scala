// scalafmt: { maxColumn = 120 }
package scala.scalanative.codegen.llvm.ir

import org.junit.Assert._
import org.junit.Test

class ModelTest {

  private def assertFails(body: => Any): Unit =
    try {
      body
      fail("expected an IllegalArgumentException")
    } catch { case _: IllegalArgumentException => () }

  @Test def typesAreInterned(): Unit = {
    val t = new TypeTable
    assertEquals(t.i32, t.int(32))
    assertEquals(t.ptr, t.ptr(AddressSpace.Default))
    assertNotEquals(t.ptr, t.ptr(AddressSpace(1)))
    val s1 = t.struct(t.i32, t.ptr)
    val s2 = t.struct(t.i32, t.ptr)
    assertEquals(s1, s2)
    assertNotEquals(s1, t.struct(TypeIds(t.i32, t.ptr), packed = true))
    assertEquals(t.array(4, s1), t.array(4, s2))
    val f = t.function(t.void, TypeIds(t.i32), varargs = false)
    assertEquals(f, t.function(t.void, TypeIds(t.i32), varargs = false))
    assertNotEquals(f, t.function(t.void, TypeIds(t.i32), varargs = true))
    assertEquals("{ i32, ptr }", t.show(s1))
    assertEquals("void (i32, ...)", t.show(t.function(t.void, TypeIds(t.i32), varargs = true)))
  }

  @Test def namedStructsHaveOneBody(): Unit = {
    val t = new TypeTable
    val n = t.named("node")
    assertEquals(n, t.named("node"))
    assertNull(t.bodyOf(n))
    // A recursive type: a field of a pointer to itself
    t.setBody(n, TypeIds(t.i32, t.ptr), packed = false)
    assertEquals(t.i32, t.elementType(n, 0))
    assertFails(t.setBody(n, TypeIds(t.i32), packed = false))
  }

  @Test def invalidTypesAreRejected(): Unit = {
    val t = new TypeTable
    assertFails(t.array(2, t.void))
    assertFails(t.struct(t.label))
    assertFails(t.function(t.label, TypeIds.empty, varargs = false))
  }

  @Test def constantsAreInterned(): Unit = {
    val m = new ModuleBuilder
    import m.{constants, types}
    assertEquals(constants.int(types.i32, 7), constants.int(types.i32, 7))
    assertNotEquals(constants.int(types.i32, 7), constants.int(types.i64, 7))
    // Values are truncated to the width
    assertEquals(constants.int(types.i8, -1), constants.int(types.i8, 255))
    assertEquals(constants.int(types.i32, 0), constants.int(types.i32, 1L << 40))
    assertEquals(constants.double(1.5), constants.double(1.5))
    assertNotEquals(constants.double(0.0), constants.double(-0.0))
    assertEquals(constants.double(Double.NaN), constants.double(Double.NaN))
    val wide = constants.wideInt(types.i128, Array(1L, 2L))
    assertEquals(wide, constants.wideInt(types.i128, Array(1L, 2L)))
    constants(wide) match {
      case Constant.WideInt(_, words) => assertArrayEquals(Array(1L, 2L), words)
      case other                      => fail(other.toString)
    }
    val s = types.struct(types.i32, types.ptr)
    val elems = Values(Value.const(constants.int(types.i32, 1)), Value.const(constants.nullOf(types.ptr)))
    assertEquals(m.aggregate(s, elems), m.aggregate(s, elems))
    // Elements are checked
    assertFails(m.aggregate(s, Values(elems(1), elems(0))))
  }

  @Test def expressionsAreInternedAfterTheTableGrows(): Unit = {
    val m = new ModuleBuilder
    import m.{constants, types}
    val g = m.variable("g", types.i32, isConstant = false)
    val cast = m.castExpr(CastOp.PtrToInt, Value.global(g), types.i64)
    // Enough constants for the table to grow and rehash its entries
    (0 until 4096).foreach(i => constants.int(types.i64, 100000L + i))
    assertEquals(cast, m.castExpr(CastOp.PtrToInt, Value.global(g), types.i64))
  }

  @Test def attributeListsAreInterned(): Unit = {
    val a = new AttributeTable
    val nonnull = a.set(Attribute.Enum(AttributeKind.NonNull), Attribute.IntAttr(AttributeKind.Dereferenceable, 8))
    assertEquals(
      nonnull,
      a.set(Attribute.Enum(AttributeKind.NonNull), Attribute.IntAttr(AttributeKind.Dereferenceable, 8))
    )
    val empty = AttributeSetId.Empty
    assertEquals(empty, a.set())
    val l1 = a.list(empty, empty, Array(0, nonnull.raw, 0), 3)
    // Trailing empty sets are dropped
    assertEquals(l1, a.list(empty, empty, Array(0, nonnull.raw), 2))
    assertEquals(AttributeListId.Empty, a.list(empty, empty, Array(0, 0), 2))
    assertEquals(nonnull, a(l1).param(1))
    assertEquals(empty, a(l1).param(5))
    assertFails(Attribute.Enum(AttributeKind.Dereferenceable))
  }

  @Test def operandsAreTypeChecked(): Unit = {
    val m = new ModuleBuilder
    import m.{constants, types}
    val f = m.function("f", types.function(types.i32, TypeIds(types.i32, types.ptr), varargs = false))
    val fb = m.define(f)
    fb.startBlock(fb.newBlock())
    val i64 = Value.const(constants.int(types.i64, 1))
    assertFails(fb.bin(BinaryOp.Add, fb.arg(0), i64, fb.newLocal(types.i32)))
    assertFails(fb.bin(BinaryOp.FAdd, fb.arg(0), fb.arg(0), fb.newLocal(types.i32)))
    assertFails(fb.load(types.i32, fb.arg(0), fb.newLocal(types.i32)))
    // The result local must have the type of the result
    assertFails(fb.load(types.i32, fb.arg(1), fb.newLocal(types.i64)))
    assertFails(fb.ret(i64))
    assertFails(fb.call(m.global(f).valueType, Value.global(f), Values(fb.arg(0))))
  }

  @Test def castsAndComparisonsOfVectorsKeepLanes(): Unit = {
    val m = new ModuleBuilder
    import m.types
    val ints = types.vector(4, types.i32)
    val f = m.function("f", types.function(types.void, TypeIds(ints), varargs = false))
    val fb = m.define(f)
    fb.startBlock(fb.newBlock())
    val v = fb.arg(0)
    val longs = types.vector(4, types.i64)
    fb.cast(CastOp.SExt, v, longs, fb.newLocal(longs))
    val fewer = types.vector(2, types.i64)
    assertFails(fb.cast(CastOp.SExt, v, fewer, fb.newLocal(fewer)))
    assertFails(fb.cast(CastOp.SExt, v, types.i64, fb.newLocal(types.i64)))
    fb.cast(CastOp.BitCast, v, fewer, fb.newLocal(fewer))
    val mask = types.vector(4, types.i1)
    fb.icmp(IntPredicate.Eq, v, v, fb.newLocal(mask))
    assertFails(fb.icmp(IntPredicate.Eq, v, v, fb.newLocal(types.i1)))
    assertFails(fb.fcmp(FloatPredicate.Oeq, v, v, fb.newLocal(mask)))
  }

  @Test def localsAndBlocksCanBeReferredToFirst(): Unit = {
    val m = new ModuleBuilder
    import m.{constants, types}
    val f = m.function("count", types.function(types.i32, TypeIds(types.i32), varargs = false))
    val fb = m.define(f)
    val entry = fb.newBlock()
    val loop = fb.newBlock()
    val exit = fb.newBlock()
    val i = fb.newLocal(types.i32)
    val next = fb.newLocal(types.i32)
    val done = fb.newLocal(types.i1)
    fb.startBlock(entry)
    fb.br(loop)
    fb.startBlock(loop)
    // `next` is defined after its use
    fb.phi(
      types.i32,
      Values(Value.const(constants.int(types.i32, 0)), Value.local(next)),
      new BlockIds(Array(entry.raw, loop.raw)),
      i
    )
    fb.bin(BinaryOp.Add, Value.local(i), Value.const(constants.int(types.i32, 1)), next)
    fb.icmp(IntPredicate.Eq, Value.local(next), fb.arg(0), done)
    fb.condBr(Value.local(done), exit, loop)
    fb.startBlock(exit)
    fb.ret(Value.local(next))
    val body = fb.finish()
    assertEquals(3, body.blocks.length)
    assertEquals(4, body.numLocals)
    m.place(f)
    m.finish()
  }

  @Test def bodiesAreChecked(): Unit = {
    val m = new ModuleBuilder
    import m.types
    val f = m.function("f", types.function(types.void, TypeIds.empty, varargs = false))
    val fb = m.define(f)
    fb.startBlock(fb.newBlock())
    fb.retVoid()
    // Nothing after the terminator
    assertFails(fb.retVoid())
    val unused = fb.newBlock()
    // A block never started
    assertFails(fb.finish())
    fb.startBlock(unused)
    fb.unreachable()
    val undefined = fb.newLocal(types.ptr)
    assertFails(fb.finish())
    fb.startBlock(fb.newBlock())
    fb.alloca(types.i8, undefined)
    fb.unreachable()
    fb.finish()
  }

  @Test def phisComeFirst(): Unit = {
    val m = new ModuleBuilder
    import m.{constants, types}
    val f = m.function("f", types.function(types.void, TypeIds.empty, varargs = false))
    val fb = m.define(f)
    val b = fb.newBlock()
    fb.startBlock(b)
    fb.alloca(types.i8, fb.newLocal(types.ptr))
    val zero = Value.const(constants.int(types.i32, 0))
    assertFails(fb.phi(types.i32, Values(zero), new BlockIds(Array(b.raw)), fb.newLocal(types.i32)))
  }

  @Test def functionsRecordTheConstantsTheyUse(): Unit = {
    val m = new ModuleBuilder
    import m.{constants, types}
    val ty = types.function(types.i32, TypeIds(types.i32), varargs = false)
    def body(name: String, addends: Seq[Int]): FunctionBody = {
      val f = m.function(name, ty)
      val fb = m.define(f)
      fb.startBlock(fb.newBlock())
      var acc = fb.arg(0)
      addends.foreach { c =>
        acc = fb.bin(BinaryOp.Add, acc, Value.const(constants.int(types.i32, c)), fb.newLocal(types.i32))
      }
      fb.ret(acc)
      m.place(f)
      fb.finish()
    }
    val c3 = constants.int(types.i32, 3).raw
    val c5 = constants.int(types.i32, 5).raw
    val c7 = constants.int(types.i32, 7).raw
    assertArrayEquals(Array(c5, c3), body("f", Seq(5, 3, 5)).constantsUsed)
    // Again for each function, in its order
    assertArrayEquals(Array(c3, c7, c5), body("g", Seq(3, 7, 3, 5)).constantsUsed)
  }

  @Test def globalsAreCreatedByNameAndPlaced(): Unit = {
    val m = new ModuleBuilder
    import m.types
    val g = m.variable("g", types.i32, isConstant = false)
    assertEquals(g, m.find("g"))
    assertTrue(m.find("h").isNone)
    assertFails(m.variable("g", types.i32, isConstant = false))
    m.redeclare(g, Global.Variable("g", types.i64, false, Value.None, GlobalAttrs.default))
    assertEquals(types.i64, m.global(g).valueType)
    m.setInitializer(g, Value.const(m.constants.int(types.i64, 1)))
    // Defined: no more a declaration
    assertFails(m.redeclare(g, Global.Variable("g", types.i64, false, Value.None, GlobalAttrs.default)))
    // Every global is placed
    assertFails(m.finish())
    m.place(g)
    assertFails(m.place(g))
    val module = m.finish()
    assertEquals(1, module.globals.length)
  }

  @Test def comdatsHaveOneNameAndArePlacedOnce(): Unit = {
    val m = new ModuleBuilder
    val c = m.comdat("shared")
    assertFails(m.comdat("shared", ComdatKind.Largest))
    m.placeComdat(c)
    assertFails(m.placeComdat(c))
  }

  @Test def namesAreHints(): Unit = {
    val names = new NameTable
    val a = names.name("_", 42, ".0")
    val b = names.name("_", 42, ".0")
    assertEquals(a, b)
    assertEquals("_42.0", names.show(a))
    assertEquals("gc.trap", names.show(names.name("gc.trap")))
    assertEquals("_7", names.show(names.name("_", 7, "")))
    assertEquals(0L, Name.None.bits)
    assertTrue(names.name("x").isDefined)
  }

  @Test def valuesPackKindAndIndex(): Unit = {
    assertTrue(Value.local(LocalId(3)).isLocal)
    assertEquals(3, Value.local(LocalId(3)).local.raw)
    assertEquals(9, Value.global(GlobalId(9)).global.raw)
    assertEquals(11, Value.const(ConstId(11)).const.raw)
    assertEquals(MetadataRef.module(5), Value.metadata(MetadataRef.module(5)).metadata)
    assertEquals(MetadataRef.local(5), Value.metadata(MetadataRef.local(5)).metadata)
    assertTrue(MetadataRef.local(5).isLocal)
    assertFalse(MetadataRef.module(5).isLocal)
    assertFalse(MetadataRef.None.isLocal)
    assertTrue(Value.None.isNone)
    assertFalse(Value.None.isLocal)
  }

  @Test def longIntMap(): Unit = {
    val map = new LongIntMap(2)
    (0 until 1000).foreach(i => map(i.toLong * 7919L) = i)
    assertEquals(1000, map.size)
    assertEquals(500, map.get(500L * 7919L))
    assertEquals(-1, map.get(3L))
    map(0L) = 42
    assertEquals(42, map.get(0L))
    map.clear()
    assertEquals(-1, map.get(0L))
  }
}
