package scala.scalanative
package linker

import scala.concurrent.Await
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.duration._

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.build.{Config, ScalaNative}
import scala.scalanative.util.Scope

class MainClassTest extends LinkerSpec {

  private def linkError(config: Config): String =
    Scope { implicit in =>
      val linked = ScalaNative.link(config, ScalaNative.entries(config))
      Await.ready(linked, 1.minute).value.get match {
        case scala.util.Failure(ex: LinkingException) => ex.getMessage
        case other => fail(s"Expected LinkingException, got $other"); ""
      }
    }

  @Test def mainClassIsNotAnObject(): Unit =
    doesNotLink(
      "App",
      """|class App {
         |  def main(args: Array[String]): Unit = println("hello")
         |}
         |""".stripMargin
    ) {
      case (config, result) =>
        val expected = "Main class 'App' does not define a static main method"
        assertTrue(
          ScalaNative
            .mainClassError(config, result)
            .exists(_.startsWith(expected))
        )
        assertTrue(linkError(config).startsWith(expected))
    }

  @Test def mainClassNotFound(): Unit =
    doesNotLink("foo.Missing", "object Other") {
      case (config, result) =>
        val expected =
          "Main class 'foo.Missing' was not found on the classpath."
        assertEquals(Some(expected), ScalaNative.mainClassError(config, result))
        assertEquals(expected, linkError(config))
    }

  @Test def otherMissingSymbolsKeepGenericError(): Unit =
    doesNotLink(
      "App",
      """|object App {
         |  def main(args: Array[String]): Unit = new java.sql.Time(0L)
         |}
         |""".stripMargin
    ) {
      case (config, result) =>
        assertEquals(None, ScalaNative.mainClassError(config, result))
    }
}
