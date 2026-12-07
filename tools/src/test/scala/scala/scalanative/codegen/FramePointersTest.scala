package scala.scalanative.codegen

import java.nio.file.Files

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.build.BuildTarget

/** Frame pointers on 64-bit aarch64 and x86_64 outside Windows, unless
 *  multi-shot continuations are linked or a static library is built outside
 *  Apple, see `build.Config.keepsFramePointers`.
 */
class FramePointersTest extends CodeGenSpec {

  private val FramePointer = "\"frame-pointer\"=\"non-leaf\""
  private val Kept = Seq(
    "arm64-apple-macosx11.0.0",
    "aarch64-unknown-linux-gnu",
    "x86_64-apple-macosx11.0.0",
    "x86_64-unknown-linux-gnu"
  )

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
      usesMultiShot: Boolean,
      buildTarget: BuildTarget = BuildTarget.application
  ): Boolean =
    codegen(
      entry = "Main",
      sources = source(usesMultiShot),
      setupConfig = _.withTargetTriple(triple).withBuildTarget(buildTarget)
    ) {
      case (_, _, outfiles) =>
        outfiles.exists(p =>
          new String(Files.readAllBytes(p)).contains(FramePointer)
        )
    }

  @Test def keptOn64BitAarch64AndX86(): Unit =
    for (triple <- Kept)
      assertTrue(triple, emitsFramePointers(triple, usesMultiShot = false))

  @Test def notKeptWithMultiShotContinuations(): Unit =
    for (triple <- Kept)
      assertFalse(triple, emitsFramePointers(triple, usesMultiShot = true))

  @Test def notKeptElsewhere(): Unit = {
    val others = Seq("x86_64-pc-windows-msvc", "i686-unknown-linux-gnu")
    for (triple <- others)
      assertFalse(triple, emitsFramePointers(triple, usesMultiShot = false))
  }

  @Test def staticLibrariesOnlyOnApple(): Unit =
    for (triple <- Kept)
      assertEquals(
        triple,
        triple.contains("apple"),
        emitsFramePointers(
          triple,
          usesMultiShot = false,
          buildTarget = BuildTarget.libraryStatic
        )
      )
}
