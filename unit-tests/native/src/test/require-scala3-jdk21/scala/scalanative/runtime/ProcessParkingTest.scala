package scala.scalanative.runtime

import java.util.concurrent._
import java.util.concurrent.atomic.AtomicInteger

import scala.jdk.CollectionConverters._

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{BeforeClass, Test}

import org.scalanative.testsuite.javalib.lang.ProcessUtils.onPath

import scala.scalanative.junit.utils.AssumesHelper
import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.runtime.io.IOTestUtils.{eventually, raiseFdLimit}

/* Virtual threads blocked on a child's pipes, or waiting for it to exit,
 * park instead of holding carriers, so many of them leave the scheduler
 * responsive.
 */
object ProcessParkingTest {
  @BeforeClass def checkRuntime(): Unit = {
    AssumesHelper.assumeSupportsSubprocesses()
    AssumesHelper.assumeSupportsVirtualThreads()
    if (isWindows)
      assumeTrue(
        "needs cat and sleep on PATH",
        onPath("cat") && onPath("sleep")
      )
  }

  final val Bound = 60000L // ms

  def aliveThreads(): Int =
    NativeThread.Registry.aliveThreadsIterator.asScala.size

  /** How many `cat` children (two pipe fds each) the fd limit allows. */
  def childCount(wanted: Int): Int = {
    val limit = raiseFdLimit(3L * wanted + 512)
    Math.min(wanted.toLong, (limit - 256) / 3).toInt
  }

  /** Starts up to `n` children; fewer if the system refuses more processes (CI
   *  runners and containers may have low limits). Skips the test if fewer than
   *  `min` start.
   */
  def startChildren(n: Int, min: Int)(cmd: String*): scala.Array[Process] = {
    val ps = new scala.Array[Process](n)
    var i = 0
    try
      while (i < n) {
        ps(i) = new ProcessBuilder(cmd: _*).redirectErrorStream(true).start()
        i += 1
      }
    catch {
      case _: java.io.IOException if i >= min => () // go on with what started
      case e: java.io.IOException             =>
        stopAll(ps)
        assumeTrue(s"only $i children could start: $e", false)
    }
    java.util.Arrays.copyOf(ps, i)
  }

  def stopAll(ps: scala.Array[Process]): Unit = {
    ps.foreach(p => if (p != null) p.destroyForcibly())
    ps.foreach(p => if (p != null) p.waitFor(Bound, TimeUnit.MILLISECONDS))
  }

  /** The most threads the scheduler may add while the others wait. */
  def maxGrowth: Int = Runtime.getRuntime().availableProcessors() + 8

  /** At least `min` children, and enough that pinning one carrier each would
   *  exceed [[maxGrowth]].
   */
  def minChildren(min: Int): Int = Math.max(min, 2 * maxGrowth)

  /** Waits until all `threads` wait for their pipe or process: nothing else in
   *  their bodies makes them wait.
   */
  def awaitParked(threads: Iterable[Thread]): Unit = {
    def waiting(t: Thread) = t.getState() match {
      case Thread.State.WAITING | Thread.State.TIMED_WAITING => true
      case _                                                 => false
    }
    if (!eventually(Bound)(threads.forall(waiting)))
      fail(s"not parked: ${threads.filterNot(waiting).take(5)}")
  }

  /** A fresh virtual thread must start promptly while the others wait. */
  def assertResponsive(): Unit = {
    val start = System.nanoTime()
    val probe = new CompletableFuture[java.lang.Long]()
    Thread
      .ofVirtual()
      .start(() => { probe.complete(System.nanoTime() - start); () })
    val nanos = probe.get(5, TimeUnit.SECONDS)
    assertTrue(
      s"probe VT took ${nanos / 1000000} ms",
      nanos < TimeUnit.SECONDS.toNanos(2)
    )
  }

  def assertNoCarrierGrowth(before: Int, n: Int, what: String): Unit = {
    val during = aliveThreads()
    assertTrue(
      s"OS threads grew from $before to $during with $n $what",
      during - before <= maxGrowth
    )
  }
}

class ProcessParkingTest {
  import ProcessParkingTest._

  @Test def virtualReadersOfChildOutputDoNotPinCarriers(): Unit = {
    val wanted = childCount(1000)
    val min = minChildren(100)
    assumeTrue(s"$wanted children are too few", wanted >= min)
    val ps = startChildren(wanted, min)("cat")
    val n = ps.length
    try {
      Thread.ofVirtual().start(() => ()).join()
      // After the spawns: the exit watcher threads are not carriers.
      val before = aliveThreads()

      val done = new CountDownLatch(n)
      val got = new AtomicInteger()
      val failures = new ConcurrentLinkedQueue[java.lang.Throwable]()
      val readers = ps.toSeq.map { p =>
        Thread.ofVirtual().start { () =>
          try {
            if (p.getInputStream().read() == 'x') got.incrementAndGet()
          } catch { case t: java.lang.Throwable => failures.add(t) }
          finally done.countDown()
        }
      }
      awaitParked(readers)
      assertResponsive()
      assertNoCarrierGrowth(before, n, "blocked child readers")
      assertEquals(n.toLong, done.getCount())

      ps.foreach { p =>
        val out = p.getOutputStream()
        out.write('x')
        out.flush()
      }
      assertTrue(done.await(Bound, TimeUnit.MILLISECONDS))
      if (!failures.isEmpty) throw failures.peek()
      assertEquals(n, got.get())
    } finally stopAll(ps)
  }

  @Test def virtualWritersToFullStdinDoNotPinCarriers(): Unit = {
    val wanted = childCount(200)
    val min = minChildren(50)
    assumeTrue(s"$wanted children are too few", wanted >= min)
    // `sleep` does not read its stdin, so every writer fills the pipe.
    val ps = startChildren(wanted, min)("sleep", "60")
    val n = ps.length
    try {
      Thread.ofVirtual().start(() => ()).join()
      val before = aliveThreads()

      val done = new CountDownLatch(n)
      val failed = new AtomicInteger()
      // More than a pipe holds; never modified, so all writers share it.
      val data = new scala.Array[Byte](1024 * 1024)
      val waiters = ps.toSeq.map { p =>
        Thread.ofVirtual().start { () =>
          try {
            val out = p.getOutputStream()
            out.write(data)
            out.flush()
          } catch { case _: java.io.IOException => failed.incrementAndGet() }
          finally done.countDown()
        }
      }
      awaitParked(waiters)
      assertResponsive()
      assertNoCarrierGrowth(before, n, "blocked stdin writers")
      assertEquals(n.toLong, done.getCount())

      ps.foreach(_.destroy())
      assertTrue(done.await(Bound, TimeUnit.MILLISECONDS))
      assertEquals(n, failed.get())
    } finally stopAll(ps)
  }

  @Test def virtualThreadsWaitingForExitDoNotPinCarriers(): Unit = {
    val wanted = childCount(300)
    val min = minChildren(50)
    assumeTrue(s"$wanted children are too few", wanted >= min)
    val ps = startChildren(wanted, min)("cat")
    val n = ps.length
    try {
      Thread.ofVirtual().start(() => ()).join()
      val before = aliveThreads()

      val done = new CountDownLatch(2 * n)
      val codes = new AtomicInteger()
      val waiters = ps.toSeq.flatMap { p =>
        val waitFor = Thread.ofVirtual().start { () =>
          try if (p.waitFor() == 0) codes.incrementAndGet()
          finally done.countDown()
        }
        val onExit = Thread.ofVirtual().start { () =>
          try if (p.onExit().get().exitValue() == 0) codes.incrementAndGet()
          finally done.countDown()
        }
        Seq(waitFor, onExit)
      }
      awaitParked(waiters)
      assertResponsive()
      assertNoCarrierGrowth(before, 2 * n, "waiters for exit")
      assertEquals(2L * n, done.getCount())

      ps.foreach(_.getOutputStream().close()) // cat exits at end of input
      assertTrue(done.await(Bound, TimeUnit.MILLISECONDS))
      assertEquals(2 * n, codes.get())
    } finally stopAll(ps)
  }
}
