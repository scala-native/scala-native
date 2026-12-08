package org.scalanative.testsuite.javalib.nio.channels

import java.nio.channels._
import java.nio.channels.spi._
import java.util.concurrent.atomic.AtomicInteger

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

/* K8: the spi abstract classes work for user subclasses. */
object SelectorSpiTest {

  final class TestKey(ch: SelectableChannel, sel: Selector)
      extends AbstractSelectionKey {
    @volatile var interest = 0
    def channel(): SelectableChannel = ch
    def selector(): Selector = sel
    def interestOps(): Int = {
      if (!isValid()) throw new CancelledKeyException()
      interest
    }
    def interestOps(ops: Int): SelectionKey = {
      if (!isValid()) throw new CancelledKeyException()
      if ((ops & ~ch.validOps()) != 0) throw new IllegalArgumentException()
      interest = ops
      this
    }
    def readyOps(): Int = {
      if (!isValid()) throw new CancelledKeyException()
      0
    }
  }

  final class TestSelector(p: SelectorProvider) extends AbstractSelector(p) {
    val keySet = new java.util.HashSet[SelectionKey]()
    val selected = new java.util.HashSet[SelectionKey]()
    val wakeups = new AtomicInteger()
    val closes = new AtomicInteger()

    protected def register(
        ch: AbstractSelectableChannel,
        ops: Int,
        att: Object
    ): SelectionKey = {
      val k = new TestKey(ch, this)
      k.interestOps(ops)
      k.attach(att)
      keySet.add(k)
      k
    }

    protected def implCloseSelector(): Unit = {
      closes.incrementAndGet()
      wakeup()
      val it = keySet.iterator()
      while (it.hasNext()) deregister(it.next().asInstanceOf[TestKey])
      keySet.clear()
    }

    def keys(): java.util.Set[SelectionKey] = keySet
    def selectedKeys(): java.util.Set[SelectionKey] = selected

    /** Deregisters cancelled keys, like step (1) of a selection. */
    def flushCancelled(): Int = {
      val cancelled = cancelledKeys()
      cancelled.synchronized {
        val n = cancelled.size()
        val it = cancelled.iterator()
        while (it.hasNext()) {
          val k = it.next()
          keySet.remove(k)
          deregister(k.asInstanceOf[AbstractSelectionKey])
        }
        cancelled.clear()
        n
      }
    }

    def selectNow(): Int = flushCancelled()
    def select(timeout: Long): Int = {
      if (timeout < 0) throw new IllegalArgumentException()
      // Blocks until woken up or interrupted; begin() turns an interrupt
      // into wakeup().
      // Spins rather than sleeps: sleep would clear the interrupt status.
      val start = wakeups.get()
      begin()
      try {
        val deadline = System.currentTimeMillis() + 20000
        while (wakeups.get() == start && System.currentTimeMillis() < deadline)
          Thread.`yield`()
      } finally end()
      flushCancelled()
    }
    def select(): Int = select(0L)
    def wakeup(): Selector = { wakeups.incrementAndGet(); this }
  }

  final class TestChannel(p: SelectorProvider)
      extends AbstractSelectableChannel(p) {
    val closes = new AtomicInteger()
    val modeChanges = new java.util.ArrayList[java.lang.Boolean]()
    def validOps(): Int = SelectionKey.OP_READ | SelectionKey.OP_WRITE
    protected def implCloseSelectableChannel(): Unit = closes.incrementAndGet()
    protected def implConfigureBlocking(block: Boolean): Unit =
      modeChanges.add(block)
  }
}

class SelectorSpiTest {
  import NetChannelTestUtils._
  import SelectorSpiTest._

  def provider: SelectorProvider = SelectorProvider.provider()

  @Test def userChannelLifecycle(): Unit = {
    val ch = new TestChannel(provider)
    assertSame(provider, ch.provider())
    assertTrue(ch.isOpen())
    assertTrue(ch.isBlocking())
    assertFalse(ch.isRegistered())
    assertNotNull(ch.blockingLock())

    ch.configureBlocking(true) // same mode: implConfigureBlocking not called
    assertTrue(ch.modeChanges.isEmpty())
    ch.configureBlocking(false)
    ch.configureBlocking(false)
    ch.configureBlocking(true)
    assertEquals(2, ch.modeChanges.size())
    assertEquals(java.lang.Boolean.FALSE, ch.modeChanges.get(0))
    assertEquals(java.lang.Boolean.TRUE, ch.modeChanges.get(1))

    ch.close()
    ch.close()
    assertEquals(1, ch.closes.get())
    assertFalse(ch.isOpen())
    assertThrows(classOf[ClosedChannelException], ch.configureBlocking(false))
  }

  @Test def userChannelWithUserSelector(): Unit = {
    val sel = new TestSelector(provider)
    val ch = new TestChannel(provider)
    assertThrows(
      classOf[IllegalBlockingModeException],
      ch.register(sel, SelectionKey.OP_READ)
    )
    ch.configureBlocking(false)
    assertThrows(classOf[IllegalArgumentException], ch.register(sel, 1 << 7))

    val att = new Object
    val key = ch.register(sel, SelectionKey.OP_READ, att)
    assertTrue(key.isInstanceOf[TestKey])
    assertTrue(ch.isRegistered())
    assertSame(key, ch.keyFor(sel))
    assertSame(att, key.attachment())
    assertSame(key, ch.register(sel, SelectionKey.OP_WRITE, att))
    assertEquals(SelectionKey.OP_WRITE, key.interestOps())
    assertSame(att, key.attachment())
    assertEquals(1, sel.keySet.size())
    assertThrows(
      classOf[IllegalBlockingModeException],
      ch.configureBlocking(true)
    )

    key.cancel()
    assertFalse(key.isValid())
    assertThrows(classOf[CancelledKeyException], key.interestOps())
    assertThrows(
      classOf[CancelledKeyException],
      ch.register(sel, SelectionKey.OP_READ)
    )
    assertEquals(1, sel.flushCancelled())
    assertFalse(ch.isRegistered())
    assertNull(ch.keyFor(sel))

    // Closing the channel cancels its keys.
    val k2 = ch.register(sel, SelectionKey.OP_READ)
    ch.close()
    assertFalse(k2.isValid())
    assertEquals(1, sel.flushCancelled())
    assertFalse(ch.isRegistered())

    sel.close()
    sel.close()
    assertEquals(1, sel.closes.get())
    assertFalse(sel.isOpen())
  }

  @Test def userSelectorCloseDeregisters(): Unit = {
    val sel = new TestSelector(provider)
    val ch = new TestChannel(provider)
    ch.configureBlocking(false)
    val key = ch.register(sel, SelectionKey.OP_READ)
    sel.close()
    assertFalse(ch.isRegistered())
    assertNull(ch.keyFor(sel))
    // Whether a closed selector refuses registrations is up to its own
    // register method (the default selector's is tested elsewhere).
    assertNotNull(key)
  }

  @Test def interruptInBeginWakesUserSelector(): Unit = {
    val sel = new TestSelector(provider)
    try {
      inThread {
        val b = new Blocked("user-select")(sel.select())
        Thread.sleep(SettleMillis)
        b.thread.interrupt()
        b.awaitDone()
        if (b.failure != null) throw b.failure
        assertTrue(sel.wakeups.get() >= 1)
        assertTrue("interrupt status kept", b.interruptedAtEnd)
      }
    } finally sel.close()
  }

  @Test def userChannelWithDefaultSelectorThrows(): Unit = {
    assumeChannelsSupported("selector")
    val sel = Selector.open()
    val ch = new TestChannel(provider)
    try {
      ch.configureBlocking(false)
      assertThrows(
        classOf[IllegalSelectorException],
        ch.register(sel, SelectionKey.OP_READ)
      )
      assertFalse(ch.isRegistered())
    } finally { ch.close(); sel.close() }
  }

  @Test def defaultChannelWithUserSelector(): Unit = withPair { (a, _) =>
    val sel = new TestSelector(provider)
    try {
      a.configureBlocking(false)
      val key = a.register(sel, SelectionKey.OP_READ)
      assertTrue(key.isInstanceOf[TestKey])
      assertTrue(a.isRegistered())
      key.cancel()
      sel.flushCancelled()
      assertFalse(a.isRegistered())
    } finally sel.close()
  }

  @Test def providerFactories(): Unit = {
    assumeChannelsSupported("selector")
    val sel = provider.openSelector()
    try assertSame(provider, sel.provider())
    finally sel.close()
    // inheritedChannel: null when not launched with an inherited channel.
    assertNull(provider.inheritedChannel())
  }
}
