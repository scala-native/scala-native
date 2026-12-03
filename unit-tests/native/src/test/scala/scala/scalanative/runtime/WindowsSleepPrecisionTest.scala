package scala.scalanative.runtime

import java.util.concurrent.locks.LockSupport

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{BeforeClass, Test}

import scala.scalanative.junit.utils.AssumesHelper
import scala.scalanative.meta.LinktimeInfo

object WindowsSleepPrecisionTest {
  @BeforeClass def onlyOnWindows(): Unit =
    assumeTrue(LinktimeInfo.isWindows)
}

// Issue #2850: timed waits used to round up to the ~15.6 ms system tick
class WindowsSleepPrecisionTest {
  private final val Samples = 21
  // Half the default 15.6 ms tick
  private final val MaxMedianNanos = 8000000L

  private def assertPrecise(name: String, minimumNanos: Long)(
      wait: => Unit
  ): Unit = {
    val samples = scala.Array.fill(Samples) {
      val start = System.nanoTime()
      wait
      val elapsed = System.nanoTime() - start
      assertTrue(
        s"$name: woke up after $elapsed ns, expected at least $minimumNanos ns",
        elapsed >= minimumNanos
      )
      elapsed
    }
    java.util.Arrays.sort(samples)
    val median = samples(Samples / 2)
    assertTrue(
      s"$name: median $median ns exceeds $MaxMedianNanos ns",
      median <= MaxMedianNanos
    )
  }

  @Test def sleepMillis(): Unit =
    assertPrecise("sleep(1)", 1000000L)(Thread.sleep(1))

  @Test def sleepNanos(): Unit =
    assertPrecise("sleep(0, 500000)", 500000L)(Thread.sleep(0, 500000))

  // Spurious wake-ups are allowed, no lower bound
  @Test def parkNanos(): Unit = {
    AssumesHelper.assumeMultithreadingIsEnabled()
    assertPrecise("parkNanos(1 ms)", 0L)(LockSupport.parkNanos(1000000L))
  }

  @Test def objectWait(): Unit = {
    AssumesHelper.assumeMultithreadingIsEnabled()
    val lock = new Object
    assertPrecise("wait(1)", 0L)(lock.synchronized(lock.wait(1)))
  }

  @Test def interruptWakesTimedSleep(): Unit = {
    AssumesHelper.assumeMultithreadingIsEnabled()
    val sleeper = new Thread(() =>
      try {
        Thread.sleep(60000)
        fail("not interrupted")
      } catch { case _: InterruptedException => () }
    )
    sleeper.start()
    while (sleeper.getState() != Thread.State.TIMED_WAITING) Thread.`yield`()
    sleeper.interrupt()
    sleeper.join(10000)
    assertFalse("sleeper still alive", sleeper.isAlive())
  }
}
