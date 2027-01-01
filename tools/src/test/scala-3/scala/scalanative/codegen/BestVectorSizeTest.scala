package scala.scalanative
package codegen

import org.junit.Assert._
import org.junit.Test

/** Which versions of a kernel `Simd.best` links. */
class BestVectorSizeTest extends CodeGenSpec {
  private val Arm = "aarch64-unknown-linux-gnu"
  private val X86_64 = "x86_64-unknown-linux-gnu"
  private val X86 = "i686-unknown-linux-gnu"
  private val RiscV = "riscv64-unknown-linux-gnu"

  private val kernel =
    """|import scala.scalanative.simd._
       |object Sum extends Simd.Kernel[Int, Array[Int], Int] {
       |  inline def apply[N <: Simd.Lanes](xs: Array[Int]): Int = {
       |    var acc = Simd.zero[N, Int]
       |    var i = 0
       |    while (i <= xs.length - Simd.lanes[N]) {
       |      acc = acc + Simd.load[N, Int](xs, i)
       |      i += Simd.lanes[N]
       |    }
       |    acc.sum
       |  }
       |}
       |object Test {
       |  def main(args: Array[String]): Unit =
       |    println(Simd.best(Sum)(Array.fill(64)(args.length)))
       |}""".stripMargin

  private val lambda =
    """|import scala.scalanative.simd._
       |object Test {
       |  def main(args: Array[String]): Unit = println(
       |    Simd.best(Array.fill(64)(args.length)) {
       |      (s, xs) =>
       |        var acc = s.zero
       |        var i = 0
       |        while (i <= xs.length - s.lanes) {
       |          acc = acc + s.load(xs, i)
       |          i += s.lanes
       |        }
       |        acc.sum
       |    }
       |  )
       |}""".stripMargin

  private def assertLanes(
      triple: String,
      options: String*
  )(expected: Int*): Unit =
    for {
      (name, code) <- Seq("kernel" -> kernel, "lambda" -> lambda)
      optimize <- Seq(true, false)
    } codegen(
      entry = "Test",
      sources = Map("Test.scala" -> code),
      setupConfig = _.withTargetTriple(triple)
        .withCompileOptions(options)
        .withOptimize(optimize)
    ) {
      case (_, _, outfiles) =>
        val ir = emittedIr(outfiles)
        assertEquals(
          s"$name, $triple, $options, optimize = $optimize",
          expected,
          Seq(4, 8, 16).filter(n => ir.contains(s"add <$n x i32>"))
        )
        // The shape is not allocated
        if (optimize) assertFalse(name, ir.contains("SimdShapeOf"))
    }

  @Test def linksAllSizesForUnknownCpu(): Unit = {
    assertLanes(X86_64)(4, 8, 16)
    assertLanes(X86)(4, 8, 16)
  }

  @Test def linksNoSmallerSizesThanOfTarget(): Unit = {
    assertLanes(X86_64, "-march=x86-64-v3")(8, 16)
    assertLanes(X86_64, "-march=x86-64-v4")(16)
  }

  @Test def linksOneSizeForOtherArchitectures(): Unit = {
    assertLanes(Arm)(4)
    assertLanes(RiscV)(4)
  }
}
