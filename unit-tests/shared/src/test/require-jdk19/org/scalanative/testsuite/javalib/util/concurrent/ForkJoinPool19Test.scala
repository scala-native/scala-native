package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent._

import org.junit.Assert._
import org.junit._

object ForkJoinPool19Test {
  final class FJException(cause: Throwable) extends RuntimeException(cause) {
    def this() = this(null)
  }

  final class FailingFibAction(val number: Int) extends RecursiveAction {
    var result = 0
    override def compute(): Unit = {
      val n = number
      if (n <= 1) throw new FJException
      else {
        val f1 = new FailingFibAction(n - 1)
        val f2 = new FailingFibAction(n - 2)
        ForkJoinTask.invokeAll(f1, f2)
        result = f1.result + f2.result
      }
    }
  }
}
class ForkJoinPool19Test extends JSR166Test {
  import ForkJoinPool19Test._
  import JSR166Test._

  /** SetParallelism sets reported parallellism and returns previous value
   */
  @Test def testSetParallelism(): Unit = {
    val p = new ForkJoinPool(2)
    assertEquals(2, p.getParallelism)
    assertEquals(2, p.setParallelism(3))
    assertEquals(3, p.setParallelism(2))
    p.shutdown()
  }

  /** SetParallelism throws exception if argument out of bounds
   */
  @Test def testSetParallelismBadArgs(): Unit = {
    val p = new ForkJoinPool(2)
    try {
      p.setParallelism(0)
      shouldThrow()
    } catch {
      case success: Exception =>
    }
    try {
      p.setParallelism(Integer.MAX_VALUE)
      shouldThrow()
    } catch {
      case success: Exception =>

    }
    assertEquals(2, p.getParallelism)
    p.shutdown()
  }

  private def testInvokeOnPool(pool: ForkJoinPool, a: RecursiveAction): Unit =
    usingPoolCleaner(pool) { pool =>
      checkNotDone(a)
      assertNull(pool.invoke(a))
      checkCompletedNormally(a)
    }

  private def checkInvoke(a: ForkJoinTask[_]): Unit = {
    checkNotDone(a)
    assertNull(a.invoke)
    checkCompletedNormally(a)
  }
  def checkNotDone(a: ForkJoinTask[_]): Unit = {
    assertFalse(a.isDone())
    assertFalse(a.isCompletedNormally())
    assertFalse(a.isCompletedAbnormally())
    assertFalse(a.isCancelled())
    assertNull(a.getException())
    assertNull(a.getRawResult())
    if (!ForkJoinTask.inForkJoinPool()) {
      Thread.currentThread.interrupt()
      try {
        a.get()
        shouldThrow()
      } catch {
        case success: InterruptedException =>
        case fail: Throwable               =>
          threadUnexpectedException(fail)
      }
      Thread.currentThread.interrupt()
      try {
        a.get(randomTimeout(), randomTimeUnit())
        shouldThrow()
      } catch {
        case success: InterruptedException =>
        case fail: Throwable               =>
          threadUnexpectedException(fail)
      }
    }
    try {
      a.get(randomExpiredTimeout(), randomTimeUnit())
      shouldThrow()
    } catch {
      case success: TimeoutException =>
      case fail: Throwable           =>
        threadUnexpectedException(fail)
    }
  }

  def checkCompletedNormally(a: ForkJoinTask[_]): Unit = {
    assertTrue(a.isDone)
    assertFalse(a.isCancelled)
    assertTrue(a.isCompletedNormally)
    assertFalse(a.isCompletedAbnormally)
    assertNull(a.getException)
    assertNull(a.getRawResult)
    assertNull(a.join)
    assertFalse(a.cancel(false))
    assertFalse(a.cancel(true))
    var v1, v2: Any = null.asInstanceOf[Any]
    try {
      v1 = a.get()
      v2 = a.get(randomTimeout(), randomTimeUnit())
      (v1, v2)
    } catch {
      case fail: Throwable =>
        threadUnexpectedException(fail)
    }
    assertNull(v1)
    assertNull(v2)
  }

  def checkCancelled(a: ForkJoinTask[_]): Unit = {
    assertTrue(a.isDone)
    assertTrue(a.isCancelled)
    assertFalse(a.isCompletedNormally)
    assertTrue(a.isCompletedAbnormally)
    assertTrue(a.getException.isInstanceOf[CancellationException])
    assertNull(a.getRawResult)
    try {
      a.join
      shouldThrow()
    } catch {
      case success: CancellationException =>

      case fail: Throwable =>
        threadUnexpectedException(fail)
    }
    try {
      a.get
      shouldThrow()
    } catch {
      case success: CancellationException =>
      case fail: Throwable                =>
        threadUnexpectedException(fail)
    }
    try {
      a.get(randomTimeout(), randomTimeUnit())
      shouldThrow()
    } catch {
      case success: CancellationException =>

      case fail: Throwable =>
        threadUnexpectedException(fail)
    }
  }
  def checkCompletedAbnormally(a: ForkJoinTask[_], t: Throwable): Unit = {
    assertTrue(a.isDone)
    assertFalse(a.isCancelled)
    assertFalse(a.isCompletedNormally)
    assertTrue(a.isCompletedAbnormally)
    assertSame(t.getClass, a.getException.getClass)
    assertNull(a.getRawResult)
    assertFalse(a.cancel(false))
    assertFalse(a.cancel(true))
    try {
      a.join
      shouldThrow()
    } catch {
      case expected: Throwable =>
        assertSame(expected.getClass, t.getClass)
    }
    try {
      a.get
      shouldThrow()
    } catch {
      case success: ExecutionException =>
        assertSame(t.getClass, success.getCause.getClass)
      case fail: Throwable =>
        threadUnexpectedException(fail)
    }
    try {
      a.get(randomTimeout(), randomTimeUnit())
      shouldThrow()
    } catch {
      case success: ExecutionException =>
        assertSame(t.getClass, success.getCause.getClass)
      case fail: Throwable =>
        threadUnexpectedException(fail)
    }
  }

  /** A simple recursive action for testing. */
  final class FibAction(val number: Int) extends CheckedRecursiveAction {
    var result = 0
    protected def realCompute(): Unit = {
      val n = number
      if (n <= 1) result = n
      else {
        val f1 = new FibAction(n - 1)
        val f2 = new FibAction(n - 2)
        ForkJoinTask.invokeAll(f1, f2)
        result = f1.result + f2.result
      }
    }
  }

  /** Adapted from the foreign-worker submission in JSR-166
   *  ForkJoinPool19Test.java r1.3.
   *
   *  The original is written by Doug Lea with assistance from members of JCP
   *  JSR-166 Expert Group and released to the public domain, as explained at
   *  http://creativecommons.org/publicdomain/zero/1.0/
   */
  @Test def testLazySubmit(): Unit = {
    val source = new ForkJoinPool(1)
    val releaseSource = new CountDownLatch(1)
    var target: ForkJoinPool = null
    var failure: Throwable = null
    var producer: FutureTask[Void] = null

    def attempt(body: => Unit): Unit = {
      try body
      catch {
        case t: Throwable =>
          if (failure == null) failure = t
          else if (t ne failure) failure.addSuppressed(t)
      }
    }

    def stop(pool: ForkJoinPool): Unit = {
      if (pool != null) {
        if (failure == null) {
          attempt {
            pool.shutdown()
            assertTrue(pool.awaitTermination(LONG_DELAY_MS, MILLISECONDS))
          }
        }
        if (!pool.isTerminated()) {
          attempt { pool.shutdownNow(); () }
          attempt {
            assertTrue(pool.awaitTermination(LONG_DELAY_MS, MILLISECONDS))
          }
        }
      }
    }

    try {
      attempt {
        val destination = new ForkJoinPool(1)
        target = destination
        val result = new java.util.concurrent.atomic.AtomicInteger()
        val caller = Thread.currentThread()
        val task = new RecursiveAction {
          override protected def compute(): Unit = {
            assertTrue(
              "expected a destination worker or the caller helping that pool",
              (ForkJoinTask.getPool() eq destination) ||
                (Thread.currentThread() eq caller)
            )
            result.set(21)
          }
        }
        val submission = new FutureTask[Void](() => {
          assertSame(source, ForkJoinTask.getPool())
          assertSame(task, destination.lazySubmit(task))
          checkNotDone(task)
          null
        })
        val driver = new FutureTask[Void](() => {
          submission.run()
          assertTrue(releaseSource.await(3 * LONG_DELAY_MS, MILLISECONDS))
          null
        })

        producer = driver
        source.execute(driver)
        assertNull(submission.get(LONG_DELAY_MS, MILLISECONDS))
        assertFalse(task.isDone())
        assertEquals(0, result.get())
        assertTrue(
          "the lazy task was not queued in the destination pool",
          destination.hasQueuedSubmissions()
        )
        // A second submission to the same nonempty queue need not wake
        // workers. Explicitly help the destination while the source worker
        // is still occupied, so work misrouted to it cannot make this pass.
        assertTrue(destination.awaitQuiescence(LONG_DELAY_MS, MILLISECONDS))
        checkCompletedNormally(task)
        assertEquals(21, result.get())
      }
    } finally {
      attempt(releaseSource.countDown())
      if (failure == null && producer != null)
        attempt(assertNull(producer.get(LONG_DELAY_MS, MILLISECONDS)))
      attempt(stop(source))
      attempt(stop(target))
    }
    // Propagate interruption as a failure, not as a set JUnit runner flag.
    if (failure != null) throw failure
  }

  /** Preserve the foreign-worker join order of JSR-166 ForkJoinPool19Test.java
   *  r1.3 without relying on an eager submit to start a cold destination pool.
   *
   *  The original test was written by Doug Lea with assistance from members of
   *  the JCP JSR-166 Expert Group and released to the public domain, as
   *  explained at http://creativecommons.org/publicdomain/zero/1.0/.
   */
  @Test def testLazySubmitAndJoinFromForeignWorker(): Unit = {
    val source = new ForkJoinPool(1)
    val destination = new ForkJoinPool(1)
    val destinationEntered = new CountDownLatch(1)
    val releaseDestination = new CountDownLatch(1)

    val occupant = new FutureTask[Void](() => {
      assertSame(destination, ForkJoinTask.getPool())
      destinationEntered.countDown()
      assertTrue(releaseDestination.await(LONGER_DELAY_MS, MILLISECONDS))
      null
    })

    def observeDestination(fib: FibAction): RecursiveAction =
      new RecursiveAction() {
        protected def compute(): Unit = {
          assertSame(destination, ForkJoinTask.getPool())
          assertNull(fib.invoke())
        }
      }

    val lazyFib = new FibAction(8)
    val eagerFib = new FibAction(8)
    val lazyTask = observeDestination(lazyFib)
    val eagerTask = observeDestination(eagerFib)
    val submitter = new FutureTask[Void](() => {
      assertSame(source, ForkJoinTask.getPool())
      assertSame(lazyTask, destination.lazySubmit(lazyTask))
      checkNotDone(lazyTask)
      assertSame(eagerTask, destination.submit(eagerTask))
      assertFalse(lazyTask.isDone())
      assertFalse(eagerTask.isDone())
      releaseDestination.countDown()
      assertNull(eagerTask.join())
      assertNull(lazyTask.join())
      assertEquals(21, lazyFib.result)
      checkCompletedNormally(lazyTask)
      null
    })

    var failure: Throwable = null
    def attempt(body: => Unit): Unit = {
      try body
      catch {
        case t: Throwable =>
          if (failure == null) failure = t
          else if (t ne failure) failure.addSuppressed(t)
      }
    }

    try {
      attempt {
        destination.execute(occupant)
        assertTrue(destinationEntered.await(LONG_DELAY_MS, MILLISECONDS))
        source.execute(submitter)
        // A FutureTask wait cannot help either fork/join pool.
        assertNull(submitter.get(LONG_DELAY_MS, MILLISECONDS))
        assertNull(occupant.get(LONG_DELAY_MS, MILLISECONDS))
      }
    } finally {
      releaseDestination.countDown()
      attempt { val _ = lazyTask.cancel(false) }
      attempt { val _ = eagerTask.cancel(false) }
      attempt { val _ = submitter.cancel(false) }
      attempt { val _ = occupant.cancel(false) }
      attempt { val _ = source.shutdownNow() }
      attempt { val _ = destination.shutdownNow() }
      attempt {
        assertTrue(
          "source pool did not terminate",
          source.awaitTermination(LONG_DELAY_MS, MILLISECONDS)
        )
      }
      attempt {
        assertTrue(
          "destination pool did not terminate",
          destination.awaitTermination(LONG_DELAY_MS, MILLISECONDS)
        )
      }
    }
    if (failure != null) throw failure
  }

  /** Same-pool lazy submission from the JSR-166 ForkJoinPool19Test.java TCK.
   *
   *  Written by Doug Lea with assistance from members of JCP JSR-166 Expert
   *  Group and released to the public domain, as explained at
   *  http://creativecommons.org/publicdomain/zero/1.0/
   */
  @Test def testLazySubmitSamePool(): Unit = {
    // The sole worker holds the pool until it explicitly joins a task.
    val pool = new ForkJoinPool(1)
    val action = new CheckedRecursiveAction() {
      protected def realCompute(): Unit = {
        val f = new FibAction(8)
        pool.lazySubmit(f)
        checkNotDone(f)
        val g = new FibAction(8)
        pool.submit(g)
        g.join()
        f.join()
        assertEquals(21, f.result)
        checkCompletedNormally(f)
      }
    }
    val completed = new FutureTask[Void](() => action.invoke())
    var finished = false
    try {
      checkNotDone(action)
      pool.execute(completed)
      // A FutureTask wait cannot help the pool and get stuck in the inner join.
      assertNull(completed.get(LONG_DELAY_MS, MILLISECONDS))
      checkCompletedNormally(action)
      finished = true
    } finally {
      if (finished) {
        pool.shutdown()
        if (!pool.awaitTermination(LONG_DELAY_MS, MILLISECONDS)) {
          pool.shutdownNow()
          fail("same-pool lazy submission workers did not terminate")
        }
      } else {
        pool.shutdownNow()
      }
    }
  }

  /** Repeats the testLazySubmit pattern. A worker that helps while joining a
   *  subtask of `f` must not take `j` (which joins `f`) from a queue outside
   *  its steal chain: running `j` inside `f`'s own frame never completes.
   */
  @Test def testLazySubmitJoinDoesNotDeadlock(): Unit = {
    val iterations = 200
    val completed = new java.util.concurrent.atomic.AtomicInteger(0)
    val failure = new java.util.concurrent.atomic.AtomicReference[Throwable]
    val runner = new Thread(() =>
      try
        while (completed.get() < iterations) {
          val p = new ForkJoinPool()
          try {
            val f = new FibAction(8)
            val j = new RecursiveAction() {
              protected def compute(): Unit = f.join()
            }
            p.invoke(new RecursiveAction() {
              protected def compute(): Unit = {
                p.invoke(new FibAction(8))
                p.lazySubmit(f)
                p.invoke(new FibAction(8))
                p.invoke(j)
              }
            })
            assertEquals(21, f.result)
          } finally p.shutdown()
          completed.incrementAndGet()
        }
      catch { case t: Throwable => failure.set(t) }
    )
    runner.setDaemon(true) // a deadlocked iteration must not block exit
    runner.start()
    var seen = -1
    while (runner.isAlive() && seen != completed.get()) {
      seen = completed.get()
      runner.join(LONG_DELAY_MS)
    }
    if (failure.get() != null) threadUnexpectedException(failure.get())
    assertFalse(
      s"lazySubmit/join deadlocked after ${completed.get()} iterations",
      runner.isAlive()
    )
    assertEquals(iterations, completed.get())
  }

  /** quietlyInvoke task returns when task completes normally.
   *  isCompletedAbnormally and isCancelled return false for normally completed
   *  tasks
   */
  @Test def testQuietlyInvoke(): Unit = {
    val a: RecursiveAction = new CheckedRecursiveAction() {
      protected def realCompute(): Unit = {
        val f = new FibAction(8)
        f.quietlyInvoke
        assertEquals(21, f.result)
        checkCompletedNormally(f)
      }
    }
    checkInvoke(a)
  }

  /** join of a forked task returns when task completes
   */
  @Test def testForkJoin(): Unit = {
    val a: RecursiveAction = new CheckedRecursiveAction() {
      protected def realCompute(): Unit = {
        val f = new FibAction(8)
        assertSame(f, f.fork)
        assertNull(f.join)
        assertEquals(21, f.result)
        checkCompletedNormally(f)
      }
    }
    checkInvoke(a)
  }

  /** timed quietlyJoinUninterruptibly of a forked task succeeds in the presence
   *  of interrupts
   */
  @Test def testTimedQuietlyJoinUninterruptiblyInterrupts(): Unit = {
    val a: RecursiveAction = new CheckedRecursiveAction() {
      protected def realCompute(): Unit = {
        var f: FibAction = null
        val currentThread = Thread.currentThread
        // test quietlyJoin()
        f = new FibAction(8)
        assertSame(f, f.fork)
        currentThread.interrupt()
        f.quietlyJoinUninterruptibly(LONG_DELAY_MS, MILLISECONDS)
        Thread.interrupted
        assertEquals(21, f.result)
        checkCompletedNormally(f)
        f = new FibAction(8)
        f.cancel(true)
        assertSame(f, f.fork)
        currentThread.interrupt()
        f.quietlyJoinUninterruptibly(LONG_DELAY_MS, MILLISECONDS)
        Thread.interrupted
        checkCancelled(f)
        f = new FibAction(8)
        f.completeExceptionally(new FJException)
        assertSame(f, f.fork)
        currentThread.interrupt()
        f.quietlyJoinUninterruptibly(LONG_DELAY_MS, MILLISECONDS)
        Thread.interrupted
        checkCompletedAbnormally(f, f.getException)
      }
    }
    checkInvoke(a)
    a.reinitialize()
    checkInvoke(a)
  }

  /** timed quietlyJoin throws IE in the presence of interrupts
   */
  @Test def testTimedQuietlyJoinInterrupts(): Unit = {
    val a: RecursiveAction = new CheckedRecursiveAction() {
      protected def realCompute(): Unit = {
        val currentThread = Thread.currentThread()
        val pending = new FibAction(8)
        currentThread.interrupt()
        try {
          pending.quietlyJoin(LONG_DELAY_MS, MILLISECONDS)
          fail("an interrupted timed join on a pending task must throw")
        } catch {
          case _: InterruptedException =>
            assertFalse(currentThread.isInterrupted())
        } finally {
          val _ = Thread.interrupted()
        }
        checkNotDone(pending)
        assertSame(pending, pending.fork())
        pending.quietlyJoin()
        checkCompletedNormally(pending)
        assertEquals(21, pending.result)

        val cancelled = new FibAction(8)
        cancelled.cancel(true)
        assertSame(cancelled, cancelled.fork())
        currentThread.interrupt()
        try {
          assertTrue(cancelled.quietlyJoin(LONG_DELAY_MS, MILLISECONDS))
        } catch {
          case _: InterruptedException =>
            assertFalse(currentThread.isInterrupted())
        } finally {
          // A terminal task may return without consuming the interrupt.
          val _ = Thread.interrupted()
        }
        cancelled.quietlyJoin()
        checkCancelled(cancelled)
      }
    }
    checkInvoke(a)
    a.reinitialize()
    checkInvoke(a)
  }

  /** Preserve the CVS fork-first case without requiring either timed outcome.
   */
  @Test def testTimedQuietlyJoinInterruptsAfterFork(): Unit = {
    val pool = new ForkJoinPool(1)
    val action = new CheckedRecursiveAction() {
      protected def realCompute(): Unit = {
        val f = new FibAction(8)
        assertSame(f, f.fork())
        Thread.currentThread().interrupt()
        try {
          val _ = f.quietlyJoin(LONG_DELAY_MS, MILLISECONDS)
        } catch {
          case _: InterruptedException => ()
        } finally {
          val _ = Thread.interrupted()
        }
        f.quietlyJoin()
        checkCompletedNormally(f)
        assertEquals(21, f.result)
      }
    }

    def invokeOnce(): Unit = {
      checkNotDone(action)
      val completed = new FutureTask[Void](() => action.invoke())
      pool.execute(completed)
      assertNull(completed.get(LONG_DELAY_MS, MILLISECONDS))
      checkCompletedNormally(action)
    }

    try {
      invokeOnce()
      action.reinitialize()
      invokeOnce()
      pool.shutdown()
      assertTrue(pool.awaitTermination(LONG_DELAY_MS, MILLISECONDS))
    } finally {
      if (!pool.isTerminated()) pool.shutdownNow()
    }
  }

  /** timed quietlyJoin of a forked task returns when task completes
   */
  @Test def testForkTimedQuietlyJoin(): Unit = {
    val a: RecursiveAction = new CheckedRecursiveAction() {
      @throws[Exception]
      protected def realCompute(): Unit = {
        val f = new FibAction(8)
        assertSame(f, f.fork)
        assertTrue(f.quietlyJoin(LONG_DELAY_MS, MILLISECONDS))
        assertEquals(21, f.result)
        checkCompletedNormally(f)
      }
    }
    checkInvoke(a)
  }

  /** timed quietlyJoin with null time unit throws NPE
   */
  @Test def testForkTimedQuietlyJoinNPE(): Unit = {
    val a: RecursiveAction = new CheckedRecursiveAction() {
      @throws[Exception]
      protected def realCompute(): Unit = {
        val f = new FibAction(8)
        assertSame(f, f.fork)
        try {
          f.quietlyJoin(randomTimeout(), null)
          shouldThrow()
        } catch {
          case success: NullPointerException =>

        }
      }
    }
    checkInvoke(a)
  }

  /** quietlyInvoke task returns when task completes abnormally
   */
  @Test def testAbnormalTimedQuietlyJoin(): Unit = {
    val a: RecursiveAction = new CheckedRecursiveAction() {
      @throws[Exception]
      protected def realCompute(): Unit = {
        val f = new FailingFibAction(8)
        assertSame(f, f.fork)
        assertTrue(f.quietlyJoin(LONG_DELAY_MS, MILLISECONDS))
        assertTrue(f.getException.isInstanceOf[FJException])
        checkCompletedAbnormally(f, f.getException)
      }
    }
    checkInvoke(a)
  }

  /** timed quietlyJoinUninterruptibly of a forked task returns when task
   *  completes
   */
  @Test def testForkTimedQuietlyJoinUninterruptibly(): Unit = {
    val a: RecursiveAction = new CheckedRecursiveAction() {
      @throws[Exception]
      protected def realCompute(): Unit = {
        val f = new FibAction(8)
        assertSame(f, f.fork)
        assertTrue(f.quietlyJoinUninterruptibly(LONG_DELAY_MS, MILLISECONDS))
        assertEquals(21, f.result)
        checkCompletedNormally(f)
      }
    }
    checkInvoke(a)
  }

  /** timed quietlyJoinUninterruptibly with null time unit throws NPE
   */
  @Test def testForkTimedQuietlyJoinUninterruptiblyNPE(): Unit = {
    val a: RecursiveAction = new CheckedRecursiveAction() {
      @throws[Exception]
      protected def realCompute(): Unit = {
        val f = new FibAction(8)
        assertSame(f, f.fork)
        try {
          f.quietlyJoinUninterruptibly(randomTimeout(), null)
          shouldThrow()
        } catch {
          case success: NullPointerException =>

        }
      }
    }
    checkInvoke(a)
  }

  /** quietlyInvoke task returns when task completes abnormally
   */
  @Test def testAbnormalTimedQuietlyJoinUninterruptibly(): Unit = {
    val a: RecursiveAction = new CheckedRecursiveAction() {
      protected def realCompute(): Unit = {
        val f = new FailingFibAction(8)
        assertSame(f, f.fork)
        assertTrue(f.quietlyJoinUninterruptibly(LONG_DELAY_MS, MILLISECONDS))
        assertTrue(f.getException.isInstanceOf[FJException])
        checkCompletedAbnormally(f, f.getException)
      }
    }
    checkInvoke(a)
  }

  /** adaptInterruptible(callable).toString() contains toString of wrapped task
   */
  @Test def testAdaptInterruptible_Callable_toString(): Unit = {
    if (testImplementationDetails) {
      val c: Callable[String] = () => ""
      val task = ForkJoinTask.adaptInterruptible(c)
      assertEquals(
        identityString(task) + "[Wrapped task = " + c.toString + "]",
        task.toString
      )
    }
  }

  /** Implicitly closing a new pool using try-with-resources terminates it
   */
  @Test def testClose(): Unit = {
    val f = new FibAction(8)
    val p = new ForkJoinPool()
    try p.execute(f)
    finally p.close()
    checkCompletedNormally(f)
    assertTrue(p != null && p.isTerminated())
  }

  @Test def testCloseCommonPool(): Unit = {
    val f = new FibAction(8)
    val p = ForkJoinPool.commonPool()
    try p.execute(f)
    finally p.close()
    assertFalse(p.isShutdown())
    assertFalse(p.isTerminating())
    assertFalse(p.isTerminated())
  }
}
