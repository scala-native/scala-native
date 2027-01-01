package scala.scalanative.testinterface

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.testinterface.Command._

class CommandTest {
  private def parse(args: String*) = Command.parse(args.toList)
  private def assertInvalid(args: String*): Unit =
    assertTrue(args.mkString(" "), parse(args: _*).isLeft)

  @Test def serverPort(): Unit = {
    assertEquals(Right(Connect(12345)), parse("--server-port=12345"))
    assertInvalid("--server-port=")
    assertInvalid("--server-port=foo")
    assertInvalid("--server-port=0")
    assertInvalid("--server-port=65536")
    assertInvalid("--server-port=12345", "--list")
    assertInvalid("*Test", "--server-port=12345")
  }

  // Sent by test runners of Scala Native 0.5.x
  @Test def bareServerPort(): Unit = {
    assertEquals(Right(Connect(12345)), parse("12345"))
    assertInvalid("99999999999")
  }

  @Test def standalone(): Unit = {
    assertEquals(Right(Standalone()), parse())
    assertEquals(
      Right(
        Standalone(
          list = true,
          logLevel = LogLevel.Debug,
          jobs = 3,
          patterns = List("*FooTest", "BarTest")
        )
      ),
      parse("*FooTest", "--list", "--log-level=debug", "--jobs=3", "BarTest")
    )
    assertInvalid("--log-level=foo")
    assertInvalid("--jobs=0")
    assertInvalid("--jobs=foo")
    assertInvalid("--foo")
  }

  @Test def frameworkArgs(): Unit = {
    assertEquals(
      Right(
        Standalone(frameworkArgs =
          List(
            Some("munit") -> "--tests=a b",
            None -> "-x=y",
            Some("JUnit") -> "-v",
            Some("munit") -> ""
          )
        )
      ),
      parse(
        "--framework-arg=munit=--tests=a b",
        "--test-arg=-x=y",
        "--framework-arg=JUnit=-v",
        "--framework-arg=munit="
      )
    )
    assertInvalid("--test-arg")
    assertInvalid("--framework-arg=munit")
    assertInvalid("--framework-arg==-v")
  }

  @Test def help(): Unit =
    assertEquals(Right(Help), parse("--list", "--help"))
}
