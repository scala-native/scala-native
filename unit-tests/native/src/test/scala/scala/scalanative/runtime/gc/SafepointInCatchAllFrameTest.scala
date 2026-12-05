package scala.scalanative.runtime.gc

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
    val collector = new Thread(() => while (!done) System.gc())
    collector.start()
    try assertEquals(1, Native.callInCatchAllFrame(allocate))
    finally {
      done = true
      collector.join()
    }
    assertEquals(499500L * 2000, sum)
  }
}

object SafepointInCatchAllFrameTest {
  @volatile private var sum = 0L

  private val allocate = CFuncPtr0.fromScalaFunction[Unit] { () =>
    var s = 0L
    var i = 0
    while (i < 2000) {
      var j = 0
      while (j < 1000) {
        s += Integer.valueOf(j).hashCode
        j += 1
      }
      i += 1
    }
    sum = s
  }

  @extern private object Native {
    @name("scalanative_test_call_in_catch_all_frame")
    def callInCatchAllFrame(fn: CFuncPtr0[Unit]): CInt = extern
  }
}
