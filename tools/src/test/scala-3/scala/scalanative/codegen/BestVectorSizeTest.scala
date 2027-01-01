package scala.scalanative
package codegen

import org.junit.Assert._
import org.junit.Test

/** Which versions of code `Simd.best` links. */
class BestVectorSizeTest extends CodeGenSpec {
  private val Arm = "aarch64-unknown-linux-gnu"
  private val X86_64 = "x86_64-unknown-linux-gnu"
  private val X86 = "i686-unknown-linux-gnu"
  private val RiscV = "riscv64-unknown-linux-gnu"

  // Operations tell which vectors come from the kernel and from the lambda. The sum of
  // floats is not used, because it adds halves of vectors
  private val source =
    """|import scala.scalanative.simd._
       |object Sum extends Simd.Kernel[Int, Array[Int], Int] {
       |  inline def apply[N <: Simd.Lanes](xs: Array[Int]): Int = {
       |    val s = Simd[N, Int]
       |    var acc = s.zero
       |    var i = 0
       |    while (i <= xs.length - s.lanes) {
       |      acc = acc + s.load(xs, i)
       |      i += s.lanes
       |    }
       |    acc.sum
       |  }
       |}
       |object Test {
       |  @noinline def kernel(xs: Array[Int]): Int = Simd.best(Sum)(xs)
       |  @noinline def lambda(xs: Array[Float]): Float =
       |    Simd.best[Float] { s =>
       |      var acc = s.splat(1f)
       |      var i = 0
       |      while (i <= xs.length - s.lanes) {
       |        acc = acc * s.load(xs, i)
       |        i += s.lanes
       |      }
       |      acc.reduceMax
       |    }
       |  @noinline def fold(xs: Array[Double]): Double =
       |    Simd.best[Double] { s => s.fold(xs)(s.splat(1d))(_ * _).reduceMax }
       |  def main(args: Array[String]): Unit = {
       |    println(fold(Array.fill(64)(args.length.toDouble)))
       |    println(kernel(Array.fill(64)(args.length)))
       |    println(lambda(Array.fill(64)(args.length.toFloat)))
       |  }
       |}""".stripMargin

  private def assertLanes(
      triple: String,
      options: Seq[String] = Nil,
      optimize: Boolean = true
  )(expected: Int*): Unit =
    codegen(
      entry = "Test",
      sources = Map("Test.scala" -> source),
      setupConfig = _.withTargetTriple(triple)
        .withCompileOptions(options)
        .withOptimize(optimize)
    ) {
      case (_, _, outfiles) =>
        val ir = emittedIr(outfiles)
        // Each version of the loops written here has one of these instructions
        def lanes(op: String, ty: String) =
          Seq(2, 4, 8, 16).flatMap { n =>
            ir.linesIterator.filter(_.contains(s"$op <$n x $ty>")).map(_ => n)
          }
        val target = s"$triple, $options, optimize = $optimize"
        assertEquals(s"kernel, $target", expected, lanes("add", "i32"))
        assertEquals(s"lambda, $target", expected, lanes("fmul", "float"))
        // The last elements, which do not fill a vector, are joined separately
        assertEquals(
          s"fold, $target",
          expected.map(_ / 2).distinct,
          lanes("fmul", "double").distinct
        )
        // Objects that only the compiler needs are not allocated
        assertFalse(target, ir.contains("SimdBest"))
        if (optimize) assertFalse(target, ir.contains("SimdShape"))
    }

  @Test def linksAllSizesForUnknownCpu(): Unit = {
    assertLanes(X86_64)(4, 8, 16)
    assertLanes(X86_64, optimize = false)(4, 8, 16)
    assertLanes(X86)(4, 8, 16)
  }

  @Test def linksNoSmallerSizesThanOfTarget(): Unit = {
    assertLanes(X86_64, Seq("-march=x86-64-v3"))(8, 16)
    assertLanes(X86_64, Seq("-march=x86-64-v4"))(16)
  }

  @Test def linksOneSizeForOtherArchitectures(): Unit = {
    assertLanes(Arm)(4)
  }

  // Code for 128 bits needs the extension `v` too
  @Test def linksSizesOfRiscV(): Unit = {
    assertLanes(RiscV)(4, 4, 8, 16)
    assertLanes(RiscV, optimize = false)(4, 4, 8, 16)
    assertLanes(RiscV, Seq("-march=rv64gcv"))(4, 8, 16)
    assertLanes(RiscV, Seq("-march=rv64gcv_zvl256b"))(8, 16)
    assertLanes(RiscV, Seq("-march=rv64gcv_zvl512b"))(16)
  }
}
