package scala.scalanative.runtime.gc

import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper

// Threads that run out of memory during a concurrent sweep all help to sweep.
// None of them may be given a block another one has yet to sweep.
class ConcurrentSweepTest {
  private final val BudgetNanos = TimeUnit.SECONDS.toNanos(3)
  private final val JoinTimeoutMillis = TimeUnit.SECONDS.toMillis(60)

  private final class Node(val next: Node, val tag: Byte, val data: Array[Byte])

  private def check(list: Node): Unit = {
    var node = list
    while (node != null) {
      val data = node.data
      assertEquals(node.tag, data(0))
      assertEquals(node.tag, data(data.length / 2))
      assertEquals(node.tag, data(data.length - 1))
      node = node.next
    }
  }

  private def allocate(seed: Int): Unit = {
    var retained: Node = null
    var i = 0
    while (i < 2000) {
      if (i % 64 == 0) {
        check(retained)
        retained = null
      }
      // Some objects span blocks of more than one sweep batch
      val size = if (i % 100 == 0) 1 + i * 300 else 256 + (i & 255)
      val data = new Array[Byte](size)
      val tag = (seed + i).toByte
      data(0) = tag
      data(size / 2) = tag
      data(size - 1) = tag
      retained = new Node(retained, tag, data)
      i += 1
    }
    check(retained)
  }

  @Test def retainedObjectsSurviveLazySweeping(): Unit = {
    AssumesHelper.assumeMultithreadingIsEnabled()
    val failure = new AtomicReference[Throwable]()
    val deadline = System.nanoTime() + BudgetNanos
    // More threads than cores, so that some are descheduled while they sweep
    val count = 4 * Runtime.getRuntime().availableProcessors().min(8)
    val threads = Array.tabulate(count) { id =>
      val thread = new Thread(() => {
        var round = 0
        try
          while (System.nanoTime() < deadline && failure.get() == null) {
            allocate(id * 31 + round)
            round += 1
          }
        catch {
          case error: Throwable =>
            failure.compareAndSet(null, error)
            ()
        }
      })
      thread.setDaemon(true)
      thread
    }
    threads.foreach(_.start())
    threads.foreach { thread =>
      thread.join(JoinTimeoutMillis)
      assertFalse("a thread did not finish", thread.isAlive())
    }
    val error = failure.get()
    if (error != null) throw new AssertionError("corrupted object", error)
  }
}
