package scala.scalanative.codegen

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.build.Mode

/** On Apple targets the compact unwind info of a function describes its frame
 *  after the prologue: a stack overflow poll, which may throw, has to come
 *  after it, as a call does.
 */
class StackOverflowPollPrologueTest extends CodeGenSpec {

  private val source = Map(
    "Main.scala" ->
      """|object Main {
         |  def rec(n: Int): Int = if (n <= 0) 0 else rec(n - 1) + 1
         |  def main(args: Array[String]): Unit = println(rec(args.length))
         |}""".stripMargin
  )

  /** The stack overflow polls, as textual IR. */
  private def polls(triple: String): Seq[String] =
    codegen(
      entry = "Main",
      sources = source,
      setupConfig = _.withTargetTriple(triple)
        .withMode(Mode.releaseFast)
        .withMultithreading(true)
        .withGarbageCollectorConfig(_.withTrapBasedYieldPoints(true))
        .withEmitTextualIR(true)
    ) {
      case (_, _, outfiles) =>
        // The x86_64 asm spans lines: up to the end of its constraints
        val Poll = "(?s)asm sideeffect unwind \"[^\"]*\", \"[^\"]*\"".r
        outfiles
          .map(p => new String(Files.readAllBytes(p), UTF_8))
          .flatMap(Poll.findAllIn(_))
    }

  private def check(triple: String, framed: String, apple: Boolean): Unit = {
    val found = polls(triple)
    assertTrue("no stack overflow poll found", found.nonEmpty)
    for (poll <- found)
      assertEquals(poll, apple, poll.contains(s"~{$framed}"))
  }

  @Test def appleArm64PollClobbersTheLinkRegister(): Unit =
    check("arm64-apple-macosx11.0.0", "lr", apple = true)

  @Test def appleX86PollClobbersTheFramePointer(): Unit =
    check("x86_64-apple-macosx10.15.0", "rbp", apple = true)

  @Test def linuxPollKeepsShrinkWrapping(): Unit = {
    check("aarch64-unknown-linux-gnu", "lr", apple = false)
    check("x86_64-unknown-linux-gnu", "rbp", apple = false)
  }
}
