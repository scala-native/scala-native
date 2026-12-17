package org.scalanative.testsuite.javalib.lang

import java.util.concurrent.{TimeUnit, TimeoutException}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class ProcessDefaultsTestOnJDK9 {

  @Test def handleMethodsUnsupported(): Unit = {
    val p = new MinimalProcess()
    val uoe = classOf[UnsupportedOperationException]
    assertThrows(uoe, p.toHandle())
    assertThrows(uoe, p.pid())
    assertThrows(uoe, p.info())
    assertThrows(uoe, p.children())
    assertThrows(uoe, p.descendants())
    assertThrows(uoe, p.supportsNormalTermination())
  }

  @Test def onExitCompletesAfterExit(): Unit = {
    val p = new MinimalProcess()
    val f1, f2 = p.onExit()
    assertNotSame(f1, f2)
    assertFalse(f1.isDone())
    p.destroy()
    assertSame(p, f1.get(5, TimeUnit.SECONDS))
    assertSame(p, f2.get(5, TimeUnit.SECONDS))
  }

  @Test def onExitTimedGetWhileRunning(): Unit = {
    val p = new MinimalProcess()
    val f = p.onExit()
    assertThrows(
      classOf[TimeoutException],
      f.get(10, TimeUnit.MILLISECONDS)
    )
    p.destroy()
    assertSame(p, f.get(5, TimeUnit.SECONDS))
  }

  @Test def onExitCancelWhileRunning(): Unit = {
    val p = new MinimalProcess()
    val f = p.onExit()
    try {
      assertTrue(f.cancel(false))
      assertTrue(f.isCancelled())
      assertTrue(p.isAlive())
    } finally p.destroy()
  }
}
