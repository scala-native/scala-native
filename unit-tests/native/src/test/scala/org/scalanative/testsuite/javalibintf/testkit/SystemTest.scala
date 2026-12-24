package org.scalanative.testsuite.javalibintf.testkit

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.javalibintf.testkit
import scala.scalanative.libc.stdlib
import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.unsafe._

class SystemTest {
  private final val Name = "SCALA_NATIVE_TESTKIT_ENV"

  private def assertEnv(expected: String): Unit = {
    assertEquals(expected, System.getenv(Name))
    assertEquals(expected, System.getenv().get(Name))
    if (!isWindows) Zone.acquire { implicit z =>
      assertEquals(expected, fromCString(stdlib.getenv(toCString(Name))))
    }
  }

  @Test def setEnvAddsAndReplacesAVariable(): Unit =
    try {
      testkit.System.setEnv(Name, "first")
      assertEnv("first")
      testkit.System.setEnv(Name, "second")
      assertEnv("second")
    } finally testkit.System.unsetEnv(Name)

  @Test def unsetEnvRemovesAVariable(): Unit = {
    testkit.System.setEnv(Name, "value")
    testkit.System.unsetEnv(Name)
    assertEnv(null)
  }
}
