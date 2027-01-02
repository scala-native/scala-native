package scala.scalanative
package optimizer

import org.junit.Assert._
import org.junit._

import scala.scalanative.OptimizerSpec

/** Conversions of constants to `Size` are evaluated on every platform. */
class SizeConversionsTest extends OptimizerSpec {

  private val sources = Map(
    "Test.scala" ->
      """|import scala.scalanative.runtime.Intrinsics._
         |import scala.scalanative.runtime.RawSize
         |object Test {
         |  @noinline def fromLong(): RawSize = castLongToRawSize(0x100000010L)
         |  @noinline def fromInt(): RawSize = castIntToRawSize(-16)
         |  def main(args: Array[String]): Unit = {
         |    println(castRawSizeToInt(fromLong()))
         |    println(castRawSizeToInt(fromInt()))
         |  }
         |}
         |""".stripMargin
  )

  private def assertSizes(triple: String)(fromLong: Long): Unit =
    optimize("Test", sources, _.withTargetTriple(triple)) {
      case (_, result) =>
        def check(name: String, expected: Long) = {
          val method = optimizedMethod(result.defns, "Test$", name)
          assertEquals(
            s"$triple: ${method.show}",
            Seq(nir.Val.Size(expected)),
            returned(method)
          )
        }
        check("fromLong", fromLong)
        check("fromInt", -16L)
    }

  @Test def sizesOf64Bits(): Unit =
    assertSizes("x86_64-unknown-linux-gnu")(0x100000010L)

  @Test def sizesOf32Bits(): Unit =
    assertSizes("i686-unknown-linux-gnu")(16L)
}
