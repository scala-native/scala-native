package org.scalanative.testsuite.javalib.nio.channels

import java.nio.ByteBuffer
import java.nio.channels.SelectionKey._
import java.nio.channels._
import java.util.concurrent.atomic.AtomicInteger

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.utils.Platform

/* Selection results and readiness mapping. */
class SelectorReadinessTest {
  import NetChannelTestUtils._

  @Test def acceptReadiness(): Unit = withServer { server =>
    withSelector { sel =>
      server.configureBlocking(false)
      val key = server.register(sel, OP_ACCEPT)
      assertEquals(0, sel.selectNow())
      val client = SocketChannel.open(serverAddress(server))
      try {
        awaitReady(sel, key, OP_ACCEPT)
        assertTrue(key.isAcceptable())
        assertEquals(OP_ACCEPT, key.readyOps())
        val accepted = server.accept()
        assertNotNull(accepted)
        accepted.close()
      } finally client.close()
    }
  }

  @Test def readReadinessAndEof(): Unit = withNonBlockingPair { (a, b) =>
    withSelector { sel =>
      val key = b.register(sel, OP_READ)
      assertEquals(0, sel.selectNow())
      a.configureBlocking(true)
      a.write(bytes("ping"))
      awaitReady(sel, key, OP_READ)
      assertTrue(key.isReadable())
      assertFalse(key.isWritable())
      val buf = ByteBuffer.allocate(16)
      assertEquals(4, b.read(buf))
      sel.selectedKeys().clear()
      assertEquals(0, sel.selectNow())

      a.shutdownOutput()
      awaitReady(sel, key, OP_READ)
      assertEquals(-1, b.read(buf))
    }
  }

  @Test def writeReadinessOnConnectedChannel(): Unit = withNonBlockingPair {
    (a, _) =>
      withSelector { sel =>
        val key = a.register(sel, OP_READ | OP_WRITE)
        assertEquals(1, sel.select(Bound))
        assertEquals(OP_WRITE, key.readyOps())
        assertTrue(key.isWritable())
      }
  }

  @Test def peerHalfCloseIsNotWriteReadiness(): Unit = withNonBlockingPair {
    (a, b) =>
      withSelector { sel =>
        val key = a.register(sel, OP_WRITE)
        val chunk = ByteBuffer.allocate(64 * 1024)
        def fill(): Unit = {
          var written = 0L
          while ({
            chunk.clear()
            val n = a.write(chunk)
            written += n
            n > 0
          }) ()
          assertTrue("reported writable, but wrote nothing", written > 0)
          sel.selectedKeys().clear()
        }

        while (sel.select(SettleMillis) > 0) fill()
        key.interestOps(OP_READ | OP_WRITE)
        b.shutdownOutput()
        awaitReady(sel, key, OP_READ)
        // The kernel may still free some send space; that is real readiness.
        while (key.isWritable()) {
          fill()
          assertEquals(1, sel.select(Bound))
        }
        assertEquals(OP_READ, key.readyOps())
      }
  }

  @Test def connectReadiness(): Unit = withServer { server =>
    withSelector { sel =>
      val ch = SocketChannel.open()
      try {
        ch.configureBlocking(false)
        if (!ch.connect(serverAddress(server))) {
          val key = ch.register(sel, OP_CONNECT)
          awaitReady(sel, key, OP_CONNECT)
          assertTrue(key.isConnectable())
          assertTrue(ch.finishConnect())
          // Connected: switch to write interest.
          key.interestOps(OP_WRITE)
          sel.selectedKeys().clear()
          awaitReady(sel, key, OP_WRITE)
          assertEquals(OP_WRITE, key.readyOps())
        }
        assertTrue(ch.isConnected())
      } finally ch.close()
    }
  }

  @Test def connectFailureIsReportedAsConnectable(): Unit =
    withRefusedAddress { addr =>
      withSelector { sel =>
        val ch = SocketChannel.open()
        // Whether `connect` was refused; a pending one is still false.
        def refused(connect: => Unit): Boolean =
          try { connect; false }
          catch { case _: java.io.IOException => true }
        try {
          ch.configureBlocking(false)
          refused(ch.connect(addr)) || ch.isConnectionPending() && {
            val key = ch.register(sel, OP_CONNECT)
            awaitReady(sel, key, OP_CONNECT)
            refused {
              assertTrue("connectable, but pending", ch.finishConnect())
            }
          }
        } finally ch.close()
      }
    }

  @Test def emptyInterestSetIsNeverSelected(): Unit = withNonBlockingPair {
    (a, _) =>
      withSelector { sel =>
        val key = a.register(sel, 0)
        assertEquals(0, sel.select(50))
        assertTrue(sel.selectedKeys().isEmpty())
        key.interestOps(OP_WRITE)
        assertEquals(1, sel.select(Bound))
      }
  }

  @Test def selectCountsOnlyNewReadiness(): Unit = withNonBlockingPair {
    (a, b) =>
      withSelector { sel =>
        val key = a.register(sel, OP_WRITE)
        assertEquals(1, sel.selectNow())
        // Still in the selected set with the same ready set: not counted.
        assertEquals(0, sel.selectNow())
        assertEquals(OP_WRITE, key.readyOps())

        // A new operation is OR-ed in and counted.
        key.interestOps(OP_READ | OP_WRITE)
        b.configureBlocking(true)
        b.write(bytes("x"))
        val deadline = System.currentTimeMillis() + Bound
        var n = 0
        while (n == 0 && System.currentTimeMillis() < deadline)
          n = sel.select(Bound)
        assertEquals(1, n)
        assertEquals(OP_READ | OP_WRITE, key.readyOps())

        // Removed from the selected set: the ready set is replaced.
        sel.selectedKeys().clear()
        key.interestOps(OP_WRITE)
        assertEquals(1, sel.selectNow())
        assertEquals(OP_WRITE, key.readyOps())
      }
  }

  @Test def consumerFormsDoNotTouchSelectedKeys(): Unit = withNonBlockingPair {
    (a, b) =>
      withSelector { sel =>
        val ka = a.register(sel, OP_WRITE)
        val kb = b.register(sel, OP_WRITE)
        val seen = new java.util.HashSet[SelectionKey]()
        val n = sel.selectNow(consumer { k =>
          assertTrue(seen.add(k))
          assertEquals(OP_WRITE, k.readyOps())
        })
        assertEquals(2, n)
        assertTrue(seen.contains(ka) && seen.contains(kb))
        assertTrue(sel.selectedKeys().isEmpty())

        assertEquals(2, sel.select(consumer(_ => ()), Bound))
        assertEquals(2, sel.select(consumer(_ => ())))
        assertTrue(sel.selectedKeys().isEmpty())
      }
  }

  @Test def consumerDiscardsPreviousReadiness(): Unit = withNonBlockingPair {
    (a, b) =>
      withSelector { sel =>
        val key = a.register(sel, OP_READ | OP_WRITE)
        b.configureBlocking(true)
        b.write(bytes("x"))
        awaitReady(sel, key, OP_READ | OP_WRITE)
        // Drain the byte: only write readiness is left.
        assertEquals(1, a.read(ByteBuffer.allocate(4)))
        val ops = new AtomicInteger(-1)
        assertEquals(1, sel.selectNow(consumer(k => ops.set(k.readyOps()))))
        assertEquals(OP_WRITE, ops.get())
      }
  }

  @Test def registerWhileSelectIsBlockedDoesNotDeadlock(): Unit =
    withNonBlockingPair { (a, _) =>
      withSelector { sel =>
        inThread {
          val b = new Blocked("select")(sel.select())
          Thread.sleep(SettleMillis)
          // Must return even though another thread is in select().
          val key = a.register(sel, OP_WRITE)
          key.interestOps(OP_WRITE)
          key.interestOpsOr(OP_READ)
          sel.wakeup()
          b.assertSucceeded()
          // The new registration is seen by the next selection.
          sel.select(Bound)
          assertTrue(sel.selectedKeys().contains(key))
        }
      }
    }

  @Test def cancelWhileSelectIsBlockedDoesNotDeadlock(): Unit =
    withNonBlockingPair { (a, _) =>
      withSelector { sel =>
        val key = a.register(sel, OP_READ)
        inThread {
          val b = new Blocked("select")(sel.select())
          Thread.sleep(SettleMillis)
          key.cancel()
          a.close()
          sel.wakeup()
          b.assertSucceeded()
          sel.selectNow()
          assertFalse(sel.keys().contains(key))
        }
      }
    }

  @Test def descriptorReuseAfterCloseWithoutSelection(): Unit = withServer {
    server =>
      withSelector { sel =>
        // Close registered channels without selecting, then register new
        // ones that may reuse their descriptor numbers.
        var round = 0
        while (round < 20) {
          val (c, s) = connectedPair(server)
          c.configureBlocking(false)
          s.configureBlocking(false)
          val kc = c.register(sel, OP_WRITE)
          val ks = s.register(sel, OP_READ)
          if (round % 2 != 0) {
            assertTrue(sel.select(Bound) >= 1)
            assertTrue(kc.isWritable())
            sel.selectedKeys().clear()
          }
          c.close()
          s.close()
          assertFalse(kc.isValid())
          assertFalse(ks.isValid())
          round += 1
        }
        sel.selectNow()
        assertTrue(sel.keys().isEmpty())
      }
  }

  @Test def manyChannelsReportedTogether(): Unit = withServer { server =>
    withSelector { sel =>
      val n = 100
      val pairs = (0 until n).map(_ => connectedPair(server))
      try {
        val keys = pairs.map {
          case (c, _) =>
            c.configureBlocking(false)
            c.register(sel, OP_WRITE)
        }
        var total = sel.selectNow()
        val deadline = System.currentTimeMillis() + Bound
        while (sel.selectedKeys().size() < n &&
            System.currentTimeMillis() < deadline)
          total += sel.select(Bound)
        assertEquals(n, sel.selectedKeys().size())
        assertEquals(n, total)
        keys.foreach(k => assertTrue(k.isWritable()))
      } finally pairs.foreach { case (c, s) => c.close(); s.close() }
    }
  }

  /** The JDK returns 0 at once in these cases, so only Native checks them. */
  private def assertNativeSelectWaits(sel: Selector): Unit = {
    assumeFalse("JDK returns early", Platform.executingInJVM)
    assertSelectWaits(sel, 200)
  }

  @Test def connectInterestOfConnectedChannelDoesNotWakeSelect(): Unit =
    withNonBlockingPair { (a, b) =>
      withSelector { sel =>
        a.register(sel, OP_READ | OP_CONNECT)
        assertNativeSelectWaits(sel)
      }
    }

  @Test def readInterestOfFailedPendingConnectDoesNotWakeSelect(): Unit =
    withRefusedAddress { addr =>
      withSelector { sel =>
        val ch = SocketChannel.open()
        try {
          ch.configureBlocking(false)
          val connected =
            try ch.connect(addr)
            catch {
              case e: java.io.IOException =>
                assumeNoException("connect was refused at once", e)
                false
            }
          if (connected) false
          else {
            ch.register(sel, OP_READ)
            Thread.sleep(SettleMillis) // lets the refusal arrive
            assertNativeSelectWaits(sel)
            true
          }
        } finally ch.close()
      }
    }

  @Test def connectInterestStopsWakingSelectOnceConnected(): Unit =
    withServer { server =>
      withSelector { sel =>
        val ch = SocketChannel.open()
        try {
          ch.configureBlocking(false)
          ch.connect(server.getLocalAddress())
          val key = ch.register(sel, OP_READ | OP_CONNECT)
          if (ch.isConnectionPending()) awaitReady(sel, key, OP_CONNECT)
          assertTrue(ch.finishConnect())
          sel.selectedKeys().clear()
          val peer = server.accept()
          try assertNativeSelectWaits(sel)
          finally if (peer != null) peer.close()
        } finally ch.close()
      }
    }
}
