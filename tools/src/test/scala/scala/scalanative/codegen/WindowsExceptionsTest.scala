package scala.scalanative.codegen

import java.nio.file.Files

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.build.NativeConfig

/** Which exception handling Windows targets use, see
 *  `build.Config.usingWindowsLandingPads`.
 */
class WindowsExceptionsTest extends CodeGenSpec {

  private val source = Map(
    "Main.scala" ->
      """|object Main {
         |  def main(args: Array[String]): Unit =
         |    try println(args(0))
         |    catch { case _: Exception => println("caught") }
         |}""".stripMargin
  )

  private def personalities(
      triple: String,
      setup: NativeConfig => NativeConfig = identity
  ): Set[String] =
    codegen(
      entry = "Main",
      sources = source,
      setupConfig = c => setup(c.withTargetTriple(triple))
    ) {
      case (_, _, outfiles) =>
        val ir = outfiles.map(p => new String(Files.readAllBytes(p)))
        Set("scalanative_personality", "__CxxFrameHandler3")
          .filter(name => ir.exists(_.contains(name)))
    }

  @Test def landingPadsOnX64(): Unit =
    assertEquals(
      Set("scalanative_personality"),
      personalities("x86_64-pc-windows-msvc")
    )

  @Test def cxxExceptionsElsewhere(): Unit =
    for (triple <- Seq("aarch64-pc-windows-msvc", "i686-pc-windows-msvc"))
      assertEquals(triple, Set("__CxxFrameHandler3"), personalities(triple))

  @Test def cxxExceptionsOnRequest(): Unit =
    assertEquals(
      Set("__CxxFrameHandler3"),
      personalities(
        "x86_64-pc-windows-msvc",
        _.withCppOptions(Seq("-fcxx-exceptions"))
      )
    )
}
