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

  private def emitted(
      lto: LTO
  ): (Seq[(String, String)], CodeGenSpec.EmittedIr) =
    codegen(entry = "Main", sources = source, setupConfig = _.withLTO(lto)) {
      case (config, _, outfiles) =>
        (TargetFunctionAttributes(config), emittedIr(outfiles))
    }

  @Test def parsesClangAttributes(): Unit = {
    val ll =
      """|define internal void @included() #0 {
         |  ret void
         |}
         |define void @scalanative_target_probe() local_unnamed_addr #1 {
         |  ret void
         |}
         |attributes #0 = { "target-cpu"="other" }
         |attributes #1 = { noinline "frame-pointer"="non-leaf" "target-cpu"="apple-m1" "target-features"="+aes,+neon" "tune-cpu"="apple-m5" }""".stripMargin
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
    val definitions = ir.linesIterator.filter(_.startsWith("define ")).toSeq
    assertTrue(definitions.nonEmpty)
    for (definition <- definitions; (k, v) <- attrs)
      assertTrue(definition, definition.contains(s""""$k"="$v""""))
  }

  @Test def notEmittedWithoutLTO(): Unit = {
    val (attrs, ir) = emitted(LTO.none)
    assertEquals(Nil, attrs)
    assertFalse(ir.contains("\"target-cpu\""))
  }
}
