package scala.scalanative.runtime.monitor

import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.{CountDownLatch, TimeUnit}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{BeforeClass, Test}

import scala.scalanative.meta.LinktimeInfo

// The lock word holds a 2-bit tag and the contended bit, nothing else: the
// owner of a lightweight lock is recorded in its LockStack, a monitor is
// found through the MonitorTable.
class LightweightLockTest {
  import LightweightLockTest._

  @Test def uncontendedLockIsLightweight(): Unit = {
    val lock = new Object
    assertEquals(LockWord.Tag.Unlocked, state(lock))
    lock.synchronized {
      assertEquals(LockWord.Tag.Lightweight, state(lock))
      assertTrue(Thread.holdsLock(lock))
      lock.synchronized {
        lock.synchronized(assertEquals(LockWord.Tag.Lightweight, state(lock)))
        assertEquals(LockWord.Tag.Lightweight, state(lock))
      }
      assertTrue(Thread.holdsLock(lock))
    }
    assertEquals(LockWord.Tag.Unlocked, state(lock))
    assertFalse(Thread.holdsLock(lock))
  }

  @Test def exceptionReleasesNestedLocks(): Unit = {
    val outer, inner = new Object
    try outer.synchronized(inner.synchronized(throw new RuntimeException))
    catch { case _: RuntimeException => () }
    assertEquals(LockWord.Tag.Unlocked, state(outer))
    assertEquals(LockWord.Tag.Unlocked, state(inner))
    assertLockableByAnotherThread(Seq(outer, inner))
  }

  @Test def deepRecursionStaysLightweight(): Unit = {
    val lock = new Object
    def recurse(depth: Int): Int =
      lock.synchronized {
        assertTrue(Thread.holdsLock(lock))
        if (depth == 0) state(lock) else recurse(depth - 1)
      }
    // Recursion is counted, it takes no room in the lock stack
    assertEquals(
      LockWord.Tag.Lightweight,
      recurse(4 * LockStack.InitialCapacity)
    )
    assertEquals(LockWord.Tag.Unlocked, state(lock))
    assertFalse(Thread.holdsLock(lock))
    assertLockableByAnotherThread(Seq(lock))
  }

  @Test def recursionBelowOtherLocks(): Unit = {
    val outer, inner = new Object
    outer.synchronized {
      inner.synchronized {
        outer.synchronized {
          inner.synchronized {
            assertEquals(LockWord.Tag.Lightweight, state(outer))
            assertEquals(LockWord.Tag.Lightweight, state(inner))
          }
          assertTrue(Thread.holdsLock(inner))
        }
        assertTrue(Thread.holdsLock(outer))
        assertEquals(LockWord.Tag.Lightweight, state(outer))
      }
      assertEquals(LockWord.Tag.Unlocked, state(inner))
      assertTrue(Thread.holdsLock(outer))
      // Waiting inflates a lock entered recursively below another one
      inner.synchronized {
        outer.synchronized {
          outer.wait(1)
          assertEquals(LockWord.Tag.Inflated, state(outer))
        }
        assertTrue(Thread.holdsLock(outer))
      }
    }
    assertFalse(Thread.holdsLock(outer))
    assertLockableByAnotherThread(Seq(outer, inner))
  }

  // The receiver used to be evaluated again for the exit: a receiver that is
  // not a stable value exited another object and stayed in the lock stack.
  @Test def receiverIsEvaluatedOnce(): Unit = {
    var evaluations = 0
    def receiver(): Object = {
      evaluations += 1
      new Object
    }
    receiver().synchronized(())
    assertEquals(1, evaluations)

    val before = MonitorTable.size
    var i = 0
    while (i < 4 * LockStack.InitialCapacity) {
      receiver().synchronized(())
      (new Object).synchronized(())
      i += 1
    }
    val lock = new Object
    lock.synchronized(assertEquals(LockWord.Tag.Lightweight, state(lock)))
    assertEquals(before, MonitorTable.size)
  }

  // The lock stack grows, holding many locks at once inflates none of them
  @Test def nestingDeeperThanTheInitialLockStack(): Unit = {
    val locks = Seq.fill(3 * LockStack.InitialCapacity)(new Object)
    def nest(remaining: List[Object]): Unit = remaining match {
      case Nil =>
        locks.foreach { lock =>
          assertTrue(Thread.holdsLock(lock))
          assertOnlyState(lock)
        }
        assertEquals(LockWord.Tag.Lightweight, state(locks.head))
        assertEquals(LockWord.Tag.Lightweight, state(locks.last))
      case lock :: rest => lock.synchronized(nest(rest))
    }
    nest(locks.toList)
    locks.foreach(lock => assertFalse(Thread.holdsLock(lock)))
    assertLockableByAnotherThread(locks)
  }

  @Test def waitInflatesAndKeepsRecursion(): Unit = {
    val lock = new Object
    lock.synchronized {
      lock.synchronized {
        lock.synchronized {
          lock.wait(1)
          assertEquals(LockWord.Tag.Inflated, state(lock))
          assertTrue(Thread.holdsLock(lock))
        }
        assertTrue(Thread.holdsLock(lock))
      }
      assertTrue(Thread.holdsLock(lock))
    }
    assertFalse(Thread.holdsLock(lock))
    assertLockableByAnotherThread(Seq(lock))
  }

  @Test def notifyOnLightweightLock(): Unit = {
    val lock = new Object
    lock.synchronized {
      lock.notify()
      lock.notifyAll()
      assertEquals(LockWord.Tag.Lightweight, state(lock))
    }
  }

  @Test def nonOwnerCannotWaitOrNotify(): Unit = {
    val lock = new Object
    assertThrows(classOf[IllegalMonitorStateException], () => lock.notify())
    assertThrows(classOf[IllegalMonitorStateException], () => lock.notifyAll())
    assertThrows(classOf[IllegalMonitorStateException], () => lock.wait(1))
    // Lightweight-locked by another thread
    val held = new CountDownLatch(1)
    val release = new CountDownLatch(1)
    val failure = new AtomicReference[Throwable]()
    val owner = worker(failure) {
      lock.synchronized {
        held.countDown()
        release.await(20, TimeUnit.SECONDS)
      }
    }
    owner.start()
    try {
      assertTrue(held.await(20, TimeUnit.SECONDS))
      assertEquals(LockWord.Tag.Lightweight, state(lock))
      assertFalse(Thread.holdsLock(lock))
      assertThrows(classOf[IllegalMonitorStateException], () => lock.notify())
      assertThrows(classOf[IllegalMonitorStateException], () => lock.wait(1))
    } finally release.countDown()
    awaitWorkers(Seq(owner), failure)
  }

  @Test def waitAndNotifyAcrossThreads(): Unit = {
    val lock = new Object
    @volatile var ready = false
    @volatile var signalled = false
    val failure = new AtomicReference[Throwable]()
    val waiter = worker(failure) {
      lock.synchronized {
        ready = true
        lock.notifyAll()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (!signalled && System.nanoTime() < deadline) lock.wait(1000)
        assertTrue("not signalled", signalled)
      }
    }
    lock.synchronized {
      waiter.start()
      val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
      while (!ready && System.nanoTime() < deadline) lock.wait(1000)
      assertTrue("waiter did not start", ready)
      signalled = true
      lock.notifyAll()
    }
    awaitWorkers(Seq(waiter), failure)
    assertOnlyState(lock)
  }

  @Test def contendedLocksKeepMutualExclusion(): Unit = {
    val threads = 8
    val rounds = 2000
    // Each round takes a fresh lock: it starts lightweight and is inflated
    // by whichever thread contends
    val locks = Array.fill(64)(new Object)
    val counters = new Array[Int](locks.length)
    val failure = new AtomicReference[Throwable]()
    val start = new CountDownLatch(1)
    val workers = (0 until threads).map { id =>
      worker(failure) {
        start.await(20, TimeUnit.SECONDS)
        var round = 0
        while (round < rounds) {
          val index = (round + id) % locks.length
          val lock = locks(index)
          lock.synchronized {
            lock.synchronized {
              val seen = counters(index)
              if ((round & 255) == 0) Thread.`yield`()
              counters(index) = seen + 1
            }
            assertOnlyState(lock)
          }
          round += 1
        }
      }
    }
    workers.foreach(_.start())
    start.countDown()
    awaitWorkers(workers, failure)
    assertEquals(threads * rounds, counters.sum)
    locks.foreach { lock =>
      assertOnlyState(lock)
      assertFalse("still locked", LockWord.of(lock).isLightweight)
    }
    assertLockableByAnotherThread(locks.toSeq)
  }

  @Test def staticObjectsUseOnlyStateBits(): Unit = {
    val literal = "lightweight lock test literal"
    val cls = classOf[LightweightLockTest]
    Seq[AnyRef](literal, cls, LightweightLockTest).foreach { obj =>
      obj.synchronized(assertEquals(LockWord.Tag.Lightweight, state(obj)))
      obj.synchronized {
        obj.wait(1)
        assertEquals(LockWord.Tag.Inflated, state(obj))
        BasicMonitor.monitorOf(obj, null).keepInflated()
      }
      assertEquals(LockWord.Tag.Inflated, state(obj))
      obj.synchronized(assertTrue(Thread.holdsLock(obj)))
      assertEquals(LockWord.Tag.Inflated, state(obj))
      exitUntilDeflated(obj)
    }
  }

  // A thread waiting on an object in a loop does not allocate a monitor each time
  @Test def monitorWaitedOnAgainIsKept(): Unit = {
    val lock = new Object
    lock.synchronized(lock.wait(1))
    assertEquals(LockWord.Tag.Unlocked, state(lock))
    lock.synchronized(lock.wait(1))
    assertEquals(LockWord.Tag.Inflated, state(lock))
    val monitor = MonitorTable.lookup(lock, LockStack.hashOf(lock))
    lock.synchronized(lock.wait(1))
    assertSame(monitor, MonitorTable.lookup(lock, LockStack.hashOf(lock)))
    exitUntilDeflated(lock)
    assertHasNoMonitor(lock)
  }

  @Test def idleMonitorIsDeflated(): Unit = {
    val lock = new Object
    lock.synchronized {
      lock.synchronized {
        lock.wait(1)
        assertEquals(LockWord.Tag.Inflated, state(lock))
      }
      // Still entered once
      assertEquals(LockWord.Tag.Inflated, state(lock))
      assertTrue(Thread.holdsLock(lock))
    }
    assertEquals(LockWord.Tag.Unlocked, state(lock))
    assertFalse(Thread.holdsLock(lock))
    assertHasNoMonitor(lock)
    lock.synchronized(assertEquals(LockWord.Tag.Lightweight, state(lock)))
    assertLockableByAnotherThread(Seq(lock))
  }

  @Test def contendedMonitorIsDeflatedOnceQuiet(): Unit = {
    val lock = new Object
    lock.synchronized {
      lock.wait(1)
      BasicMonitor.monitorOf(lock, null).keepInflated()
    }
    // Leaving the block above was the first exit; the owner does not look at
    // the clock before the last of these
    var exits = 1
    while (exits < ObjectMonitor.ExitsPerClockRead - 1) {
      lock.synchronized(assertTrue(Thread.holdsLock(lock)))
      assertEquals(LockWord.Tag.Inflated, state(lock))
      exits += 1
    }
    exitUntilDeflated(lock)
    assertLockableByAnotherThread(Seq(lock))
  }

  @Test def deflationKeepsMutualExclusion(): Unit =
    assertExclusionAcrossDeflation { body =>
      val thread = new Thread(body)
      thread.setDaemon(true)
      thread
    }

  @Test def monitorsOfCollectedObjectsLeaveTheTable(): Unit = {
    assumeTrue(LinktimeInfo.isWeakReferenceSupported)
    val before = MonitorTable.size
    val batches = 40
    val perBatch = 500
    for (_ <- 0 until batches) {
      inflateGarbage(perBatch)
      System.gc()
    }
    def added = MonitorTable.size - before
    // Other tests can have monitors in the table for some time
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
    while (added >= 3 * perBatch && System.nanoTime() < deadline) {
      System.gc()
      inflateGarbage(1)
    }
    // Dropped by the first inflation after a collection: what stays was
    // created since the last but one collection
    assertTrue(
      s"$added of ${batches * perBatch} monitors of dead objects are kept",
      added < 3 * perBatch
    )
  }

  @Test def tableShrinksAfterABurst(): Unit = {
    assumeTrue(LinktimeInfo.isWeakReferenceSupported)
    inflateGarbage(4000)
    val peak = MonitorTable.capacity
    // A collection during the burst may have purged it already
    assumeTrue(s"capacity $peak after the burst", peak >= 2048)
    // Other tests can keep the table full for some time
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
    while (MonitorTable.capacity > peak / 4 && System.nanoTime() < deadline) {
      System.gc()
      inflateGarbage(1) // purges and resizes
    }
    val after = MonitorTable.capacity
    assertTrue(s"capacity $after, $peak after the burst", after <= peak / 4)
  }

  @Test def clonedObjectIsUnlocked(): Unit = {
    val original = new CloneableLock
    original.synchronized {
      val copy = original.copy()
      assertEquals(LockWord.Tag.Unlocked, state(copy))
      assertFalse(Thread.holdsLock(copy))
    }
    original.synchronized(original.wait(1))
    assertEquals(LockWord.Tag.Unlocked, state(original.copy()))
  }
}

object LightweightLockTest {
  private class CloneableLock extends Cloneable {
    def copy(): CloneableLock = clone().asInstanceOf[CloneableLock]
  }

  @BeforeClass def checkRuntime(): Unit =
    assumeTrue(LinktimeInfo.isMultithreadingEnabled)

  @noinline private def inflateGarbage(count: Int): Unit = {
    var i = 0
    while (i < count) {
      val obj = new Object
      // Left inflated: only the purge removes its monitor
      obj.synchronized {
        obj.wait(0, 1)
        BasicMonitor.monitorOf(obj, null).keepInflated()
      }
      i += 1
    }
  }

  // A monitor that was contended is deflated by an exit some time later
  private def exitUntilDeflated(lock: AnyRef): Unit = {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
    while (state(lock) != LockWord.Tag.Unlocked &&
        System.nanoTime() < deadline) {
      var exits = 0
      while (exits < ObjectMonitor.ExitsPerClockRead) {
        lock.synchronized(())
        exits += 1
      }
      Thread.sleep(5)
    }
    assertEquals(LockWord.Tag.Unlocked, state(lock))
    assertHasNoMonitor(lock)
  }

  private def assertHasNoMonitor(lock: AnyRef): Unit =
    assertNull(MonitorTable.lookup(lock, LockStack.hashOf(lock)))

  /** Threads lock, wait on and notify a few shared objects. Contended monitors
   *  are not kept for the duration of the test: they are deflated and inflated
   *  again while the threads run.
   */
  private[monitor] def assertExclusionAcrossDeflation(
      newThread: Runnable => Thread
  ): Unit = {
    val kept = ObjectMonitor.KeptAfterContentionNanos
    ObjectMonitor.KeptAfterContentionNanos = 0L
    try {
      val before = MonitorTable.deflations
      runExclusionAcrossDeflation(newThread)
      val deflations = MonitorTable.deflations - before
      assertTrue(s"only $deflations monitors were deflated", deflations >= 16)
    } finally ObjectMonitor.KeptAfterContentionNanos = kept
  }

  private def runExclusionAcrossDeflation(
      newThread: Runnable => Thread
  ): Unit = {
    val threads = 8
    val rounds = 3000
    val locks = Array.fill(4)(new Object)
    val counters = new Array[Int](locks.length)
    val failure = new AtomicReference[Throwable]()
    val start = new CountDownLatch(1)
    val done = new CountDownLatch(threads)
    val workers = (0 until threads).map { id =>
      newThread { () =>
        try {
          start.await(20, TimeUnit.SECONDS)
          var round = 0
          while (round < rounds) {
            val index = (round + id) % locks.length
            val lock = locks(index)
            lock.synchronized {
              ((round ^ id) & 15) match {
                case 0 => lock.wait(0, 20000)
                case 1 => lock.notifyAll()
                case 2 => lock.synchronized(assertTrue(Thread.holdsLock(lock)))
                case _ => ()
              }
              val seen = counters(index)
              if ((round & 127) == 0) Thread.`yield`()
              counters(index) = seen + 1
              assertOnlyState(lock)
            }
            round += 1
          }
        } catch {
          case error: Throwable =>
            failure.compareAndSet(null, error)
            ()
        } finally done.countDown()
      }
    }
    workers.foreach(_.start())
    start.countDown()
    assertTrue(
      s"workers did not finish, ${done.getCount()} left",
      done.await(120, TimeUnit.SECONDS)
    )
    val error = failure.get()
    if (error != null) throw new AssertionError("monitor worker failed", error)
    assertEquals(threads * rounds, counters.sum)
    locks.foreach(exitUntilDeflated(_))
  }

  private[monitor] def assertOnlyState(obj: AnyRef): Unit = {
    val word = LockWord.of(obj)
    assertTrue(
      s"lock word 0x${word.value.toHexString} has bits outside of the lock state",
      word.hasOnlyStateBits
    )
  }

  // Tag of the lock word, also checks that no other bit is used
  private def state(obj: AnyRef): Int = {
    assertOnlyState(obj)
    LockWord.of(obj).value & LockWord.Tag.Mask
  }

  private def assertLockableByAnotherThread(locks: Seq[AnyRef]): Unit =
    if (LinktimeInfo.isMultithreadingEnabled) {
      val failure = new AtomicReference[Throwable]()
      val thread = worker(failure) {
        locks.foreach { lock =>
          lock.synchronized(assertTrue(Thread.holdsLock(lock)))
        }
      }
      thread.start()
      awaitWorkers(Seq(thread), failure)
    }

  private def worker(failure: AtomicReference[Throwable])(
      body: => Unit
  ): Thread = {
    val thread = new Thread(() => {
      try body
      catch {
        case error: Throwable =>
          failure.compareAndSet(null, error)
          ()
      }
    })
    // A deadlocked worker must not keep the test process alive.
    thread.setDaemon(true)
    thread
  }

  private def awaitWorkers(
      workers: Seq[Thread],
      failure: AtomicReference[Throwable]
  ): Unit = {
    workers.foreach { thread =>
      thread.join(TimeUnit.SECONDS.toMillis(60))
      assertFalse("monitor worker did not finish in time", thread.isAlive())
    }
    val error = failure.get()
    if (error != null) throw new AssertionError("monitor worker failed", error)
  }
}
