package scala.scalanative
package compiler

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.linker._
import scala.scalanative.nir.{Op, Type}

class SimdTest {
  private val Int32x4 = Type.Vector(Type.Int, 4)
  private val Test = nir.Global.Top("Test$")

  private def source(code: String): (String, String) =
    "Test.scala" ->
      s"""|import scala.scalanative.simd._
          |import scala.scalanative.unsafe._
          |$code""".stripMargin

  private def assertRejected(expected: String)(code: String): Unit =
    assertCompileError(source(code.stripMargin)._2, expected)

  /** Vectors are never kept where an object is expected, nor the opposite. */
  private def assertBoxed(defns: Seq[nir.Defn]): Unit = {
    def check(user: String, expected: Type, value: nir.Val): Unit =
      assertEquals(
        user,
        expected.isInstanceOf[Type.Vector],
        value.ty.isInstanceOf[Type.Vector]
      )
    allOps(defns).foreach {
      case op @ Op.Fieldstore(ty, _, _, value) => check(op.show, ty, value)
      case op @ Op.Varstore(slot, value)       =>
        val Type.Var(ty) = slot.ty: @unchecked
        check(op.show, ty, value)
      case op @ Op.Call(Type.Function(types, _), _, args) =>
        assertEquals(op.show, types.size, args.size)
        types.zip(args).foreach { case (ty, arg) => check(op.show, ty, arg) }
      case _ => ()
    }
    defns.collect { case defn: nir.Defn.Define => defn.insts }.foreach {
      insts =>
        val params = insts.collect {
          case nir.Inst.Label(id, params) => id -> params
        }.toMap
        def checkJump(next: nir.Next): Unit = next match {
          case nir.Next.Label(id, args) =>
            assertEquals(next.show, params(id).size, args.size)
            params(id).zip(args).foreach {
              case (param, arg) => check(next.show, param.ty, arg)
            }
          case _ => ()
        }
        insts.foreach {
          case nir.Inst.Jump(next)             => checkJump(next)
          case nir.Inst.If(_, onTrue, onFalse) =>
            Seq(onTrue, onFalse).foreach(checkJump)
          case _ => ()
        }
    }
  }

  @Test def signaturesAndFields(): Unit = compileAndLoad(
    source(
      """|class Box(val vector: Int32x4)
         |object Test {
         |  def id(v: Int32x4): Int32x4 = v
         |  def boxed(v: Int32x4): Any = v
         |  def unboxed(v: Any): Int32x4 = v.asInstanceOf[Int32x4]
         |  def generic(v: Int32x4): Int32x4 = List(v).head
         |  def field(box: Box): Int32x4 = box.vector
         |  def empty: Int32x4 = null.asInstanceOf[Int32x4]
         |}""".stripMargin
    )
  ) { defns =>
    assertEquals(
      Type.Function(Seq(Type.Ref(Test), Int32x4), Int32x4),
      findMethod(defns, "id").ty
    )
    assertEquals(
      Type.Function(Seq(Type.Ref(Test), Int32x4), nir.Rt.Object),
      findMethod(defns, "boxed").ty
    )
    assertEquals(
      Seq(Int32x4),
      defns.collect {
        case defn: nir.Defn.Var if defn.ty.isInstanceOf[Type.Vector] => defn.ty
      }
    )
    assertEquals(
      Int32x4,
      findMethod(defns, "empty").insts.last match {
        case nir.Inst.Ret(value) => value.ty
        case inst                => fail(inst.show)
      }
    )
    assertBoxed(defns)
  }

  @Test def capturedVariablesAndLazyValues(): Unit = compileAndLoad(
    source(
      """|class Test {
         |  lazy val member: Int32x4 = Int32x4.splat(1)
         |}
         |object Test {
         |  lazy val static: Int32x4 = Int32x4.splat(2)
         |  def captured(n: Int): Int32x4 = {
         |    var sum = Int32x4.zero
         |    lazy val local = Int32x4.splat(n)
         |    val step = Int32x4.splat(3)
         |    (0 until n).foreach { i => sum = sum + step + local }
         |    sum
         |  }
         |  def unboxed(v: Any): Int32x4 =
         |    if (v == null) null.asInstanceOf[Int32x4]
         |    else v.asInstanceOf[Int32x4]
         |  @scala.annotation.tailrec
         |  def loop(n: Int, v: Int32x4): Int32x4 =
         |    if (n == 0) v
         |    else if (n == 1) loop(0, null.asInstanceOf[Int32x4])
         |    else loop(n - 1, v + v)
         |  def matched(n: Int, v: Int32x4): Int32x4 = n match {
         |    case 0 => v
         |    case 1 => null.asInstanceOf[Int32x4]
         |    case _ => v + v
         |  }
         |  def tried(v: Int32x4): Int32x4 =
         |    try if (v == Int32x4.zero) v else Int32x4.splat(1)
         |    catch { case _: Exception => return v }
         |}""".stripMargin
    )
  )(assertBoxed(_))

  @Test def operations(): Unit = compileAndLoad(
    source(
      """|object Test {
         |  def mixed(a: Int32x4, b: Int32x4): Int32x4 =
         |    a.shuffle(b, 0, 4, 1, 5)
         |  def equal(a: Int32x4, b: Int32x4): Boolean = a == b
         |  def hash(a: Int32x4): Int = a.hashCode
         |  def size: Int = sizeOf[Int32x4]
         |}""".stripMargin
    )
  ) { defns =>
    assertEquals(
      Seq(Seq(0, 4, 1, 5)),
      allOps(Seq(findMethod(defns, "mixed"))).collect {
        case Op.VectorShuffle(_, _, mask) => mask
      }
    )
    assertTrue(allOps(defns).exists {
      case Op.SizeOf(ty) => ty == Int32x4
      case _             => false
    })
    assertBoxed(defns)
  }

  @Test def wideVectors(): Unit = compileAndLoad(
    source(
      s"""|class Box(val vector: Float64x8)
          |object Test {
          |  def sum(a: Int32x8, b: Int32x8): Int32x8 = a + b
          |  def join(a: Int32x8, b: Int32x8): Int32x16 = a.concat(b)
          |  def narrow(v: Int16x16): Int8x16 = v.toInt8x16
          |  def bits(v: Mask8x32): Int = v.toBitMask
          |  def longBits(v: Mask8x64): Long = v.toBitMask
          |  def constant: Int8x64 = Int8x64(${(0 until 64).mkString(", ")})
          |  def reversed(v: Int8x32): Int8x32 =
          |    v.shuffle(v, ${(0 until 32).reverse.mkString(", ")})
          |  def equal(a: Int8x64, b: Int8x64): Boolean = a == b
          |}""".stripMargin
    )
  ) { defns =>
    def tpe(name: String): (Seq[Type], Type) = {
      val Type.Function(args, ret) = findMethod(defns, name).ty: @unchecked
      (args.tail, ret)
    }
    val Int32x8 = Type.Vector(Type.Int, 8)
    val Int8x32 = Type.Vector(Type.Byte, 32)
    val Int8x64 = Type.Vector(Type.Byte, 64)
    assertEquals((Seq(Int32x8, Int32x8), Int32x8), tpe("sum"))
    assertEquals(
      (Seq(Int32x8, Int32x8), Type.Vector(Type.Int, 16)),
      tpe("join")
    )
    assertEquals(
      (Seq(Type.Vector(Type.Short, 16)), Type.Vector(Type.Byte, 16)),
      tpe("narrow")
    )
    assertEquals((Seq(Int8x32), Type.Int), tpe("bits$Mask8x32"))
    assertEquals((Seq(Int8x64), Type.Long), tpe("longBits$Mask8x64"))
    assertEquals((Nil, Int8x64), tpe("constant"))
    assertEquals(
      Seq((0 until 32).reverse),
      allOps(Seq(findMethod(defns, "reversed"))).collect {
        case Op.VectorShuffle(_, _, mask) => mask
      }
    )
    assertEquals((Seq(Int8x64, Int8x64), Type.Bool), tpe("equal"))
    assertBoxed(defns)
  }

  // Both have the same type in NIR, so names of methods have to differ
  @Test def signedAndUnsignedLanes(): Unit = compileAndLoad(
    source(
      """|object Test {
         |  def f(v: Int32x4): Int32x4 = v
         |  def f(v: UInt32x4): UInt32x4 = v
         |  def f(a: UInt32x4, b: Int32x4): Any = a
         |  def f(a: Int32x4, b: UInt32x4): Any = a
         |  def half(v: UInt32x4): UInt32x2 = v.high
         |  def less(a: UInt32x4, b: UInt32x4): Mask32x4 = a < b
         |  def f(v: Mask32x4): Mask32x4 = v
         |}""".stripMargin
    )
  ) { defns =>
    def names(prefix: String) = defns
      .collect {
        case nir.Defn.Define(_, nir.Global.Member(Test, sig), _, _, _) =>
          sig.unmangled
      }
      .collect {
        case nir.Sig.Method(id, _, nir.Sig.Scope.Public)
            if id == prefix || id.startsWith(prefix + "$") =>
          id
      }
      .toSet
    assertEquals(
      Set(
        "f",
        "f$UInt32x4",
        "f$Mask32x4",
        "f$UInt32x4_Int32x4",
        "f$Int32x4_UInt32x4"
      ),
      names("f")
    )
    assertEquals(
      Type.Function(Seq(Type.Ref(Test), Int32x4), Type.Vector(Type.Int, 2)),
      findMethod(defns, "half$UInt32x4").ty
    )
    assertBoxed(defns)
  }

  @Test def methodsNamedHashCode(): Unit = compileAndLoad(
    source(
      """|object Test {
         |  def hashCode(v: Int32x4): Int = v(0)
         |  def f(v: Int32x4): Int = Test.hashCode(v)
         |}""".stripMargin
    )
  ) { defns =>
    val called = findMethod(defns, "f").insts.collect {
      case nir.Inst.Let(_, Op.Method(_, sig), _)                      => sig
      case nir.Inst.Let(_, Op.Call(_, nir.Val.Global(name, _), _), _) =>
        name.asInstanceOf[nir.Global.Member].sig
    }
    assertEquals(Seq("hashCode"), called.flatMap(methodName))
  }

  @Test def rejectsAmbiguousConstructors(): Unit =
    assertRejected("Constructors cannot differ only by signedness") {
      """|class Test(v: Int32x4) {
         |  def this(v: UInt32x4) = this(v.asInt32x4)
         |}"""
    }

  @Test def externMethods(): Unit = compileAndLoad(
    source(
      """|@extern object Test {
         |  @name("llvm.vector.reduce.add.v4i32")
         |  def sum(v: Int32x4): Int = extern
         |  @name("llvm.ctpop.v4i32")
         |  def bits(v: Int32x4): Int32x4 = extern
         |}""".stripMargin
    )
  ) { defns =>
    def tpe(name: String) = defns.collectFirst {
      case nir.Defn.Declare(_, nir.Global.Member(_, sig), ty)
          if sig == nir.Sig.Extern(name).mangled =>
        ty
    }
    assertEquals(
      Some(Type.Function(Seq(Int32x4), Type.Int)),
      tpe("llvm.vector.reduce.add.v4i32")
    )
    assertEquals(
      Some(Type.Function(Seq(Int32x4), Int32x4)),
      tpe("llvm.ctpop.v4i32")
    )
  }

  @Test def shuffleRequiresConstants(): Unit = {
    assertRejected("Lanes selected by a shuffle have to be constants") {
      """|object Test {
         |  def f(a: Int32x4, i: Int): Int32x4 = a.shuffle(a, 0, 1, 2, i)
         |}"""
    }
    assertRejected("Shuffle selects lane 8, but there are 8 lanes") {
      """|object Test {
         |  def f(a: Int32x4): Int32x4 = a.shuffle(a, 0, 1, 2, 8)
         |}"""
    }
  }

  @Test def rejectsVolatileFields(): Unit =
    assertRejected("Vectors cannot be volatile") {
      """|class Test {
         |  @volatile var v: Int32x4 = Int32x4.zero
         |}"""
    }

  @Test def rejectsVariadicArguments(): Unit =
    assertRejected("cannot be a variadic argument") {
      """|@extern object C { def f(args: Any*): Unit = extern }
         |object Test {
         |  def test(v: Int32x4): Unit = C.f(v)
         |}"""
    }

  @Test def rejectsFunctionPointers(): Unit =
    assertRejected("cannot be used in a signature of CFuncPtr") {
      """|object Test {
         |  val f = CFuncPtr1.fromScalaFunction[Int32x4, Int32x4](v => v)
         |}"""
    }
}
