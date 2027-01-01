package org.scalanative.testsuite.javalib.lang

import java.time.Duration
import java.util.concurrent.{CountDownLatch, TimeUnit}

import org.junit.Assert._
import org.junit.Assume.assumeTrue
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

import scala.scalanative.meta.LinktimeInfo.isMultithreadingEnabled

class ThreadTestExtOnJDK19 {

  @Test def sleepDurationShorterThanSecond(): Unit = {
    val nanos = 200000000L
    val start = System.nanoTime()
    Thread.sleep(Duration.ofSeconds(0, nanos))
    val elapsed = System.nanoTime() - start
    assertTrue(s"Slept for $elapsed ns", elapsed >= nanos)
  }

  @Test def sleepNegativeDurationIsNoOp(): Unit = {
    Thread.sleep(Duration.ofSeconds(0, -1))
    Thread.sleep(Duration.ofSeconds(-1))
    Thread.sleep(Duration.ofSeconds(Long.MinValue))
  }

  @Test def sleepDurationThrowsWhenInterrupted(): Unit = {
    Thread.currentThread().interrupt()
    assertThrows(
      classOf[InterruptedException],
      Thread.sleep(Duration.ofSeconds(10, 200000000L))
    )
    assertFalse(Thread.interrupted())
  }

  @Test def sleepHugeDurationDoesNotOverflow(): Unit = {
    assumeTrue("requires multithreading", isMultithreadingEnabled)
    // The second one overflows to 384 ms when multiplied by 1000
    Seq(
      Duration.ofSeconds(Long.MaxValue, 999999999L),
      Duration.ofSeconds(18446744073709552L)
    ).foreach { duration =>
      val interrupted = new CountDownLatch(1)
      val thread = new Thread(() =>
        try Thread.sleep(duration)
        catch { case _: InterruptedException => interrupted.countDown() }
      )
      thread.setDaemon(true)
      thread.start()
      thread.join(500)
      assertTrue(s"sleep($duration) returned early", thread.isAlive())
      thread.interrupt()
      assertTrue("not interrupted", interrupted.await(10, TimeUnit.SECONDS))
      thread.join()
    }
  }
}
