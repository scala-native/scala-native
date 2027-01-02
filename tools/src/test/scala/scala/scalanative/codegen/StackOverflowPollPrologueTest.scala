package scala.scalanative.codegen

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.build.Mode

/** A stack overflow poll, which may throw, clobbers what the unwinder sets on
 *  the way to a landing pad: on aarch64 that includes lr, which also keeps the
 *  prologue before the poll, as the compact unwind info of Apple targets needs.
 *  On x86_64 Apple targets r15 does the same: not the frame pointer, which LLVM
 *  would save around the poll, off the frame its landing pad expects. On x86_64
 *  it clobbers the AVX-512 registers too, which a native CPU has.
 */
class StackOverflowPollPrologueTest extends CodeGenSpec {

  private val source = Map(
    "Main.scala" ->
      """|object Main {
         |  def rec(n: Int): Int = if (n <= 0) 0 else rec(n - 1) + 1
         |  def main(args: Array[String]): Unit = println(rec(args.length))
         |}""".stripMargin
  )

  /** The stack overflow polls of `rec`, as textual IR. */
  private def polls(triple: String): Seq[String] =
    codegen(
      entry = "Main",
      sources = source,
      setupConfig = _.withTargetTriple(triple)
        .withMode(Mode.releaseFast)
        .withMultithreading(true)
        .withGarbageCollectorConfig(_.withTrapBasedYieldPoints(true))
    ) {
      case (_, _, outfiles) =>
        // The x86_64 asm spans lines: up to the end of its constraints
        val Poll = "(?s)asm sideeffect unwind \"[^\"]*\", \"[^\"]*\"".r
        val rec = functionLines(emittedIr(outfiles), "5Main$D3rec")
        Poll.findAllIn(rec.mkString("\n")).toList
    }

  private def check(
      triple: String,
      clobbered: Seq[String],
      kept: Seq[String]
  ) = {
    val found = polls(triple)
    assertTrue("no stack overflow poll found", found.nonEmpty)
    for (poll <- found) {
      for (r <- clobbered) assertTrue(s"~{$r}: $poll", poll.contains(s"~{$r}"))
      for (r <- kept) assertFalse(s"~{$r}: $poll", poll.contains(s"~{$r}"))
    }
  }

  @Test def aarch64PollClobbersTheLinkRegister(): Unit = {
    check("arm64-apple-macosx11.0.0", Seq("lr", "x17"), Nil)
    check("aarch64-unknown-linux-gnu", Seq("lr", "x17"), Nil)
  }

  @Test def appleX86PollClobbersACalleeSavedRegister(): Unit =
    check("x86_64-apple-macosx10.15.0", Seq("r15", "rcx", "xmm31"), Seq("rbp"))

  @Test def linuxX86PollKeepsShrinkWrapping(): Unit =
    check(
      "x86_64-unknown-linux-gnu",
      Seq("rcx", "xmm16", "xmm31", "k7"),
      Seq("rbp", "r15")
    )
}
