package org.scalanative.testsuite.javalib.nio.channels

import java.nio.channels.SelectionKey._
import java.nio.channels._

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform

/* K2, K5, K6: registration and SelectionKey. */
class SelectionKeyTest {
  import NetChannelTestUtils._

  def withSelector[T](body: Selector => T): T = {
    val sel = Selector.open()
    try body(sel)
    finally sel.close()
  }

  def withNonBlockingPair[T](body: (SocketChannel, SocketChannel) => T): T =
    withPair { (a, b) =>
      a.configureBlocking(false)
      b.configureBlocking(false)
      body(a, b)
    }

  @Test def validOps(): Unit = withPair { (a, _) =>
    assertEquals(OP_READ | OP_WRITE | OP_CONNECT, a.validOps())
    withServer(server => assertEquals(OP_ACCEPT, server.validOps()))
  }

  @Test def registerBlockingChannelThrows(): Unit = withPair { (a, _) =>
    withSelector { sel =>
      assertThrows(
        classOf[IllegalBlockingModeException],
        a.register(sel, OP_READ)
      )
      assertFalse(a.isRegistered())
    }
  }

  @Test def registerClosedChannelThrows(): Unit = withSelector { sel =>
    val ch = SocketChannel.open()
    ch.configureBlocking(false)
    ch.close()
    assertThrows(classOf[ClosedChannelException], ch.register(sel, OP_READ))
  }

  @Test def registerInvalidOpsThrows(): Unit = withNonBlockingPair { (a, _) =>
    withSelector { sel =>
      assertThrows(
        classOf[IllegalArgumentException],
        a.register(sel, OP_ACCEPT)
      )
      assertThrows(classOf[IllegalArgumentException], a.register(sel, 1 << 7))
    }
  }

  @Test def registerWithClosedSelectorThrows(): Unit = withNonBlockingPair {
    (a, _) =>
      val sel = Selector.open()
      sel.close()
      assertThrows(
        classOf[ClosedSelectorException],
        a.register(sel, OP_READ)
      )
  }

  @Test def newKeyState(): Unit = withNonBlockingPair { (a, _) =>
    withSelector { sel =>
      val att = new Object
      assertFalse(a.isRegistered())
      val key = a.register(sel, OP_READ, att)
      assertTrue(a.isRegistered())
      assertSame(key, a.keyFor(sel))
      assertSame(a, key.channel())
      assertSame(sel, key.selector())
      assertTrue(key.isValid())
      assertEquals(OP_READ, key.interestOps())
      assertEquals(0, key.readyOps())
      assertSame(att, key.attachment())
      assertTrue(sel.keys().contains(key))
      assertFalse(sel.selectedKeys().contains(key))
    }
  }

  @Test def reRegisterUpdatesTheSameKey(): Unit = withNonBlockingPair {
    (a, _) =>
      withSelector { sel =>
        val att1 = new Object
        val att2 = new Object
        val key = a.register(sel, OP_READ, att1)
        val again = a.register(sel, OP_WRITE, att1)
        assertSame(key, again)
        assertEquals(OP_WRITE, key.interestOps())
        assertSame(att1, key.attachment())
        // Like the JDK: re-registering replaces the attachment, even by null.
        a.register(sel, OP_WRITE)
        assertNull(key.attachment())
        a.register(sel, OP_READ | OP_WRITE, att2)
        assertEquals(OP_READ | OP_WRITE, key.interestOps())
        assertSame(att2, key.attachment())
        assertEquals(1, sel.keys().size())
      }
  }

  @Test def reRegisterCancelledKeyThrows(): Unit = withNonBlockingPair {
    (a, _) =>
      withSelector { sel =>
        val key = a.register(sel, OP_READ)
        key.cancel()
        // Still registered until the next selection.
        assertThrows(classOf[CancelledKeyException], a.register(sel, OP_READ))
        sel.selectNow()
        assertFalse(a.isRegistered())
        assertNull(a.keyFor(sel))
        assertFalse(sel.keys().contains(key))
        val fresh = a.register(sel, OP_READ)
        assertNotSame(key, fresh)
        assertTrue(fresh.isValid())
      }
  }

  @Test def registerWithSeveralSelectors(): Unit = withNonBlockingPair {
    (a, _) =>
      withSelector { s1 =>
        withSelector { s2 =>
          val k1 = a.register(s1, OP_READ)
          val k2 = a.register(s2, OP_WRITE)
          assertNotSame(k1, k2)
          assertSame(k1, a.keyFor(s1))
          assertSame(k2, a.keyFor(s2))
          k1.cancel()
          s1.selectNow()
          assertTrue("still registered with s2", a.isRegistered())
          assertEquals(1, s2.selectNow())
          assertTrue(k2.isWritable())
        }
      }
  }

  @Test def configureBlockingWhileRegisteredThrows(): Unit =
    withNonBlockingPair { (a, _) =>
      withSelector { sel =>
        val key = a.register(sel, OP_READ)
        assertThrows(
          classOf[IllegalBlockingModeException],
          a.configureBlocking(true)
        )
        a.configureBlocking(false) // same mode is fine
        key.cancel()
        assertTrue("registered until the next selection", a.isRegistered())
        sel.selectNow()
        a.configureBlocking(true)
        assertTrue(a.isBlocking())
      }
    }

  @Test def configureBlockingWithOnlyCancelledKeys(): Unit =
    withNonBlockingPair { (a, _) =>
      withSelector { sel =>
        a.register(sel, OP_READ).cancel()
        // Still registered, but no valid key is left: blocking is allowed.
        assertTrue(a.isRegistered())
        a.configureBlocking(true)
        assertTrue(a.isBlocking())
        sel.selectNow()
        assertFalse(a.isRegistered())
      }
    }

  @Test def cancelledKeyThrows(): Unit = withNonBlockingPair { (a, _) =>
    withSelector { sel =>
      val key = a.register(sel, OP_READ)
      key.cancel()
      key.cancel() // no effect
      assertFalse(key.isValid())
      assertThrows(classOf[CancelledKeyException], key.interestOps())
      assertThrows(classOf[CancelledKeyException], key.interestOps(OP_READ))
      assertThrows(classOf[CancelledKeyException], key.interestOpsOr(OP_READ))
      assertThrows(classOf[CancelledKeyException], key.interestOpsAnd(0))
      assertThrows(classOf[CancelledKeyException], key.readyOps())
      assertThrows(classOf[CancelledKeyException], key.isReadable())
      assertThrows(classOf[CancelledKeyException], key.isWritable())
      assertThrows(classOf[CancelledKeyException], key.isConnectable())
      assertThrows(classOf[CancelledKeyException], key.isAcceptable())
      // Still usable after cancel:
      assertSame(a, key.channel())
      assertSame(sel, key.selector())
      key.attach("x")
      assertEquals("x", key.attachment())
    }
  }

  @Test def interestOpsUpdates(): Unit = withNonBlockingPair { (a, _) =>
    withSelector { sel =>
      val key = a.register(sel, 0)
      assertEquals(0, key.interestOps())
      assertSame(key, key.interestOps(OP_READ))
      assertEquals(OP_READ, key.interestOps())
      assertThrows(
        classOf[IllegalArgumentException],
        key.interestOps(OP_ACCEPT)
      )
      assertEquals(OP_READ, key.interestOpsOr(OP_WRITE))
      assertEquals(OP_READ | OP_WRITE, key.interestOps())
      assertThrows(
        classOf[IllegalArgumentException],
        key.interestOpsOr(OP_ACCEPT)
      )
      // interestOpsAnd accepts any bits.
      assertEquals(OP_READ | OP_WRITE, key.interestOpsAnd(OP_WRITE | OP_ACCEPT))
      assertEquals(OP_WRITE, key.interestOps())
    }
  }

  @Test def attachReturnsPrevious(): Unit = withNonBlockingPair { (a, _) =>
    withSelector { sel =>
      val key = a.register(sel, OP_READ)
      assertNull(key.attach("one"))
      assertEquals("one", key.attach("two"))
      assertEquals("two", key.attach(null))
      assertNull(key.attachment())
    }
  }

  @Test def closingChannelCancelsKeys(): Unit = withNonBlockingPair { (a, b) =>
    withSelector { s1 =>
      withSelector { s2 =>
        val k1 = a.register(s1, OP_READ)
        val k2 = a.register(s2, OP_READ)
        a.close()
        assertFalse(k1.isValid())
        assertFalse(k2.isValid())
        assertTrue(s1.keys().contains(k1)) // until the next selection
        s1.selectNow()
        s2.selectNow()
        assertFalse(s1.keys().contains(k1))
        assertFalse(s2.keys().contains(k2))
        assertFalse(a.isRegistered())
      }
    }
  }

  @Test def peerSeesEofWhenRegisteredChannelCloses(): Unit =
    withNonBlockingPair { (a, b) =>
      withSelector { sel =>
        a.register(sel, OP_READ)
        a.close() // no selection afterwards
        b.configureBlocking(true)
        // In a bounded thread: a missing EOF would block the read.
        inThread(assertEquals(-1, b.read(java.nio.ByteBuffer.allocate(1))))
      }
    }

  @Test def keySetHoldsCancelledKeysUntilSelection(): Unit =
    withNonBlockingPair { (a, b) =>
      withSelector { sel =>
        val ka = a.register(sel, OP_WRITE)
        val kb = b.register(sel, OP_WRITE)
        assertEquals(2, sel.selectNow())
        assertTrue(sel.selectedKeys().contains(ka))
        ka.cancel()
        assertTrue(sel.keys().contains(ka))
        sel.selectNow()
        assertFalse(sel.keys().contains(ka))
        assertFalse(sel.selectedKeys().contains(ka))
        assertTrue(sel.keys().contains(kb))
      }
    }

  @Test def selectedKeysAllowRemoval(): Unit = withNonBlockingPair { (a, _) =>
    withSelector { sel =>
      val key = a.register(sel, OP_WRITE)
      assertEquals(1, sel.selectNow())
      val it = sel.selectedKeys().iterator()
      assertSame(key, it.next())
      it.remove()
      assertTrue(sel.selectedKeys().isEmpty())
      assertEquals(1, sel.selectNow())
      assertTrue(sel.selectedKeys().remove(key))
      assertEquals(1, sel.selectNow())
      sel.selectedKeys().clear()
      assertTrue(sel.selectedKeys().isEmpty())
    }
  }

  /* Our choice, not the javadoc's: an unconnected socket is not armed. The
   * JDK on Linux reports it as ready (the kernel says it is hung up).
   */
  @Test def unconnectedChannelIsNeverSelected(): Unit = withSelector { sel =>
    assumeTrue(
      "JDK on Linux selects unconnected sockets",
      Platform.executingInScalaNative
    )
    val ch = SocketChannel.open()
    try {
      ch.configureBlocking(false)
      ch.register(sel, OP_READ | OP_WRITE | OP_CONNECT)
      val start = System.nanoTime()
      assertEquals(0, sel.select(100))
      val tookMs = (System.nanoTime() - start) / 1000000
      assertTrue(s"select(100) returned after $tookMs ms", tookMs >= 90)
      assertTrue(sel.selectedKeys().isEmpty())
    } finally ch.close()
  }

  @Test def connectAfterRegistrationIsSelected(): Unit = withServer { server =>
    withSelector { sel =>
      val ch = SocketChannel.open()
      try {
        ch.configureBlocking(false)
        val key = ch.register(sel, OP_CONNECT)
        sel.selectNow() // registered before connect starts
        sel.selectedKeys().clear()
        if (!ch.connect(serverAddress(server))) {
          // Selected without a wakeup: the registration predates connect.
          val deadline = System.currentTimeMillis() + Bound
          while (!sel.selectedKeys().contains(key)) {
            assertTrue(
              "connect never selected",
              System.currentTimeMillis() < deadline
            )
            sel.select(Bound)
          }
          assertTrue(key.isConnectable())
          assertTrue(ch.finishConnect())
        }
        assertTrue(ch.isConnected())
      } finally ch.close()
    }
  }
}
