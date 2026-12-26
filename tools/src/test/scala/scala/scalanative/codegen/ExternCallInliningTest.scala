package scala.scalanative.codegen

import java.nio.file.Files

import org.junit.Assert._
import org.junit.Test

/** Calls to extern methods carry the inline hint of their declaration. */
class ExternCallInliningTest extends CodeGenSpec {

  private val source = Map(
    "Main.scala" ->
      """|import scala.scalanative.unsafe._
         |import scala.scalanative.annotation.alwaysinline
         |
         |@extern
         |object Native {
         |  @noinline def native_never(): Unit = extern
         |  @alwaysinline def native_always(): Unit = extern
         |  def native_default(): Unit = extern
         |  def native_shared(): Unit = extern
         |}
         |
         |@extern
         |object Other {
         |  @noinline def native_shared(): Unit = extern
         |}
         |
         |object Main {
         |  def main(args: Array[String]): Unit = {
         |    Native.native_never()
         |    Native.native_always()
         |    Native.native_default()
         |    Native.native_shared()
         |    Other.native_shared()
         |  }
         |}""".stripMargin
  )

  @Test def callsCarryTheHint(): Unit =
    codegen(entry = "Main", sources = source) {
      case (_, _, outfiles) =>
        val lines =
          outfiles.flatMap(p => new String(Files.readAllBytes(p)).linesIterator)
        def hints(name: String): Set[Option[String]] =
          lines
            .filter(l =>
              (l.contains("call ") || l.contains("invoke ")) &&
                l.contains(name + "\"(")
            )
            .map(l =>
              Seq("noinline", "alwaysinline").find(h => l.contains(s") $h"))
            )
            .toSet

        assertEquals(Set(Some("noinline")), hints("native_never"))
        assertEquals(Set(Some("alwaysinline")), hints("native_always"))
        assertEquals(Set(None), hints("native_default"))
        // Bindings of one symbol keep their own hint
        assertEquals(Set(None, Some("noinline")), hints("native_shared"))
    }
}
