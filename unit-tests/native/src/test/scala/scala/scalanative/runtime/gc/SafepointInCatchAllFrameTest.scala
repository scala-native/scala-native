package scala.scalanative.runtime.gc

import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper
import scala.scalanative.unsafe._

class SafepointInCatchAllFrameTest {
  import SafepointInCatchAllFrameTest._

  // Native code that catches every exception, like a Windows __except
  // handler, must not swallow safepoint traps of code it calls.
  @Test def safepointsInCodeCalledByCatchAllFrame(): Unit = {
    AssumesHelper.assumeMultithreadingIsEnabled()
    @volatile var done = false
    val collector = new Thread(() =>
      while (!done) {
        System.gc()
        collections.incrementAndGet()
      }
    )
    collector.start()
    try assertEquals(1, Native.callInCatchAllFrame(allocate))
    finally {
      done = true
      collector.join()
    }
    assertTrue("no collection inside the catch-all frame", collected)
    assertEquals(10045L * rounds, sum)
  }
}

object SafepointInCatchAllFrameTest {
  private val Collections = 20
  private val collections = new AtomicInteger
  @volatile private var collected = false
  @volatile private var rounds = 0
  @volatile private var sum = 0L

  // The collector starves this thread, so the work is bounded by collections.
  private val allocate = CFuncPtr0.fromScalaFunction[Unit] { () =>
    val first = collections.get()
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
    var s = 0L
    var i = 0
    while (collections.get() - first < Collections &&
        System.nanoTime() < deadline) {
      var j = 0
      while (j < 10) {
        s += Integer.valueOf(1000 + j).hashCode // not cached
        j += 1
      }
      i += 1
    }
    // The first collection may have started outside this frame.
    collected = collections.get() - first >= 2
    rounds = i
    sum = s
  }

  @extern private object Native {
    @name("scalanative_test_call_in_catch_all_frame")
    def callInCatchAllFrame(fn: CFuncPtr0[Unit]): CInt = extern
  }
}
