// Ported, with thanks & gratitude, from Scala.js
// 2020-09-20
// Scala.js Repository Info
//   commit: 9dc4d5b36ff2b2a3dfe2e91d5c6b1ef6d10d3e51
//   commit date: 2018-10-11
//
// Slightly modified for Scala Native.

package org.scalanative.testsuite.javalib.lang

import java.lang._
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.LockSupport
import java.util.concurrent.{CountDownLatch, Executors, FutureTask, TimeUnit}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.Platform._

import scala.scalanative.junit.utils.AssumesHelper._

class ThreadTest {

  @Test def getNameAndSetName(): Unit = {
    val t = Thread.currentThread()
    val originalName = t.getName()
    val newName = "foo"
    assertNotEquals(newName, originalName) // default name of the main thread
    t.setName(newName)
    try assertEquals(newName, t.getName())
    // don't pollute the rest of the world with this test
    finally t.setName(originalName)
    assertEquals(originalName, t.getName())
  }

  private def assertStartsInThreadTest(
      trace: Array[StackTraceElement]
  ): Unit = {
    val text = trace.mkString("\n")
    assertTrue(text, trace.length > 1)
    assertEquals("java.lang.Thread", trace(0).getClassName())
    assertEquals("getStackTrace", trace(0).getMethodName())
    assertTrue(
      text,
      trace(1).getClassName().startsWith(classOf[ThreadTest].getName())
    )
  }

  @noinline @Test def currentThreadGetStackTrace(): Unit = {
    assumeSupportsStackTraces()
    val trace = Thread.currentThread().getStackTrace()
    assertStartsInThreadTest(trace)
    assertEquals("currentThreadGetStackTrace", trace(1).getMethodName())
  }

  @noinline private def captureStackTrace(
      trace: AtomicReference[Array[StackTraceElement]]
  ): Unit = trace.set(Thread.currentThread().getStackTrace())

  @Test def getStackTraceOfUnstartedAndTerminatedThread(): Unit = {
    assumeMultithreadingIsEnabled()
    val own = new AtomicReference[Array[StackTraceElement]]()
    val thread = new Thread(() => captureStackTrace(own))
    assertEquals(0, thread.getStackTrace().length)
    thread.start()
    thread.join()
    assertEquals(0, thread.getStackTrace().length)

    assumeSupportsStackTraces()
    assertStartsInThreadTest(own.get())
  }

  @Test def getStackTraceOfOtherLiveThread(): Unit = {
    assumeNotJVMCompliant()
    assumeMultithreadingIsEnabled()

    val running, release = new CountDownLatch(1)
    val thread = new Thread(() => {
      running.countDown()
      release.await()
    })
    thread.setDaemon(true)
    thread.start()
    try {
      assertTrue(running.await(10, TimeUnit.SECONDS))
      assertEquals(0, thread.getStackTrace().length)
      assertTrue(thread.isAlive())
    } finally release.countDown()
    thread.join(10000)
    assertFalse(thread.isAlive())
  }

  private def awaitState(thread: Thread, expected: Thread.State): Unit = {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
    while (thread.getState() != expected && System.nanoTime() < deadline)
      Thread.sleep(1)
    assertEquals(expected, thread.getState())
  }

  @Test def notifiedThreadSharingItsGetIdIsBlocked(): Unit = {
    assumeMultithreadingIsEnabled()

    class SameIdThread(task: Runnable) extends Thread(task) {
      setDaemon(true)
      override def getId(): scala.Long = scala.Long.MaxValue
    }
    val lock = new Object
    val running, release = new CountDownLatch(1)
    val waiter = new SameIdThread(() => lock.synchronized(lock.wait()))
    val other = new SameIdThread(() => {
      running.countDown()
      release.await()
    })
    waiter.start()
    other.start()
    try {
      assertTrue(running.await(10, TimeUnit.SECONDS))
      awaitState(waiter, Thread.State.WAITING)
      lock.synchronized {
        lock.notify()
        awaitState(waiter, Thread.State.BLOCKED)
      }
    } finally release.countDown()
    waiter.join(10000)
    other.join(10000)
    assertFalse(waiter.isAlive())
    assertFalse(other.isAlive())
  }

  @Test def startWhileHoldingMonitorTakenByGetId(): Unit = {
    assumeMultithreadingIsEnabled()

    val started = new CountDownLatch(1)
    val thread = new Thread(() => started.countDown()) {
      override def getId(): scala.Long = this.synchronized(super.getId())
    }
    thread.setDaemon(true)
    val start = new FutureTask[Unit](() =>
      thread.synchronized {
        thread.start()
        assertTrue(started.await(10, TimeUnit.SECONDS))
      }
    )
    val starter = new Thread(start)
    starter.setDaemon(true)
    starter.start()
    start.get(20, TimeUnit.SECONDS)
    thread.join(10000)
    assertFalse(thread.isAlive())
  }

  @deprecated
  @Test def getId(): Unit = {
    val id = Thread.currentThread().getId
    if (isMultithreadingEnabled) assertTrue(id >= 0)
    else assertEquals(0, id)
  }

  @deprecated
  @Test def threadIdsAreUniqueUnderConcurrentCreation(): Unit = {
    assumeMultithreadingIsEnabled()
    val perCreator = 2000
    val ids = java.util.concurrent.ConcurrentHashMap.newKeySet[Long]()
    val creators = Array.fill(4)(new Thread(() => {
      var i = 0
      while (i < perCreator) { ids.add(new Thread().getId()); i += 1 }
    }))
    creators.foreach(_.start())
    creators.foreach(_.join())
    assertEquals(4 * perCreator, ids.size())
  }

  @Test def interruptExistAndTheStatusIsProperlyReflected(): Unit = {
    val t = Thread.currentThread()
    assertFalse(t.isInterrupted())
    assertFalse(Thread.interrupted())
    assertFalse(t.isInterrupted())
    t.interrupt()
    assertTrue(t.isInterrupted())
    assertTrue(Thread.interrupted())
    assertFalse(t.isInterrupted())
    assertFalse(Thread.interrupted())
  }

  private def threadGroupWithMaxPriority(priority: Int): ThreadGroup = {
    var parent = Thread.currentThread().getThreadGroup()
    while (parent.getParent() != null) parent = parent.getParent()
    // Only change a private group, never a group owned by the test runner.
    val group = new ThreadGroup(parent, "thread-priority-test")
    group.setMaxPriority(priority)
    assertEquals("test group maximum", priority, group.getMaxPriority())
    group
  }

  @Test def setPriorityRespectsThreadGroupMaximum(): Unit = {
    val group = threadGroupWithMaxPriority(Thread.NORM_PRIORITY)
    val thread = new Thread(group, "unstarted-priority-test")
    assertEquals(Thread.State.NEW, thread.getState())
    thread.setPriority(Thread.NORM_PRIORITY)
    group.setMaxPriority(3)
    assertEquals("new test group maximum", 3, group.getMaxPriority())
    assertEquals(Thread.NORM_PRIORITY, thread.getPriority())

    thread.setPriority(7)
    assertEquals(3, thread.getPriority())
    thread.setPriority(2)
    assertEquals(2, thread.getPriority())
  }

  @Test def setPriorityOfCurrentThread(): Unit = {
    val thread = Thread.currentThread()
    val previous = thread.getPriority()
    try {
      thread.setPriority(Thread.MIN_PRIORITY)
      assertEquals(Thread.MIN_PRIORITY, thread.getPriority())
    } finally thread.setPriority(previous)
    assertEquals(previous, thread.getPriority())
  }

  @Test def setPriorityDoesNotTakeMonitorOfThread(): Unit = {
    assumeMultithreadingIsEnabled()

    val target = new Thread(() => LockSupport.park(), "priority-target")
    target.setDaemon(true)
    target.start()
    val setter = new Thread(() => target.setPriority(Thread.MIN_PRIORITY))
    target.synchronized {
      setter.start()
      setter.join(10000)
      assertFalse(setter.isAlive())
    }
    LockSupport.unpark(target)
  }

  @Test def defaultThreadFactoryRespectsThreadGroupMaximum(): Unit = {
    assumeMultithreadingIsEnabled()

    for ((maximum, expected) <-
          List((Thread.MAX_PRIORITY, Thread.NORM_PRIORITY), (3, 3))) {
      val group = threadGroupWithMaxPriority(maximum)
      val result = new FutureTask[Thread](() =>
        Executors.defaultThreadFactory().newThread(() => ())
      )
      val creator = new Thread(group, result, "priority-factory-creator")
      creator.setDaemon(true)
      creator.start()
      try {
        creator.join(5000L)
        assertFalse("factory creator did not terminate", creator.isAlive())
      } finally {
        if (creator.isAlive()) {
          creator.interrupt()
          creator.join(5000L)
        }
      }

      assertTrue("factory creator did not run the task", result.isDone())
      val worker = result.get()
      assertSame(group, worker.getThreadGroup())
      assertEquals(Thread.State.NEW, worker.getState())
      assertEquals(expected, worker.getPriority())
    }
  }

  @Test def sleepShouldSuspendForAtLeastSpecifiedMillis(): Unit = {
    val sleepForMillis = 10
    val start = System.nanoTime()
    Thread.sleep(sleepForMillis)
    val elapsedNanos = System.nanoTime() - start
    assertTrue(
      s"Slept for $elapsedNanos ns",
      elapsedNanos >= sleepForMillis * 1000000L
    )
  }

  // The OS may time the sleep with a clock adjusted by NTP, unlike nanoTime
  @Test def repeatedSleepIsNeverShorterThanRequested(): Unit = {
    if (isWindows) assumeNotJVMCompliant()
    val sleepForMillis = 100
    val shortest = (1 to 10).map { _ =>
      val start = System.nanoTime()
      Thread.sleep(sleepForMillis)
      System.nanoTime() - start
    }.min
    assertTrue(
      s"Shortest sleep took $shortest ns",
      shortest >= sleepForMillis * 1000000L
    )
  }

  @Test def sleepForMaxMillisDoesNotOverflow(): Unit = {
    assumeMultithreadingIsEnabled()
    val interrupted = new CountDownLatch(1)
    val thread = new Thread(() =>
      try Thread.sleep(scala.Long.MaxValue)
      catch { case _: InterruptedException => interrupted.countDown() }
    )
    thread.start()
    thread.join(100)
    assertTrue("sleep returned early", thread.isAlive())
    thread.interrupt()
    assertTrue("not interrupted", interrupted.await(10, TimeUnit.SECONDS))
    thread.join()
  }

  @Test def sleepShouldSuspendForAtLeastSpecifiedNanos(): Unit = {
    if (isWindows) {
      // Behaviour for Thread.sleep(0, nanos) is not well documented on the JVM
      // when executing on Windows. Local tests have proven that sleep might
      // take undefined amount of time, in multiple cases less then expected.
      // In SN for Windows we assume minimal granuality of sleep to be 1ms
      assumeNotJVMCompliant()
    }
    val sleepForNanos = 500000 // 0.5ms
    val start = System.nanoTime()
    Thread.sleep(0, sleepForNanos)
    val elapsedNanos = System.nanoTime() - start
    assertTrue("Slept for less then expected", elapsedNanos >= sleepForNanos)
  }

  @Test def contendedMonitorEnterReportsBlocked(): Unit = {
    assumeMultithreadingIsEnabled()
    val lock = new Object
    val t = new Thread(() => lock.synchronized {})
    lock.synchronized {
      t.start()
      // Let the spin reach its sleep backoff.
      Thread.sleep(100)
      val deadline = System.currentTimeMillis() + 10000
      var state = t.getState()
      while (state != Thread.State.BLOCKED &&
          System.currentTimeMillis() < deadline) {
        Thread.sleep(10)
        state = t.getState()
      }
      assertEquals(Thread.State.BLOCKED, state)
    }
    t.join()
  }

  // Ported from JSR-166
  class MyHandler extends Thread.UncaughtExceptionHandler {
    override def uncaughtException(t: Thread, e: Throwable) = {
      e.printStackTrace()
    }
  }

  /** getUncaughtExceptionHandler returns ThreadGroup unless set, otherwise
   *  returning value of last setUncaughtExceptionHandler.
   */
  @Test def testGetAndSetUncaughtExceptionHandler(): Unit = {
    // these must be done all at once to avoid state
    // dependencies across tests
    val current = Thread.currentThread()
    val eh = new MyHandler()
    val prevEh = current.getUncaughtExceptionHandler()
    // Scala Native test are running in ExecutionContext that sets up custom uncought exception handler
    val tg = current.getThreadGroup()
    // assertSame(tg, current.getUncaughtExceptionHandler())
    try {
      current.setUncaughtExceptionHandler(eh)
      try assertSame(eh, current.getUncaughtExceptionHandler())
      finally current.setUncaughtExceptionHandler(null)
      assertSame(tg, current.getUncaughtExceptionHandler())
    } finally {
      current.setUncaughtExceptionHandler(prevEh)
      assertSame(prevEh, current.getUncaughtExceptionHandler())
    }
  }

  /** getDefaultUncaughtExceptionHandler returns value of last
   *  setDefaultUncaughtExceptionHandler.
   */
  @deprecated
  @Test def testGetAndSetDefaultUncaughtExceptionHandler(): Unit = {
    assertNull(Thread.getDefaultUncaughtExceptionHandler())
    // failure due to SecurityException is OK.
    // Would be nice to explicitly test both ways, but cannot yet.
    val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
    val eh = new MyHandler()
    try {
      Thread.setDefaultUncaughtExceptionHandler(eh)
      try assertSame("1", eh, Thread.getDefaultUncaughtExceptionHandler())
      finally Thread.setDefaultUncaughtExceptionHandler(defaultHandler)
    } catch {
      case ok: SecurityException =>
      // assertNotNull(System.getSecurityManager())
    }
    assertSame(defaultHandler, Thread.getDefaultUncaughtExceptionHandler())
  }

  @Test def getContextClassLoader(): Unit = {
    val cl = Thread.currentThread().getContextClassLoader()
    assertTrue(cl != null)
  }

}
