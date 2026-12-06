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
    try assertEquals(1, Native.callInCatchAllFrame(awaitCollection))
    finally {
      done = true
      collector.join()
    }
    assertTrue("no collection inside the catch-all frame", collected)
  }
}

object SafepointInCatchAllFrameTest {
  private val collections = new AtomicInteger
  @volatile private var collected = false

  // A whole collection runs while this thread is inside the frame.
  private val awaitCollection = CFuncPtr0.fromScalaFunction[Unit] { () =>
    val target = collections.get() + 2
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
    while (collections.get() < target && System.nanoTime() < deadline)
      Integer.valueOf(collections.get()).hashCode
    collected = collections.get() >= target
  }

  @extern private object Native {
    @name("scalanative_test_call_in_catch_all_frame")
    def callInCatchAllFrame(fn: CFuncPtr0[Unit]): CInt = extern
  }
}
