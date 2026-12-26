package scala.scalanative.codegen

import java.nio.file.Files

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.build.Sanitizer

class AddressSanitizerTest extends CodeGenSpec {

  private def source(multiShot: Boolean) = Map(
    "Main.scala" ->
      s"""|import scala.scalanative.unsafe._
          |
          |// Stands for Continuations.multi, which is linked with this define.
          |@extern @define("__SCALANATIVE_DELIMCC_MULTISHOT")
          |object MultiShot {
          |  def handlersReset(): Unit = extern
          |}
          |
          |object Main {
          |  @noinline def fill(p: Ptr[Int]): Unit = !p = 42
          |
          |  @noinline def escaping(): Int = {
          |    val p = stackalloc[Int]()
          |    fill(p)
          |    !p
          |  }
          |
          |  @noinline def variable(n: Int): Int = {
          |    var i = 0
          |    while (i < n) i += 2
          |    i
          |  }
          |
          |  def main(args: Array[String]): Unit = {
          |    ${if (multiShot) "MultiShot.handlersReset()" else ""}
          |    println(escaping() + variable(args.length))
          |  }
          |}""".stripMargin
  )

  /** Whether the definition of each method is instrumented */
  private def instrumented(
      methods: Seq[String],
      multiShot: Boolean
  ): Seq[Boolean] =
    codegen(
      entry = "Main",
      sources = source(multiShot),
      setupConfig = _.withSanitizer(Sanitizer.AddressSanitizer)
    ) {
      case (_, _, outfiles) =>
        val lines =
          outfiles.flatMap(p => new String(Files.readAllBytes(p)).linesIterator)
        val Group = "attributes (#[0-9]+) = \\{(.*)\\}".r
        val sanitized = lines.collect {
          case Group(id, attrs) if attrs.contains("sanitize_address") => id
        }.toSet
        methods.map { method =>
          val definition = lines
            .find(l => l.startsWith("define ") && l.contains(method))
            .getOrElse(throw new AssertionError(s"$method is not defined"))
          definition.contains("sanitize_address") ||
            definition.split(' ').exists(sanitized)
        }
    }

  private val methods = Seq("D8escaping", "D8variable", "D4fill")

  @Test def instrumentsScalaMethods(): Unit =
    assertEquals(
      Seq(true, true, true),
      instrumented(methods, multiShot = false)
    )

  // Multi-shot continuations relocate frames
  @Test def skipsEscapingStackMemoryWithMultiShotContinuations(): Unit =
    assertEquals(
      Seq(false, true, true),
      instrumented(methods, multiShot = true)
    )
}
