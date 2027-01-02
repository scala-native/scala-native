package scala.scalanative
package codegen

import java.nio.file.{Files, Path}

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.build.IO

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

  // Hashes of the IR files' contents: their names come from the directory of the
  // sources, which each compilation of the test program writes anew
  private def generatedIR(textual: Boolean): Seq[String] =
    codegen("Test", sources, _.withEmitTextualIR(textual)) {
      case (_, _, files) =>
        val extension = if (textual) ".ll" else ".bc"
        assertTrue(
          files.mkString(", "),
          files.forall(_.toString.endsWith(extension))
        )
        if (!textual) files.foreach(assertBitcodeMagic)
        files.map(file => IO.sha1(file).map("%02x".format(_)).mkString).sorted
    }

  private def assertBitcodeMagic(file: Path): Unit = {
    val start = new Array[Byte](4)
    val in = Files.newInputStream(file)
    try in.read(start)
    finally in.close()
    assertArrayEquals(
      file.toString,
      Array('B'.toByte, 'C'.toByte, 0xc0.toByte, 0xde.toByte),
      start
    )
  }

  private def assertSameIR(textual: Boolean): Unit = {
    val first = generatedIR(textual)
    val second = generatedIR(textual)
    assertEquals("the number of IR files", first.size, second.size)
    val differing = first.zip(second).count { case (a, b) => a != b }
    assertEquals("IR files that differ between two links", 0, differing)
  }

  @Test def twoLinksGenerateTheSameIR(): Unit = assertSameIR(textual = true)

  @Test def twoLinksGenerateTheSameBitcode(): Unit =
    assertSameIR(textual = false)
}
