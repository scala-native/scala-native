package scala.scalanative.codegen

import java.nio.file.Files

import org.junit.Assert._
import org.junit.Test

/** Frame pointers on Apple arm64, for compact unwind info, unless multi-shot
 *  continuations are linked: resuming one moves its frames, and the frame
 *  records in them would point at the old addresses.
 */
class FramePointersTest extends CodeGenSpec {

  private val FramePointer = "\"frame-pointer\"=\"non-leaf\""
  private val AppleArm64 = "arm64-apple-macosx11.0.0"

  private def source(usesMultiShot: Boolean) = Map(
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
          |  def main(args: Array[String]): Unit = {
          |    ${if (usesMultiShot) "MultiShot.handlersReset()" else ""}
          |    println("ok")
          |  }
          |}""".stripMargin
  )

  private def emitsFramePointers(
      triple: String,
      usesMultiShot: Boolean
  ): Boolean =
    codegen(
      entry = "Main",
      sources = source(usesMultiShot),
      setupConfig = _.withTargetTriple(triple)
    ) {
      case (_, _, outfiles) =>
        outfiles.exists(p =>
          new String(Files.readAllBytes(p)).contains(FramePointer)
        )
    }

  @Test def keptOnAppleArm64(): Unit =
    assertTrue(emitsFramePointers(AppleArm64, usesMultiShot = false))

  @Test def notKeptOnAppleArm64WithMultiShotContinuations(): Unit =
    assertFalse(emitsFramePointers(AppleArm64, usesMultiShot = true))

  @Test def notKeptElsewhere(): Unit = {
    val others = Seq("x86_64-apple-macosx11.0.0", "aarch64-unknown-linux-gnu")
    for (triple <- others)
      assertFalse(triple, emitsFramePointers(triple, usesMultiShot = false))
  }
}
