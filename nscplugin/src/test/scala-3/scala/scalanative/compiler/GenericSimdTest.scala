package scala.scalanative
package compiler

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.NIRCompiler
import scala.scalanative.linker._
import scala.scalanative.nir.{Op, Type}

/** Vectors of any shape, which exist only in Scala 3. */
class GenericSimdTest {
  private val Int32x4 = Type.Vector(Type.Int, 4)

  private def source(code: String): String =
    s"""|import scala.scalanative.simd._
        |import scala.scalanative.unsafe._
        |import scala.scalanative.unsigned._
        |${code.stripMargin}""".stripMargin

  private def assertRejected(expected: String)(code: String): Unit =
    assertCompileError(source(code), expected)

  private def ops(defn: nir.Defn.Define): Seq[Op] = allOps(defn :: Nil)

  @Test def operationsAreInstructions(): Unit = compileAndLoad(
    "Test.scala" -> source(
      """|object Test {
         |  def add(a: Simd[4, Int], b: Simd[4, Int]): Simd[4, Int] = a + b
         |  def less(a: Simd[4, UInt], b: Simd[4, UInt]): Mask[4, Int] = a < b
         |  def pick(m: Mask[4, Int], a: Simd[4, Float], b: Simd[4, Float]) =
         |    m.select(a, b)
         |  inline def twice[N <: Simd.Lanes, T <: Simd.Lane](v: Simd[N, T]) =
         |    v + v
         |  def useTwice(v: Int32x4): Int32x4 = twice(v)
         |}"""
    )
  ) { defns =>
    val add = findMethod(defns, "add")
    assertEquals(Seq(Int32x4, Int32x4), add.ty.args.tail)
    assertEquals(Int32x4, add.ty.ret)
    for (name <- Seq("add", "useTwice"))
      assertTrue(
        name,
        ops(findMethod(defns, name)).exists {
          case Op.Bin(nir.Bin.Iadd, Int32x4, _, _) => true
          case _                                   => false
        }
      )
    val pick = "pick$Mask32x4_Float32x4_Float32x4"
    for (name <- Seq("add", "useTwice", pick)) {
      val found = ops(findMethod(defns, name))
      assertFalse(
        s"$name: ${found.map(_.show)}",
        found.exists(op =>
          op.isInstanceOf[Op.Call] || op.isInstanceOf[Op.Module]
        )
      )
    }
    assertTrue(ops(findMethod(defns, "less$UInt32x4_UInt32x4")).exists {
      case Op.Comp(nir.Comp.Ult, Int32x4, _, _) => true
      case _                                    => false
    })
  }

  @Test def constantLanesNeedNoInstructions(): Unit = compileAndLoad(
    "Test.scala" -> source(
      """|object Test {
         |  def constant: Simd[4, Int] = Simd[4, Int](1, 2, 3, 4)
         |  def splat: Int8x16 = Int8x16.splat(1)
         |  def splatOfShape: Int8x16 = Simd[16, Byte].splat(1)
         |  def mask: Mask[2, Long] = Mask[2, Long](true, false)
         |  def mixed(n: Int): Int32x4 = Int32x4(1, n, 3, 4)
         |}"""
    )
  ) { defns =>
    for (name <- Seq("constant", "splat", "splatOfShape", "mask"))
      assertEquals(name, Nil, ops(findMethod(defns, name)))
    ops(findMethod(defns, "mixed")) match {
      case Seq(Op.VectorInsert(vec, _: nir.Val.Local, nir.Val.Int(1))) =>
        assertEquals(
          nir.Val.VectorValue(Type.Int, Seq(1, 0, 3, 4).map(nir.Val.Int(_))),
          vec
        )
      case ops => fail(ops.map(_.show).mkString("\n"))
    }
  }

  @Test def rejectsUnsupportedShapes(): Unit = {
    // Reported either by the compiler or by the plugin
    for (tpe <- Seq("Simd[32, Int]", "Simd[2, Short]", "Mask[16, Long]"))
      for (code <- Seq(
            s"def f(v: $tpe): Unit = ()",
            s"def f: $tpe = ???",
            s"var v: $tpe = scala.compiletime.uninitialized"
          ))
        assertRejected("")(s"class Test { $code }")
    assertRejected("")("object Test { val v = Simd.splat[32, Int](1) }")
    assertRejected("")("object Test { val v = Simd(1.toByte, 2.toByte) }")
    assertRejected("")("object Test { val v = Simd[4, Int](1, 2) }")
  }

  @Test def rejectsGenericMethods(): Unit =
    assertRejected("is not a supported vector") {
      """|object Test {
         |  def f[N <: Simd.Lanes, T <: Simd.Lane](v: Simd[N, T]): Unit = ()
         |}"""
    }

  @Test def rejectsWrongNumberOfLanes(): Unit =
    assertRejected("Shuffle of Int32x4 has to select 4 lanes") {
      """|object Test {
         |  def f(v: Simd[4, Int]): Simd[4, Int] = v.shuffle(v, 0, 1)
         |}"""
    }

  @Test def rejectsIntrinsicsOfOtherTypes(): Unit =
    assertRejected("There is no operation `zero`") {
      """|object Test {
         |  def f: Int = scala.scalanative.runtime.GenericSimdIntrinsics.zero[Int]()
         |}"""
    }

  @Test def opaqueTypesOfUsersAsVarargs(): Unit = compileAndLoad(
    "Test.scala" -> source(
      """|object Handles {
         |  opaque type Handle[T] = Ptr[T]
         |  def handle[T](ptr: Ptr[T]): Handle[T] = ptr
         |}
         |@extern object C { def printf(format: CString, args: Any*): CInt = extern }
         |object Test {
         |  def show(ptr: Ptr[Int]): CInt = C.printf(c"%p", Handles.handle(ptr))
         |}"""
    )
  ) { defns =>
    val call = ops(findMethod(defns, "show")).collectFirst {
      case Op.Call(Type.Function(types, _), _, args)
          if types.contains(Type.Vararg) =>
        args
    }
    assertEquals(Some(Seq(Type.Ptr, Type.Ptr)), call.map(_.map(_.ty)))
  }

  @Test def rejectsVectorsInBest(): Unit = {
    def kernel(input: String, result: String, arg: String, value: String) =
      s"""|object K extends Simd.Kernel[Int, $input, $result] {
          |  inline def apply[N <: Simd.Lanes](input: $input): $result = $value
          |}
          |object Test { def f = Simd.best(K)($arg) }"""
    def lambda(value: String) =
      s"""|object Test {
          |  def f = Simd.best[Int] { s => $value }
          |}"""
    def rejected(code: String) =
      assertRejected("Simd.best cannot take or return")(code)
    rejected(kernel("Int32x4", "Int", "Int32x4.zero", "1"))
    val mask = "Int8x32.zero === Int8x32.zero"
    rejected(kernel("Mask8x32", "Int", mask, "1"))
    rejected(kernel("Int", "Mask8x32", "1", mask))
    rejected(kernel("Int", "Float64x8", "1", "Float64x8.zero"))
    rejected(lambda("Int32x4.zero"))
    rejected(lambda("Int32x4.zero === Int32x4.zero"))
    NIRCompiler(_.compile(source(kernel("Int", "Int", "1", "input"))))
    NIRCompiler(_.compile(source(lambda("()"))))
  }

  /** The shape is not known in a lambda that is used in an `inline` method. */
  @Test def rejectsLambdasInInlineMethods(): Unit =
    assertRejected("is not a constant type") {
      """|object Test {
         |  inline def f: Int = Simd.best[Int] { s => s.lanes }
         |  def g: Int = f
         |}"""
    }

  @Test def rejectsSwizzleOfMissingShapes(): Unit =
    assertRejected("is not a supported vector") {
      """|object Test {
         |  inline def f[N <: Simd.Lanes](v: Simd[N, Byte]) =
         |    v.swizzle(Simd.zero[N, UByte])
         |  def g(v: Simd[4, Byte]) = f(v)
         |}"""
    }

  @Test def rejectsUnsupportedConversions(): Unit =
    assertRejected("There is no operation `convert`") {
      """|object Test {
         |  def f(v: Simd[4, Int]): Simd[4, UInt] = v.to[UInt]
         |}"""
    }
}
