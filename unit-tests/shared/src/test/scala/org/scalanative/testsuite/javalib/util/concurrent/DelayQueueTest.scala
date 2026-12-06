/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 * Other contributors include Andrew Wright, Jeffrey Hayes,
 * Pat Fisher, Mike Judd.
 */

package org.scalanative.testsuite.javalib.util.concurrent

import java.util._
import java.util.concurrent.TimeUnit.{MILLISECONDS, NANOSECONDS}
import java.util.concurrent._
import java.util.concurrent.atomic.{
  AtomicBoolean, AtomicInteger, AtomicReference
}
import java.util.concurrent.locks.LockSupport

import org.junit.Assert._
import org.junit.Assume.assumeFalse
import org.junit.Test

import org.scalanative.testsuite.utils.Platform

object DelayQueueTest {
  import JSR166Test._

  final class PDelay(val pseudodelay: Int) extends Delayed {
    override def compareTo(y: Delayed): Int =
      Integer.compare(this.pseudodelay, y.asInstanceOf[PDelay].pseudodelay)

    override def equals(other: Any): Boolean =
      other.isInstanceOf[PDelay] &&
        this.pseudodelay == other.asInstanceOf[PDelay].pseudodelay

    override def hashCode(): Int = pseudodelay

    override def getDelay(unit: TimeUnit): Long =
      Int.MinValue.toLong + pseudodelay

    override def toString(): String = String.valueOf(pseudodelay)
  }

  final class NanoDelay(delayNanos: Long) extends Delayed {
    private val trigger = System.nanoTime() + delayNanos

    override def compareTo(y: Delayed): Int =
      java.lang.Long.compare(trigger, y.asInstanceOf[NanoDelay].trigger)

    override def equals(other: Any): Boolean =
      other.isInstanceOf[NanoDelay] &&
        this.trigger == other.asInstanceOf[NanoDelay].trigger

    override def hashCode(): Int = trigger.toInt

    override def getDelay(unit: TimeUnit): Long =
      unit.convert(trigger - System.nanoTime(), TimeUnit.NANOSECONDS)

    def getTriggerTime(): Long = trigger

    override def toString(): String = String.valueOf(trigger)
  }

  private final class LeaderDelay(
      private val deadline: Long,
      onDelay: Runnable,
      onCompare: Runnable
  ) extends Delayed {
    override def getDelay(unit: TimeUnit): Long = {
      onDelay.run()
      unit.convert(deadline - System.nanoTime(), NANOSECONDS)
    }

    override def compareTo(other: Delayed): Int = {
      val that = other.asInstanceOf[LeaderDelay]
      if (this ne that) onCompare.run()
      java.lang.Long.compare(deadline, that.deadline)
    }
  }

  private final class EqualConsumer(
      action: Runnable,
      observesEquality: Boolean,
      comparisons: AtomicInteger
  ) extends Thread(action) {
    override def equals(other: Any): Boolean = other match {
      case t: EqualConsumer =>
        if (observesEquality && (this ne t) && (Thread.currentThread() eq t)) {
          val _ = comparisons.incrementAndGet()
        }
        true
      case _ => false
    }

    override def hashCode(): Int = 1
  }

  private final class EqualQueue extends DelayQueue[PDelay] {
    override def equals(other: Any): Boolean = other.isInstanceOf[EqualQueue]

    override def hashCode(): Int = 1
  }

  def populatedQueue(n: Int): DelayQueue[PDelay] = {
    val q = new DelayQueue[PDelay]()
    assertTrue(q.isEmpty())
    var i = n - 1
    while (i >= 0) {
      assertTrue(q.offer(new PDelay(i)))
      i -= 2
    }
    i = n & 1
    while (i < n) {
      assertTrue(q.offer(new PDelay(i)))
      i += 2
    }
    assertFalse(q.isEmpty())
    mustEqual(Int.MaxValue, q.remainingCapacity())
    mustEqual(n, q.size())
    mustEqual(new PDelay(0), q.peek())
    q
  }
}

class DelayQueueBlockingQueueTest extends BlockingQueueTest {
  import DelayQueueTest.PDelay

  override protected def emptyCollection(): BlockingQueue[Any] =
    new DelayQueue[PDelay]().asInstanceOf[BlockingQueue[Any]]

  override protected def makeElement(i: Int): PDelay = new PDelay(i)
}

class DelayQueueTest extends JSR166Test {
  import DelayQueueTest._
  import JSR166Test._

  /* A new queue has unbounded capacity */
  @Test def testConstructor1(): Unit = {
    mustEqual(Int.MaxValue, new DelayQueue[PDelay]().remainingCapacity())
  }

  /* Initializing from null Collection throws NPE */
  @Test def testConstructor3(): Unit = {
    try {
      new DelayQueue[PDelay](null)
      shouldThrow()
    } catch {
      case _: NullPointerException =>
    }
  }

  /* Initializing from Collection of null elements throws NPE */
  @Test def testConstructor4(): Unit = {
    try {
      new DelayQueue[PDelay](Arrays.asList(new Array[PDelay](SIZE): _*))
      shouldThrow()
    } catch {
      case _: NullPointerException =>
    }
  }

  /* Initializing from Collection with some null elements throws NPE */
  @Test def testConstructor5(): Unit = {
    val a = new Array[PDelay](SIZE)
    for (i <- 0 until SIZE - 1) a(i) = new PDelay(i)
    try {
      new DelayQueue[PDelay](Arrays.asList(a: _*))
      shouldThrow()
    } catch {
      case _: NullPointerException =>
    }
  }

  /* Queue contains all elements of collection used to initialize */
  @Test def testConstructor6(): Unit = {
    val items = new Array[PDelay](SIZE)
    for (i <- 0 until SIZE) items(i) = new PDelay(i)
    val q = new DelayQueue[PDelay](Arrays.asList(items: _*))
    for (i <- 0 until SIZE) mustEqual(items(i), q.poll())
  }

  /* isEmpty is true before add, false after */
  @Test def testEmpty(): Unit = {
    val q = new DelayQueue[PDelay]()
    assertTrue(q.isEmpty())
    mustEqual(Int.MaxValue, q.remainingCapacity())
    q.add(new PDelay(1))
    assertFalse(q.isEmpty())
    q.add(new PDelay(2))
    q.remove()
    q.remove()
    assertTrue(q.isEmpty())
  }

  /* remainingCapacity() always returns Integer.MAX_VALUE */
  @Test def testRemainingCapacity(): Unit = {
    val q: BlockingQueue[PDelay] = populatedQueue(SIZE)
    for (i <- 0 until SIZE) {
      mustEqual(Int.MaxValue, q.remainingCapacity())
      mustEqual(SIZE - i, q.size())
      assertTrue(q.remove().isInstanceOf[PDelay])
    }
    for (i <- 0 until SIZE) {
      mustEqual(Int.MaxValue, q.remainingCapacity())
      mustEqual(i, q.size())
      assertTrue(q.add(new PDelay(i)))
    }
  }

  /* offer non-null succeeds */
  @Test def testOffer(): Unit = {
    val q = new DelayQueue[PDelay]()
    assertTrue(q.offer(new PDelay(0)))
    assertTrue(q.offer(new PDelay(1)))
  }

  /* add succeeds */
  @Test def testAdd(): Unit = {
    val q = new DelayQueue[PDelay]()
    for (i <- 0 until SIZE) {
      mustEqual(i, q.size())
      assertTrue(q.add(new PDelay(i)))
    }
  }

  /* addAll(this) throws IllegalArgumentException */
  @Test def testAddAllSelf(): Unit = {
    val q = populatedQueue(SIZE)
    try {
      q.addAll(q)
      shouldThrow()
    } catch {
      case _: IllegalArgumentException =>
    }
  }

  /* addAll of a collection with any null elements throws NPE */
  @Test def testAddAll3(): Unit = {
    val q = new DelayQueue[PDelay]()
    val a = new Array[PDelay](SIZE)
    for (i <- 0 until SIZE - 1) a(i) = new PDelay(i)
    try {
      q.addAll(Arrays.asList(a: _*))
      shouldThrow()
    } catch {
      case _: NullPointerException =>
    }
  }

  /* Queue contains all elements of successful addAll */
  @Test def testAddAll5(): Unit = {
    val empty = new Array[PDelay](0)
    val items = new Array[PDelay](SIZE)
    for (i <- SIZE - 1 to 0 by -1) items(i) = new PDelay(i)
    val q = new DelayQueue[PDelay]()
    assertFalse(q.addAll(Arrays.asList(empty: _*)))
    assertTrue(q.addAll(Arrays.asList(items: _*)))
    for (i <- 0 until SIZE) mustEqual(items(i), q.poll())
  }

  /* all elements successfully put are contained */
  @Test def testPut(): Unit = {
    val q = new DelayQueue[PDelay]()
    for (i <- 0 until SIZE) {
      val x = new PDelay(i)
      q.put(x)
      assertTrue(q.contains(x))
    }
    mustEqual(SIZE, q.size())
  }

  /* put doesn't block waiting for take */
  @Test def testPutWithTake(): Unit = {
    val q = new DelayQueue[PDelay]()
    val t = newStartedThread(new CheckedRunnable {
      override def realRun(): Unit = {
        q.put(new PDelay(0))
        q.put(new PDelay(0))
        q.put(new PDelay(0))
        q.put(new PDelay(0))
      }
    })

    awaitTermination(t)
    mustEqual(4, q.size()) // Will fail CI if realRun did not succeed
  }

  /* Queue is unbounded, so timed offer never times out */
  @Test def testTimedOffer(): Unit = {
    @volatile var realRunSuccess = false

    val q = new DelayQueue[PDelay]()
    val t = newStartedThread(new CheckedRunnable {
      override def realRun(): Unit = {
        q.put(new PDelay(0))
        q.put(new PDelay(0))
        assertTrue(q.offer(new PDelay(0), SHORT_DELAY_MS, MILLISECONDS))
        assertTrue(q.offer(new PDelay(0), LONG_DELAY_MS, MILLISECONDS))
        realRunSuccess = true
      }
    })

    awaitTermination(t)

    if (!realRunSuccess)
      fail("realRun failed") // Tell CI
  }

  /* take retrieves elements in priority order */
  @Test def testTake(): Unit = {
    val q = populatedQueue(SIZE)
    for (i <- 0 until SIZE)
      mustEqual(new PDelay(i), q.take())
  }

  /* Take removes existing elements until empty, then blocks interruptibly */
  @Test def testBlockingTake(): Unit = {
    @volatile var realRunSuccess = false

    val q = populatedQueue(SIZE)
    val pleaseInterrupt = new CountDownLatch(1)
    val t = newStartedThread(new CheckedRunnable {
      override def realRun(): Unit = {
        for (i <- 0 until SIZE) mustEqual(new PDelay(i), q.take())

        Thread.currentThread().interrupt()
        try {
          q.take()
          shouldThrow()
        } catch {
          case _: InterruptedException =>
        }
        assertFalse(Thread.interrupted())

        pleaseInterrupt.countDown()
        try {
          q.take()
          shouldThrow()
        } catch {
          case _: InterruptedException =>
        }
        assertFalse(Thread.interrupted())
        realRunSuccess = true
      }
    })

    await(pleaseInterrupt)
    if (randomBoolean()) assertThreadBlocks(t, Thread.State.WAITING)
    t.interrupt()
    awaitTermination(t)

    if (!realRunSuccess)
      fail("realRun failed") // Tell CI
  }

  /* poll succeeds unless empty */
  @Test def testPoll(): Unit = {
    val q = populatedQueue(SIZE)
    for (i <- 0 until SIZE) mustEqual(new PDelay(i), q.poll())
    assertNull(q.poll())
  }

  /* timed poll with zero timeout succeeds when non-empty, else times out */
  @Test def testTimedPoll0(): Unit = {
    val q = populatedQueue(SIZE)
    for (i <- 0 until SIZE)
      mustEqual(new PDelay(i), q.poll(0, MILLISECONDS))
    assertNull(q.poll(0, MILLISECONDS))
  }

  /* timed poll with nonzero timeout succeeds when non-empty, else times out */
  @Test def testTimedPoll(): Unit = {
    val q = populatedQueue(SIZE)
    for (i <- 0 until SIZE) {
      val startTime = System.nanoTime()
      mustEqual(new PDelay(i), q.poll(LONG_DELAY_MS, MILLISECONDS))
      assertTrue(millisElapsedSince(startTime) < LONG_DELAY_MS)
    }
    val startTime = System.nanoTime()
    assertNull(q.poll(timeoutMillis(), MILLISECONDS))
    assertTrue(millisElapsedSince(startTime) >= timeoutMillis())
    checkEmpty(q)
  }

  /* Interrupted timed poll throws InterruptedException */
  @Test def testInterruptedTimedPoll(): Unit = {
    @volatile var realRunSuccess = false

    val pleaseInterrupt = new CountDownLatch(1)
    val q = populatedQueue(SIZE)
    val t = newStartedThread(new CheckedRunnable {
      override def realRun(): Unit = {
        for (i <- 0 until SIZE)
          mustEqual(new PDelay(i), q.poll(LONG_DELAY_MS, MILLISECONDS))

        Thread.currentThread().interrupt()
        try {
          q.poll(randomTimeout(), randomTimeUnit())
          shouldThrow()
        } catch {
          case _: InterruptedException =>
        }
        assertFalse(Thread.interrupted())

        pleaseInterrupt.countDown()
        try {
          q.poll(LONGER_DELAY_MS, MILLISECONDS)
          shouldThrow()
        } catch {
          case _: InterruptedException =>
        }
        assertFalse(Thread.interrupted())
        realRunSuccess = true
      }
    })

    await(pleaseInterrupt)
    if (randomBoolean()) assertThreadBlocks(t, Thread.State.TIMED_WAITING)
    t.interrupt()
    awaitTermination(t)

    if (!realRunSuccess)
      fail("realRun failed") // Tell CI
    checkEmpty(q)
  }

  /* peek returns next element, or null if empty */
  @Test def testPeek(): Unit = {
    val q = populatedQueue(SIZE)
    for (i <- 0 until SIZE) {
      mustEqual(new PDelay(i), q.peek())
      mustEqual(new PDelay(i), q.poll())
      if (q.isEmpty()) assertNull(q.peek())
      else assertFalse(new PDelay(i).equals(q.peek()))
    }
    assertNull(q.peek())
  }

  /* element returns next element, or throws NSEE if empty */
  @Test def testElement(): Unit = {
    val q = populatedQueue(SIZE)
    for (i <- 0 until SIZE) {
      mustEqual(new PDelay(i), q.element())
      q.poll()
    }
    try {
      q.element()
      shouldThrow()
    } catch {
      case _: NoSuchElementException =>
    }
  }

  /* SN:
   *   On JDKs < 21, DelayQueue remove(), no arguments, executes
   *   AbstractQueue#remove(), which unconditionally removes the head,
   *   if any, expired or not. The is the behavior the the original
   *   JSR-166 test was constructed to test.
   *
   *   JDK 21 introduced a DelayQueue#remove(), which will only remove
   *   an _expired_ head, if any, else throw.
   *
   *   The PDelay class in this file is the JSR-166 original which
   *   sets all elements to be expired.
   *
   *   That means that this test will/should pass when run on any
   *   JDK version 8 or greater (exercised to JDK 26) but will silently
   *   exercise different methods with different behaviors.
   *   A false positive for JDK >= 21.
   *
   *   Data in the wild will probably not be always expired.
   *
   *   DelayQueueTestOnJDK21 contains two tests to exercise cases which
   *   would fail on JDK 8 but should succeed in JDK 21 and higher.
   */
  /* remove removes next element, or throws NSEE if empty */
  @Test def testRemove(): Unit = {
    val q = populatedQueue(SIZE)
    for (i <- 0 until SIZE)
      mustEqual(new PDelay(i), q.remove())
    try {
      q.remove()
      shouldThrow()
    } catch {
      case _: NoSuchElementException =>
    }
  }

  /* contains(x) reports true when elements added but not yet removed */
  @Test def testContains(): Unit = {
    val q = populatedQueue(SIZE)
    for (i <- 0 until SIZE) {
      assertTrue(q.contains(new PDelay(i)))
      q.poll()
      assertFalse(q.contains(new PDelay(i)))
    }
  }

  /* clear removes all elements */
  @Test def testClear(): Unit = {
    val q = populatedQueue(SIZE)
    q.clear()
    assertTrue(q.isEmpty())
    mustEqual(0, q.size())
    mustEqual(Int.MaxValue, q.remainingCapacity())
    val x = new PDelay(1)
    q.add(x)
    assertFalse(q.isEmpty())
    assertTrue(q.contains(x))
    q.clear()
    assertTrue(q.isEmpty())
  }

  /* containsAll(c) is true when c contains a subset of elements */
  @Test def testContainsAll(): Unit = {
    val q = populatedQueue(SIZE)
    val p = new DelayQueue[PDelay]()
    for (i <- 0 until SIZE) {
      assertTrue(q.containsAll(p))
      assertFalse(p.containsAll(q))
      p.add(new PDelay(i))
    }
    assertTrue(p.containsAll(q))
  }

  /* retainAll(c) retains only those elements of c */
  @Test def testRetainAll(): Unit = {
    val q = populatedQueue(SIZE)
    val p = populatedQueue(SIZE)
    for (i <- 0 until SIZE) {
      val changed = q.retainAll(p)
      if (i == 0) assertFalse(changed)
      else assertTrue(changed)

      assertTrue(q.containsAll(p))
      mustEqual(SIZE - i, q.size())
      p.remove()
    }
  }

  /* removeAll(c) removes only those elements of c */
  @Test def testRemoveAll(): Unit = {
    for (i <- 1 until SIZE) {
      val q = populatedQueue(SIZE)
      val p = populatedQueue(i)
      assertTrue(q.removeAll(p))
      mustEqual(SIZE - i, q.size())
      for (_ <- 0 until i)
        assertFalse(q.contains(p.remove()))
    }
  }

  /* toArray contains all elements */
  @Test def testToArray(): Unit = {
    val q = populatedQueue(SIZE)
    val a = q.toArray()
    assertSame(classOf[Array[AnyRef]], a.getClass())
    Arrays.sort(a)
    a.foreach(o => assertSame(o, q.take()))
    assertTrue(q.isEmpty())
  }

  /* toArray(a) contains all elements */
  @Test def testToArray2(): Unit = {
    val q = populatedQueue(SIZE)
    val items = new Array[PDelay](SIZE)
    val array = q.toArray(items)
    assertSame(items, array)
    Arrays.sort(items.asInstanceOf[Array[AnyRef]])
    items.foreach(o => assertSame(o, q.remove()))
    assertTrue(q.isEmpty())
  }

  /* toArray(incompatible array type) throws ArrayStoreException */
  @Test def testToArray_incompatibleArrayType(): Unit = {
    assumeFalse(
      "Scala Native does not check reference-array component types yet (#4845)",
      Platform.executingInScalaNative
    )
    val q = populatedQueue(SIZE)
    try {
      q.toArray(new Array[String](10))
      shouldThrow()
    } catch {
      case _: ArrayStoreException =>
    }
  }

  /* iterator iterates through all elements */
  @Test def testIterator(): Unit = {
    val q = populatedQueue(SIZE)
    var i = 0
    val it = q.iterator()
    while (it.hasNext()) {
      assertTrue(q.contains(it.next()))
      i += 1
    }
    mustEqual(i, SIZE)
    assertIteratorExhausted(it)
  }

  /* iterator of empty collection has no elements */
  @Test def testEmptyIterator(): Unit = {
    assertIteratorExhausted(new DelayQueue[PDelay]().iterator())
  }

  /* iterator.remove removes current element */
  @Test def testIteratorRemove(): Unit = {
    val q = new DelayQueue[PDelay]()
    q.add(new PDelay(2))
    q.add(new PDelay(1))
    q.add(new PDelay(3))
    var it = q.iterator()
    it.next()
    it.remove()
    it = q.iterator()
    mustEqual(new PDelay(2), it.next())
    mustEqual(new PDelay(3), it.next())
    assertFalse(it.hasNext())
  }

  /* toString contains toStrings of elements */
  @Test def testToString(): Unit = {
    val q = populatedQueue(SIZE)
    val s = q.toString()
    val it = q.iterator()
    while (it.hasNext())
      assertTrue(s.contains(it.next().toString()))
  }

  /* timed poll transfers elements across Executor tasks */
  @Test def testPollInExecutor(): Unit = {
    // SN: This may need a realRun check but it is complicated.

    val q = new DelayQueue[PDelay]()
    val threadsStarted = new CheckedBarrier(2)
    val executor = Executors.newFixedThreadPool(2)
    usingPoolCleaner(executor) { executor =>
      executor.execute(new CheckedRunnable {
        override def realRun(): Unit = {
          assertNull(q.poll())
          threadsStarted.await()
          assertNotNull(q.poll(LONG_DELAY_MS, MILLISECONDS))
          checkEmpty(q)
        }
      })

      executor.execute(new CheckedRunnable {
        override def realRun(): Unit = {
          threadsStarted.await()
          q.put(new PDelay(1))
        }
      })
    }
  }

  /* Delayed actions do not occur until their delay elapses */
  @Test def testDelay(): Unit = {
    val q = new DelayQueue[NanoDelay]()
    for (i <- 0 until SIZE)
      q.add(new NanoDelay(1000000L * (SIZE - i)))

    var last = 0L
    for (i <- 0 until SIZE) {
      val e = q.take()
      val tt = e.getTriggerTime()
      assertTrue(System.nanoTime() - tt >= 0)
      if (i != 0) assertTrue(tt >= last)
      last = tt
    }
    assertTrue(q.isEmpty())
  }

  /* peek of a non-empty queue returns non-null even if not expired */
  @Test def testPeekDelayed(): Unit = {
    val q = new DelayQueue[NanoDelay]()
    q.add(new NanoDelay(Long.MaxValue))
    assertNotNull(q.peek())
  }

  /* poll of a non-empty queue returns null if no expired elements. */
  @Test def testPollDelayed(): Unit = {
    val q = new DelayQueue[NanoDelay]()
    q.add(new NanoDelay(Long.MaxValue))
    assertNull(q.poll())
  }

  /* timed poll of a non-empty queue returns null if no expired elements. */
  @Test def testTimedPollDelayed(): Unit = {
    val q = new DelayQueue[NanoDelay]()
    q.add(new NanoDelay(LONG_DELAY_MS * 1000000L))
    val startTime = System.nanoTime()
    assertNull(q.poll(timeoutMillis(), MILLISECONDS))
    assertTrue(millisElapsedSince(startTime) >= timeoutMillis())
  }

  @Test def testTakeLeaderHandoffUsesThreadIdentity(): Unit =
    verifyLeaderHandoff(timed = false)

  @Test def testTimedPollLeaderHandoffUsesThreadIdentity(): Unit =
    verifyLeaderHandoff(timed = true)

  private def verifyLeaderHandoff(timed: Boolean): Unit = {
    val failure = new AtomicReference[Throwable]()
    try
      ForkJoinTask8Test.withOrdinaryCaller {
        checkLeaderHandoff(timed, failure)
      }
    catch {
      case t: Throwable => throw recordLeaderFailure(failure, t)
    }
  }

  private def recordLeaderFailure(
      failure: AtomicReference[Throwable],
      error: Throwable
  ): Throwable = {
    if (failure.compareAndSet(null, error)) error
    else {
      val first = failure.get()
      if (first ne error) first.addSuppressed(error)
      first
    }
  }

  private def checkLeaderHandoff(
      timed: Boolean,
      failure: AtomicReference[Throwable]
  ): Unit = {
    val clue = if (timed) "timed poll" else "take"
    val q = new DelayQueue[LeaderDelay]()
    val comparisons = new AtomicInteger()
    val stoppedConsumers = new AtomicInteger()
    val stopping = new AtomicBoolean()
    val firstConsumer = new AtomicReference[Thread]()
    val nextConsumer = new AtomicReference[Thread]()
    val readOld = new CountDownLatch(1)
    val comparing = new CountDownLatch(1)
    val releaseOffer = new CountDownLatch(1)
    val offerReturned = new CountDownLatch(1)
    val firstReadNew = new CountDownLatch(1)
    val nextReadNew = new CountDownLatch(1)

    val start = System.nanoTime()
    val budget = start + MILLISECONDS.toNanos(LONG_DELAY_MS / 2)
    def remaining(): Long = budget - System.nanoTime()

    def checkFailure(): Unit = {
      val observed = failure.get()
      if (observed ne null) throw observed
    }

    def awaitPhase(latch: CountDownLatch, detail: String): Unit = {
      val nanos = remaining()
      val reached = nanos > 0L && latch.await(nanos, NANOSECONDS)
      checkFailure()
      assertTrue(clue + ": " + detail, reached)
    }

    def awaitPark(thread: Thread, state: Thread.State): Unit = {
      def parked =
        thread.getState() == state && LockSupport.getBlocker(thread) != null
      while (thread.isAlive() && !parked && remaining() > 0L && (failure
            .get() eq null)) {
        LockSupport.parkNanos(Math.min(100000L, remaining()))
        if (Thread.interrupted())
          throw new InterruptedException(
            clue + ": interrupted waiting for " + state
          )
      }
      checkFailure()
      assertTrue(
        clue + ": " + thread.getName() + " did not park in " + state,
        parked
      )
    }

    val pauseEarlierOffer: Runnable = () => {
      comparing.countDown()
      awaitPhase(releaseOffer, "earlier offer was not released")
    }
    // Keep both heads unexpired for all handoff observations.
    val older = new LeaderDelay(
      start + MILLISECONDS.toNanos(3 * LONGER_DELAY_MS),
      () => {
        if (Thread.currentThread() eq firstConsumer.get()) readOld.countDown()
      },
      pauseEarlierOffer
    )
    val earlier = new LeaderDelay(
      start + MILLISECONDS.toNanos(2 * LONGER_DELAY_MS),
      () => {
        val reader = Thread.currentThread()
        if (reader eq firstConsumer.get()) firstReadNew.countDown()
        else if (reader eq nextConsumer.get()) nextReadNew.countDown()
      },
      pauseEarlierOffer
    )

    def consume(withTimeout: Boolean): Runnable = () => {
      try {
        val _ =
          if (withTimeout) q.poll(4 * LONGER_DELAY_MS, MILLISECONDS)
          else q.take()
        fail(clue + ": consumer returned before cleanup")
      } catch {
        case _: InterruptedException if stopping.get() =>
          if (Thread.interrupted()) {
            val _ = recordLeaderFailure(
              failure,
              new AssertionError(clue + ": interrupt flag was not cleared")
            )
          } else {
            val _ = stoppedConsumers.incrementAndGet()
          }
        case t: Throwable =>
          val _ = recordLeaderFailure(failure, t)
      }
    }

    val first: Thread = new EqualConsumer(consume(timed), false, comparisons)
    val replacement: Thread =
      new EqualConsumer(consume(false), true, comparisons)
    val offerer = new Thread(() => {
      try assertTrue(clue, q.offer(earlier))
      catch {
        case t: Throwable =>
          val _ = recordLeaderFailure(failure, t)
      } finally offerReturned.countDown()
    })
    val threads = Array[Thread](first, replacement, offerer)
    threads.foreach(_.setDaemon(true))
    firstConsumer.set(first)
    nextConsumer.set(replacement)

    var interrupted = false
    def remember(t: Throwable): Unit = {
      if (t.isInstanceOf[InterruptedException]) interrupted = true
      val _ = recordLeaderFailure(failure, t)
    }
    def cleanup(action: => Unit): Unit =
      try action
      catch { case t: Throwable => remember(t) }

    try {
      assertNotSame(clue, first, replacement)
      assertTrue(clue, first == replacement && replacement == first)
      assertTrue(clue, q.offer(older))
      first.start()
      awaitPhase(readOld, "initial consumer did not read the old head")
      awaitPark(first, Thread.State.TIMED_WAITING)

      // The offer holds the queue lock while comparing the two distinct delays.
      // Queue the replacement on that lock before the offer signals the old leader.
      offerer.start()
      awaitPhase(comparing, "earlier offer did not compare the heads")
      replacement.start()
      awaitPark(replacement, Thread.State.WAITING)
      releaseOffer.countDown()
      awaitPhase(offerReturned, "earlier offer did not return")

      awaitPhase(nextReadNew, "replacement did not read the new head")
      awaitPark(replacement, Thread.State.TIMED_WAITING)
      // Reading this head requires the initial consumer to pass its old cleanup.
      awaitPhase(
        firstReadNew,
        "old leader did not return from its first delay wait"
      )
      assertEquals(
        clue + ": stale consumer invoked the replacement's equals",
        0,
        comparisons.get()
      )
      if (!timed) awaitPark(first, Thread.State.WAITING)
      assertSame(clue, earlier, q.peek())
    } catch { case t: Throwable => remember(t) }
    finally {
      stopping.set(true)
      cleanup(releaseOffer.countDown())
      threads.foreach { thread =>
        cleanup(if (thread.isAlive()) thread.interrupt())
      }
      val deadline = System.nanoTime() + MILLISECONDS.toNanos(MEDIUM_DELAY_MS)
      threads.foreach { thread =>
        cleanup {
          val nanos = deadline - System.nanoTime()
          if (thread.isAlive() && nanos > 0L)
            thread.join(NANOSECONDS.toMillis(nanos).max(1L))
          assertFalse(
            clue + ": worker still alive: " + thread.getName(),
            thread.isAlive()
          )
        }
      }
      if (interrupted) Thread.currentThread().interrupt()
    }
    checkFailure()
    assertEquals(clue + ": interrupted consumers", 2, stoppedConsumers.get())
  }

  /* drainTo(c) empties queue into another collection c */
  @Test def testDrainTo(): Unit = {
    val q = new DelayQueue[PDelay]()
    val elems = new Array[PDelay](SIZE)
    for (i <- 0 until SIZE) {
      elems(i) = new PDelay(i)
      q.add(elems(i))
    }
    val l = new ArrayList[PDelay]()
    q.drainTo(l)
    mustEqual(0, q.size())
    for (i <- 0 until SIZE) mustEqual(elems(i), l.get(i))
    q.add(elems(0))
    q.add(elems(1))
    assertFalse(q.isEmpty())
    assertTrue(q.contains(elems(0)))
    assertTrue(q.contains(elems(1)))
    l.clear()
    q.drainTo(l)
    mustEqual(0, q.size())
    mustEqual(2, l.size())
    for (i <- 0 until 2) mustEqual(elems(i), l.get(i))
  }

  @Test def testDrainToUsesTargetIdentity(): Unit = {
    val q = new DelayQueueTest.EqualQueue
    val sink = new DelayQueueTest.EqualQueue
    val item = new PDelay(1)
    assertNotSame(q, sink)
    assertTrue(sink.equals(q))
    q.add(item)

    assertEquals(1, q.drainTo(sink, 1))
    assertTrue(q.isEmpty())
    assertSame(item, sink.poll())
    assertTrue(sink.isEmpty())
  }

  /* drainTo empties queue */
  @Test def testDrainToWithActivePut(): Unit = {
    val q = populatedQueue(SIZE)
    val t = new Thread(new CheckedRunnable {
      override def realRun(): Unit = q.put(new PDelay(SIZE + 1))
    })

    t.start()
    val l = new ArrayList[PDelay]()
    q.drainTo(l)
    assertTrue(l.size() >= SIZE)
    t.join()
    assertTrue(q.size() + l.size() >= SIZE)
  }

  /* drainTo(c, n) empties first min(n, size) elements of queue into c */
  @Test def testDrainToN(): Unit = {
    for (i <- 0 until SIZE + 2) {
      val q = populatedQueue(SIZE)
      val l = new ArrayList[PDelay]()
      q.drainTo(l, i)
      val k = if (i < SIZE) i else SIZE
      mustEqual(SIZE - k, q.size())
      mustEqual(k, l.size())
    }
  }

  /* remove(null), contains(null) always return false */
  @Test def testNeverContainsNull(): Unit = {
    val q: Collection[_] = populatedQueue(SIZE)
    assertFalse(q.contains(null))
    assertFalse(q.remove(null))
  }
}
