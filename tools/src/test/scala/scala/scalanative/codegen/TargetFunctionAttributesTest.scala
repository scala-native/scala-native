package scala.scalanative.codegen

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.build.{LTO, TargetFunctionAttributes}

/** Under LTO generated functions carry clang's target attributes, see
 *  `build.TargetFunctionAttributes`.
 */
class TargetFunctionAttributesTest extends CodeGenSpec {

  private val source = Map(
    "Main.scala" ->
      """|object Main {
         |  def main(args: Array[String]): Unit = println("ok")
         |}""".stripMargin
  )

  private def emitted(lto: LTO): (Seq[(String, String)], String) =
    codegen(entry = "Main", sources = source, setupConfig = _.withLTO(lto)) {
      case (config, analysis, outfiles) =>
        (TargetFunctionAttributes(config, analysis), emittedIr(outfiles))
    }

  @Test def parsesClangAttributes(): Unit = {
    val ll =
      """|define void @f() #0 {
         |  ret void
         |}
         |attributes #0 = { noinline "frame-pointer"="non-leaf" "target-cpu"="apple-m1" "target-features"="+aes,+neon" "tune-cpu"="apple-m5" }
         |attributes #1 = { "target-cpu"="other" }""".stripMargin
    assertEquals(
      Seq(
        "target-cpu" -> "apple-m1",
        "target-features" -> "+aes,+neon",
        "tune-cpu" -> "apple-m5"
      ),
      TargetFunctionAttributes.parse(ll)
    )
    assertEquals(Nil, TargetFunctionAttributes.parse("junk"))
  }

  @Test def emittedUnderLTO(): Unit = {
    val (attrs, ir) = emitted(LTO.thin)
    // clang sets at least target-cpu on every supported target
    assertTrue(attrs.exists(_._1 == "target-cpu"))
    for ((k, v) <- attrs)
      assertTrue(s"$k=$v", ir.contains(s""""$k"="$v""""))
  }

  @Test def notEmittedWithoutLTO(): Unit = {
    val (attrs, ir) = emitted(LTO.none)
    assertEquals(Nil, attrs)
    assertFalse(ir.contains("\"target-cpu\""))
  }
}
