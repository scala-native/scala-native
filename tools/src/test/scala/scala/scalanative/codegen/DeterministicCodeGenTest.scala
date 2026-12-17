package scala.scalanative
package codegen

import java.nio.charset.StandardCharsets
import java.nio.file.Files

import org.junit.Assert._
import org.junit.Test

/** Two links of the same program generate the same LLVM IR. */
class DeterministicCodeGenTest extends CodeGenSpec {

  // Enough subclasses that an order by identity hash differs between links
  private val sources = Map("Test.scala" -> {
    val classes = (1 to 16)
      .map(i => s"final class C$i extends Base { def id: Int = $i }")
      .mkString("\n")
    val instances = (1 to 16).map(i => s"new C$i").mkString(", ")
    s"""|trait Base { def id: Int }
        |$classes
        |object Test {
        |  def main(args: Array[String]): Unit = {
        |    val all: Array[Base] = Array($instances)
        |    println(all.map(_.id).sum)
        |    println(all(args.length).isInstanceOf[C7])
        |  }
        |}
        |""".stripMargin
  })

  // The IR files' contents: their names come from the directory of the
  // sources, which each compilation of the test program writes anew
  private def generatedIR(textual: Boolean): Seq[String] =
    codegen("Test", sources, _.withEmitTextualIR(textual)) {
      case (_, _, files) =>
        val extension = if (textual) ".ll" else ".bc"
        assertTrue(
          files.mkString(", "),
          files.forall(_.toString.endsWith(extension))
        )
        files
          .map(file =>
            new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1)
          )
          .sorted
    }

  /** The IR of a link, checked equal to that of a second link. */
  private def sameIR(textual: Boolean): Seq[String] = {
    val first = generatedIR(textual)
    val second = generatedIR(textual)
    assertEquals("the number of IR files", first.size, second.size)
    val differing = first.zip(second).count { case (a, b) => a != b }
    assertEquals("IR files that differ between two links", 0, differing)
    first
  }

  @Test def twoLinksGenerateTheSameIR(): Unit = sameIR(textual = true)

  @Test def twoLinksGenerateTheSameBitcode(): Unit = {
    val files = sameIR(textual = false)
    // The bitcode magic, 'BC' 0xC0DE
    assertTrue(files.forall(_.startsWith("BC\u00c0\u00de")))
  }
}
