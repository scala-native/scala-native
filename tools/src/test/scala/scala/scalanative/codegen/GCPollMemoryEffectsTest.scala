package scala.scalanative.codegen

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files

import org.junit.Assert._
import org.junit.{Assume, Test}

import scala.scalanative.codegen.llvm.ir.BitcodeWriterTest.{clang, disassemble}

/** The trap-based GC poll on aarch64 is inline assembly. LLVM takes inline
 *  assembly for a read and write of any memory unless the call says otherwise,
 *  and then reloads every field and array length of a loop after its poll.
 */
class GCPollMemoryEffectsTest extends CodeGenSpec {

  private val source = Map(
    "Main.scala" ->
      """|object Main {
         |  var values: Array[Int] = Array(1, 2, 3)
         |  def sum(): Int = {
         |    var s = 0
         |    var i = 0
         |    while (i < values.length) { s += values(i); i += 1 }
         |    s
         |  }
         |  def main(args: Array[String]): Unit = println(sum())
         |}""".stripMargin
  )

  /** The attributes of the poll calls of the program, as LLVM reads them. */
  private def pollAttributes(textual: Boolean): Seq[String] =
    codegen(
      entry = "Main",
      sources = source,
      setupConfig = _.withTargetTriple("arm64-apple-macosx11.0.0")
        .withMultithreading(true)
        .withGarbageCollectorConfig(_.withTrapBasedYieldPoints(true))
        .withEmitTextualIR(textual)
    ) {
      case (_, _, outfiles) =>
        val modules =
          if (textual)
            outfiles.map(p => new String(Files.readAllBytes(p), UTF_8))
          else outfiles.filter(_.toString.endsWith(".bc")).map(disassemble)
        val Poll = """.*call void asm sideeffect "ldr x16, \[\$0\]".*\)(.*)""".r
        val Group = """attributes (#\d+) = \{(.*)\}""".r
        modules.flatMap { module =>
          val lines = module.linesIterator.toSeq
          val groups =
            lines.collect { case Group(id, attrs) => id -> attrs }.toMap
          lines.collect {
            case Poll(suffix) =>
              """#\d+""".r.findFirstIn(suffix).map(groups).getOrElse("")
          }
        }
    }

  @Test def pollTouchesOnlyInaccessibleMemory(): Unit = {
    Assume.assumeTrue("clang not found", clang.isDefined)
    val attrs = pollAttributes(textual = false)
    assertTrue("no poll found", attrs.nonEmpty)
    for (a <- attrs) {
      // LLVM 16+ upgrades `inaccessiblememonly` of the bitcode to `memory`
      assertTrue(
        a,
        a.contains("memory(inaccessiblemem: readwrite)") ||
          a.contains("inaccessiblememonly")
      )
      assertTrue(a, a.contains("nounwind"))
    }
  }

  @Test def textualIRKeepsThePollUnannotated(): Unit = {
    val attrs = pollAttributes(textual = true)
    assertTrue("no poll found", attrs.nonEmpty)
    attrs.foreach(a => assertEquals("", a))
  }
}
