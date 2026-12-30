package org.scalanative.testsuite.javalib.nio.channels

import java.nio.channels._
import java.util.concurrent.atomic.AtomicInteger

import org.junit.Assert._
import org.junit.{BeforeClass, Test}

import scala.scalanative.junit.utils.AssumesHelper

/* K3, K4, K9 for virtual threads: a virtual thread blocked in select is
 * released by readiness, wakeup, interrupt and close.
 */
object SelectorVirtualThreadTest {
  @BeforeClass def checkRuntime(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()
  }

  private def vblocked(name: String)(op: => Unit) =
    new NetChannelTestUtils.Blocked(
      name,
      (n, body) => Thread.ofVirtual().name(n).start(body)
    )(op)
}

class SelectorVirtualThreadTest {
  import NetChannelTestUtils._
  import SelectorVirtualThreadTest._

  private def withSelector[T](body: Selector => T): T = {
    val sel = Selector.open()
    try body(sel)
    finally sel.close()
  }

  @Test def readinessReleasesVirtualSelect(): Unit = withPair { (a, b) =>
    withSelector { sel =>
      b.configureBlocking(false)
      val key = b.register(sel, SelectionKey.OP_READ)
      val count = new AtomicInteger(-1)
      val vt = vblocked("vselect")(count.set(sel.select()))
      Thread.sleep(SettleMillis)
      assertFalse(vt.done)
      a.write(bytes("v"))
      vt.assertSucceeded()
      assertEquals(1, count.get())
      assertTrue(key.isReadable())
    }
  }

  @Test def wakeupReleasesVirtualSelect(): Unit = withSelector { sel =>
    val vt = vblocked("vselect")(sel.select())
    Thread.sleep(SettleMillis)
    assertFalse(vt.done)
    sel.wakeup()
    vt.assertSucceeded()
  }

  @Test def timedVirtualSelectTimesOut(): Unit = withSelector { sel =>
    val took = new java.util.concurrent.atomic.AtomicLong()
    val vt = vblocked("vselect")({
      val start = System.nanoTime()
      sel.select(100)
      took.set((System.nanoTime() - start) / 1000000)
    })
    vt.assertSucceeded()
    assertTrue(s"select(100) took ${took.get()} ms", took.get() >= 90)
  }

  @Test def interruptReleasesVirtualSelect(): Unit = withSelector { sel =>
    val vt = vblocked("vselect")(sel.select())
    Thread.sleep(SettleMillis)
    vt.thread.interrupt()
    vt.assertSucceeded()
    assertTrue("interrupt status kept", vt.interruptedAtEnd)
  }

  @Test def closeReleasesVirtualSelect(): Unit = {
    val sel = Selector.open()
    val vt = vblocked("vselect")(sel.select())
    Thread.sleep(SettleMillis)
    sel.close()
    assertTrue(joined(vt.thread, Bound))
    if (vt.failure != null)
      assertTrue(vt.failure.isInstanceOf[ClosedSelectorException])
  }

  @Test def platformWakesVirtualAndBack(): Unit = withSelector { sel =>
    // Several rounds, so a lost wakeup would show up as a timeout.
    var i = 0
    while (i < 50) {
      val vt = vblocked("vselect")(sel.select())
      if (i % 2 == 0) Thread.sleep(1)
      sel.wakeup()
      vt.assertSucceeded()
      i += 1
    }
  }
}
