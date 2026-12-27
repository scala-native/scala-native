package org.scalanative.testsuite.javalib.nio.channels

import java.nio.channels._
import java.nio.channels.spi.SelectorProvider
import java.util.concurrent.atomic.AtomicInteger

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

/* K1, K3, K4: Selector lifecycle, wakeup, close and interrupt. */
class SelectorTest {
  import NetChannelTestUtils._

  def withSelector[T](body: Selector => T): T = {
    val sel = Selector.open()
    try body(sel)
    finally sel.close()
  }

  /** Runs `op` on a new thread, gives it time to block, then `disturb`s it;
   *  returns how long `op` took after the disturbance, in ms.
   */
  private def blockedThenReleased(op: => Unit)(disturb: Thread => Unit) = {
    val b = new Blocked("select")(op)
    Thread.sleep(SettleMillis)
    assertFalse("select returned before it was disturbed", b.done)
    disturb(b.thread)
    b.awaitDone()
    if (b.failure != null) throw b.failure
    b
  }

  @Test def openAndProvider(): Unit = withSelector { sel =>
    assertTrue(sel.isOpen())
    assertSame(SelectorProvider.provider(), sel.provider())
    val other = SelectorProvider.provider().openSelector()
    try {
      assertTrue(other.isOpen())
      assertNotSame(sel, other)
    } finally other.close()
  }

  @Test def emptySelectorSelectsNothing(): Unit = withSelector { sel =>
    assertEquals(0, sel.selectNow())
    assertTrue(sel.keys().isEmpty())
    assertTrue(sel.selectedKeys().isEmpty())
    val start = System.nanoTime()
    assertEquals(0, sel.select(50))
    val tookMs = (System.nanoTime() - start) / 1000000
    assertTrue(s"select(50) returned after $tookMs ms", tookMs >= 40)
  }

  @Test def negativeTimeoutThrows(): Unit = withSelector { sel =>
    assertThrows(classOf[IllegalArgumentException], sel.select(-1L))
    assertThrows(
      classOf[IllegalArgumentException],
      sel.select(consumer(_ => ()), -1L)
    )
  }

  @Test def keySetsAreNotDirectlyModifiable(): Unit = withServer { server =>
    withSelector { sel =>
      server.configureBlocking(false)
      val key = server.register(sel, SelectionKey.OP_ACCEPT)
      assertTrue(sel.keys().contains(key))
      assertThrows(classOf[UnsupportedOperationException], sel.keys().add(key))
      assertThrows(
        classOf[UnsupportedOperationException],
        sel.keys().remove(key)
      )
      assertThrows(
        classOf[UnsupportedOperationException],
        sel.selectedKeys().add(key)
      )
    }
  }

  @Test def wakeupBeforeSelectMakesItReturnAtOnce(): Unit = withSelector {
    sel =>
      sel.wakeup()
      sel.wakeup() // collapses with the first
      val start = System.nanoTime()
      assertEquals(0, sel.select())
      assertTrue((System.nanoTime() - start) / 1000000 < Bound / 2)
      // Consumed: the next timed select waits for its timeout.
      val again = System.nanoTime()
      assertEquals(0, sel.select(50))
      assertTrue((System.nanoTime() - again) / 1000000 >= 40)
  }

  @Test def selectNowClearsAPendingWakeup(): Unit = withSelector { sel =>
    sel.wakeup()
    assertEquals(0, sel.selectNow())
    val start = System.nanoTime()
    assertEquals(0, sel.select(50))
    assertTrue((System.nanoTime() - start) / 1000000 >= 40)
  }

  @Test def wakeupReleasesBlockedSelect(): Unit = withSelector { sel =>
    inThread {
      blockedThenReleased(sel.select())(_ => sel.wakeup())
      blockedThenReleased(sel.select(Bound))(_ => sel.wakeup())
      blockedThenReleased {
        sel.select(consumer(_ => ()))
        ()
      }(_ => sel.wakeup())
    }
  }

  @Test def interruptReleasesBlockedSelectAndKeepsStatus(): Unit =
    withSelector { sel =>
      inThread {
        val b = blockedThenReleased(sel.select())(_.interrupt())
        assertTrue("interrupt status kept", b.interruptedAtEnd)
        assertTrue("selector stays open", sel.isOpen())
      }
    }

  @Test def selectWithInterruptStatusSetReturnsAtOnce(): Unit = withSelector {
    sel =>
      inThread {
        Thread.currentThread().interrupt()
        val start = System.nanoTime()
        sel.select()
        assertTrue((System.nanoTime() - start) / 1000000 < Bound / 2)
        assertTrue(Thread.interrupted())
      }
  }

  @Test def closeReleasesBlockedSelect(): Unit = {
    val sel = Selector.open()
    inThread {
      val b = new Blocked("select")(sel.select())
      Thread.sleep(SettleMillis)
      sel.close()
      b.awaitDone()
      // Either it returned normally or saw the close.
      if (b.failure != null)
        assertTrue(b.failure.isInstanceOf[ClosedSelectorException])
    }
    assertFalse(sel.isOpen())
  }

  @Test def closedSelectorThrows(): Unit = {
    val sel = Selector.open()
    sel.close()
    assertFalse(sel.isOpen())
    sel.close() // no effect
    sel.wakeup() // allowed
    assertThrows(classOf[ClosedSelectorException], sel.keys())
    assertThrows(classOf[ClosedSelectorException], sel.selectedKeys())
    assertThrows(classOf[ClosedSelectorException], sel.select())
    assertThrows(classOf[ClosedSelectorException], sel.select(10))
    assertThrows(classOf[ClosedSelectorException], sel.selectNow())
    assertThrows(
      classOf[ClosedSelectorException],
      sel.selectNow(consumer(_ => ()))
    )
    assertThrows(
      classOf[ClosedSelectorException],
      sel.select(consumer(_ => ()), 10)
    )
  }

  @Test def closeInvalidatesKeysAndDeregistersChannels(): Unit =
    withPair { (a, b) =>
      val sel = Selector.open()
      a.configureBlocking(false)
      val key = a.register(sel, SelectionKey.OP_READ)
      assertTrue(a.isRegistered())
      sel.close()
      assertFalse(key.isValid())
      assertFalse(a.isRegistered())
      assertNull(a.keyFor(sel))
      assertTrue("the channel stays open", a.isOpen())
      a.configureBlocking(true) // no longer registered
    }

  @Test def actionClosingSelectorThrowsAfterwards(): Unit = withPair { (a, b) =>
    val sel = Selector.open()
    a.configureBlocking(false)
    a.register(sel, SelectionKey.OP_WRITE)
    val calls = new AtomicInteger()
    assertThrows(
      classOf[ClosedSelectorException],
      sel.select(
        consumer { _ => calls.incrementAndGet(); sel.close() },
        Bound
      )
    )
    assertEquals(1, calls.get())
    assertFalse(sel.isOpen())
  }

  @Test def actionExceptionIsRelayed(): Unit = withPair { (a, b) =>
    withSelector { sel =>
      a.configureBlocking(false)
      a.register(sel, SelectionKey.OP_WRITE)
      assertThrows(
        classOf[IllegalStateException],
        sel.selectNow(consumer(_ => throw new IllegalStateException()))
      )
    }
  }

  @Test def actionCannotStartANestedSelection(): Unit = withPair { (a, b) =>
    withSelector { sel =>
      a.configureBlocking(false)
      a.register(sel, SelectionKey.OP_WRITE)
      val calls = new AtomicInteger()
      assertEquals(
        1,
        sel.selectNow(consumer { _ =>
          calls.incrementAndGet()
          assertThrows(classOf[IllegalStateException], sel.selectNow())
        })
      )
      assertEquals(1, calls.get())
    }
  }
}
