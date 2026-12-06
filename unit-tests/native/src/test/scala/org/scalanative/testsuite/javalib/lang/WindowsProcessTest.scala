package org.scalanative.testsuite.javalib.lang

import java.util.concurrent.TimeUnit

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{BeforeClass, Test}

import scala.scalanative.junit.utils.AssumesHelper._
import scala.scalanative.meta.LinktimeInfo.isWindows

object WindowsProcessTest {
  @BeforeClass
  def checkRuntime(): Unit = {
    assumeTrue("Windows only", isWindows)
    assumeSupportsSubprocesses()
  }
}

class WindowsProcessTest {

  private def cmd(args: String*): ProcessBuilder =
    new ProcessBuilder(("cmd.exe" +: "/c" +: args): _*)

  @Test def exitCodeEqualToStillActive(): Unit = {
    val proc = cmd("exit 259").start()
    assertTrue(proc.waitFor(30, TimeUnit.SECONDS))
    assertFalse(proc.isAlive())
    assertEquals(259, proc.exitValue())
    assertEquals(259, proc.waitFor())
  }

}
