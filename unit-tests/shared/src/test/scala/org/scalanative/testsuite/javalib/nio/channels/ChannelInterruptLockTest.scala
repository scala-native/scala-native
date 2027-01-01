package org.scalanative.testsuite.javalib.nio.channels

import java.net.{InetAddress, InetSocketAddress, StandardSocketOptions}
import java.nio.channels._
import java.util.concurrent.atomic.AtomicBoolean

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper._

/* Interrupting a thread that waits for a lock the channel's close also takes:
 * the close runs on the interrupting thread and must not deadlock with the
 * interrupted thread once that one gets the lock.
 */
class ChannelInterruptLockTest {
  import NetChannelTestUtils._

  private val lo = InetAddress.getByName("127.0.0.1")

  @Test def interruptWhileWaitingForStateLock(): Unit = {
    assumeMultithreadingIsEnabled()
    val peer = DatagramChannel.open()
    try {
      peer.bind(new InetSocketAddress(lo, 0))
      val target = peer.getLocalAddress()
      val deadline = System.nanoTime() + 2000000000L
      var round = 0
      while (System.nanoTime() < deadline) {
        round += 1
        val ch = DatagramChannel.open()
        ch.bind(new InetSocketAddress(lo, 0))
        val stop = new AtomicBoolean(false)
        // Keeps stateLock contended, so connect queues for it.
        val hammers = (1 to 4).map { i =>
          daemon(s"hammer-$i") {
            val size = Integer.valueOf(65536)
            try
              while (!stop.get())
                ch.setOption(StandardSocketOptions.SO_SNDBUF, size)
            catch { case _: ClosedChannelException => () }
          }
        }
        val victim = daemon("victim") {
          // The JDK keeps the channel open: connect does not block there.
          try
            while (!Thread.currentThread().isInterrupted()) {
              ch.connect(target)
              ch.disconnect()
            }
          catch { case _: ClosedChannelException => () }
        }
        Thread.sleep(1 + round % 3)
        // The close runs on the interrupting thread.
        val interrupter = daemon("interrupter")(victim.interrupt())
        interrupter.join(Bound)
        victim.join(Bound)
        stop.set(true)
        hammers.foreach(_.join(Bound))
        val hung = interrupter.isAlive() || victim.isAlive()
        assertFalse(s"deadlock in round $round", hung)
        ch.close() // would wait for the deadlocked threads
      }
    } finally peer.close()
  }
}
