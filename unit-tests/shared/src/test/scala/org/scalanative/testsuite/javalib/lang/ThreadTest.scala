// Ported, with thanks & gratitude, from Scala.js
// 2020-09-20
// Scala.js Repository Info
//   commit: 9dc4d5b36ff2b2a3dfe2e91d5c6b1ef6d10d3e51
//   commit date: 2018-10-11
//
// Slightly modified for Scala Native.

package org.scalanative.testsuite.javalib.lang

import java.lang._
import java.util.concurrent.{Executors, FutureTask}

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

  @Test def currentThreadGetStackTrace(): Unit = {
    val trace = Thread.currentThread().getStackTrace()
    if (executingInScalaNative) {
      assertEquals(trace.length, 0)
    }
  }

  @deprecated
  @Test def getId(): Unit = {
    val id = Thread.currentThread().getId
    if (isMultithreadingEnabled) assertTrue(id >= 0)
    else assertEquals(0, id)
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
    val start = System.currentTimeMillis()
    Thread.sleep(sleepForMillis)
    val elapsedMillis = System.currentTimeMillis() - start
    assertTrue("Slept for less then expected", elapsedMillis >= sleepForMillis)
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
    def readHandlers(
        thread: Thread
    ): (ThreadGroup, Thread.UncaughtExceptionHandler) =
      (thread.getThreadGroup(), thread.getUncaughtExceptionHandler())

    // The test runner may install its own handler. Read the default on a
    // fresh worker, or an unstarted Thread when multithreading is disabled.
    val (freshGroup, freshHandler) =
      if (isMultithreadingEnabled) {
        val observed =
          new FutureTask[(ThreadGroup, Thread.UncaughtExceptionHandler)](() =>
            readHandlers(Thread.currentThread())
          )
        val reader = new Thread(observed, "jsr166-uncaught-handler-reader")
        reader.setDaemon(true)
        reader.start()
        try {
          reader.join(5000L)
          assertFalse(
            "uncaught-handler reader did not terminate",
            reader.isAlive()
          )
          assertTrue("uncaught-handler reader did not run", observed.isDone())
          observed.get()
        } finally {
          if (reader.isAlive()) {
            reader.interrupt()
            reader.join(5000L)
          }
        }
      } else readHandlers(new Thread())
    assertNotNull(freshGroup)
    assertSame(freshGroup, freshHandler)

    // Keep the existing set/clear checks and restore the runner's handler.
    val current = Thread.currentThread()
    val eh = new MyHandler()
    val prevEh = current.getUncaughtExceptionHandler()
    val tg = current.getThreadGroup()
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
    // Only an installed JVM security manager can justify this denial.
    val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
    val eh = new MyHandler()
    try {
      Thread.setDefaultUncaughtExceptionHandler(eh)
      try assertSame("1", eh, Thread.getDefaultUncaughtExceptionHandler())
      finally Thread.setDefaultUncaughtExceptionHandler(defaultHandler)
    } catch {
      case denied: SecurityException => checkSecurityManagerDenial(denied)
    }
    assertSame(defaultHandler, Thread.getDefaultUncaughtExceptionHandler())
  }

  @Test def getContextClassLoader(): Unit = {
    val cl = Thread.currentThread().getContextClassLoader()
    assertTrue(cl != null)
  }

}
