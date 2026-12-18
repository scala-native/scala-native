package org.scalanative.testsuite.javalib.lang

import java.io._
import java.nio.charset.StandardCharsets.UTF_8
import java.util.concurrent.TimeUnit

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

import scala.scalanative.junit.utils.AssumesHelper.assumeMultithreadingIsEnabled

/** A user-defined Process implementing only the abstract methods. */
class MinimalProcess(stdout: String = "", stderr: String = "") extends Process {
  @volatile var exitCode: Option[Int] = None
  @volatile var destroyCalls = 0
  val stdin = new ByteArrayOutputStream()

  def getOutputStream(): OutputStream = stdin
  def getInputStream(): InputStream =
    new ByteArrayInputStream(stdout.getBytes(UTF_8))
  def getErrorStream(): InputStream =
    new ByteArrayInputStream(stderr.getBytes(UTF_8))
  def waitFor(): Int = {
    while (exitCode.isEmpty) Thread.sleep(5)
    exitCode.get
  }
  def exitValue(): Int =
    exitCode.getOrElse(throw new IllegalThreadStateException("running"))
  def destroy(): Unit = {
    destroyCalls += 1
    exitCode = Some(143)
  }
}

class ProcessDefaultsTest {

  @Test def destroyForciblyCallsDestroy(): Unit = {
    val p = new MinimalProcess()
    assertTrue(p.isAlive())
    assertSame(p, p.destroyForcibly())
    assertEquals(1, p.destroyCalls)
    assertFalse(p.isAlive())
    assertEquals(143, p.exitValue())
  }

  @Test def waitForTimeoutWhileRunning(): Unit = {
    val p = new MinimalProcess()
    assertFalse(p.waitFor(0, TimeUnit.SECONDS))
    assertFalse(p.waitFor(-1, TimeUnit.SECONDS))
    assertFalse(p.waitFor(Long.MinValue, TimeUnit.NANOSECONDS))
    val start = System.nanoTime()
    assertFalse(p.waitFor(20, TimeUnit.MILLISECONDS))
    val elapsedMillis = (System.nanoTime() - start) / 1000000
    assertTrue(s"returned after $elapsedMillis ms", elapsedMillis >= 20)
  }

  @Test def waitForTimeoutAfterExit(): Unit = {
    val p = new MinimalProcess()
    p.exitCode = Some(0)
    assertTrue(p.waitFor(0, TimeUnit.SECONDS))
    assertTrue(p.waitFor(-1, TimeUnit.SECONDS))
    assertTrue(p.waitFor(1, TimeUnit.DAYS))
  }

  @Test def waitForTimeoutNullUnit(): Unit = {
    val p = new MinimalProcess()
    assertThrows(classOf[NullPointerException], p.waitFor(1, null))
  }

  @Test def waitForTimeoutInterrupted(): Unit = {
    assumeMultithreadingIsEnabled()
    val p = new MinimalProcess()
    Thread.currentThread().interrupt()
    try
      assertThrows(
        classOf[InterruptedException],
        p.waitFor(1, TimeUnit.SECONDS)
      )
    finally Thread.interrupted()

    p.exitCode = Some(0)
    Thread.currentThread().interrupt()
    try assertTrue(p.waitFor(1, TimeUnit.SECONDS))
    finally Thread.interrupted()
  }
}
