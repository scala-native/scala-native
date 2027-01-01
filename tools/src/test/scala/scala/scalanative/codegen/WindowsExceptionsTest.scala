package scala.scalanative.codegen

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.build.NativeConfig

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
        val ir = emittedIr(outfiles)
        Set("scalanative_personality", "__CxxFrameHandler3")
          .filter(ir.contains(_))
    }

  private val targets = Seq("x86_64-pc-windows-msvc", "aarch64-pc-windows-msvc")

  @Test def landingPadsByDefault(): Unit =
    for (triple <- targets)
      assertEquals(
        triple,
        Set("scalanative_personality"),
        personalities(triple)
      )

  @Test def cxxExceptionsOnRequest(): Unit =
    for (triple <- targets)
      assertEquals(
        triple,
        Set("__CxxFrameHandler3"),
        personalities(triple, _.withCppOptions(Seq("-fcxx-exceptions")))
      )
}
