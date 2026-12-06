package org.scalanative.testsuite.javalib.lang

import java.io.{File, PrintStream}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{BeforeClass, Test}

import org.scalanative.testsuite.utils.Platform

class StackOverflowTest {
  // Simple 1 + stackoverflow() would be optimized to be tail recursive(!?) by LLVM
  @noinline()
  @Platform.nooptimize
  def stackoverflow(): Int = 1 + stackoverflow()

  @Test def catchStackOverflowError(): Unit = {
    assertThrows(classOf[StackOverflowError], () => stackoverflow())
  }

  // To enusre the stack overflow guards are correctly restored
  @Test def catchStackOverflowErrorTwice(): Unit = {
    assertThrows(classOf[StackOverflowError], () => stackoverflow())
    assertThrows(classOf[StackOverflowError], () => stackoverflow())
  }

  @Test def entersFinallyBlocks(): Unit = {
    var visited = false

    assertThrows(
      classOf[StackOverflowError],
      () =>
        try stackoverflow()
        finally { visited = true }
    )
    assertTrue("finally block not visited", visited)
  }

  @Test def exitsMonitors(): Unit = {
    val devNull = new PrintStream(
      new File(if (Platform.isWindows) "NUL" else "/dev/null")
    )
    // println uses synchronized blocks (recursively)
    @noinline()
    @Platform.nooptimize
    def stackoverflow(): Int = {
      devNull.println(".")
      1 + stackoverflow()
    }
    assertThrows(classOf[StackOverflowError], () => stackoverflow())
    assertFalse(Thread.holdsLock(devNull))
  }

  @Test def catchStackOverflowErrorInThread(): Unit = inThreadAwait(() =>
    assertThrows(classOf[StackOverflowError], () => stackoverflow())
  )

  @Test def catchStackOverflowErrorTwiceInThread(): Unit = inThreadAwait(() => {
    assertThrows(classOf[StackOverflowError], () => stackoverflow())
    assertThrows(classOf[StackOverflowError], () => stackoverflow())
  })

  @Test def catchStackOverflowErrorInConcurrentThreads(): Unit = {
    assumeTrue("requires multithreading", Platform.isMultithreadingEnabled)
    val failures = new java.util.concurrent.ConcurrentLinkedQueue[Throwable]()
    val threads = Seq.fill(4)(new Thread(() => {
      assertThrows(classOf[StackOverflowError], () => stackoverflow())
      assertThrows(classOf[StackOverflowError], () => stackoverflow())
      ()
    }))
    threads.foreach { t =>
      t.setUncaughtExceptionHandler((_, ex) => failures.add(ex))
      t.start()
    }
    threads.foreach(_.join())
    if (!failures.isEmpty()) throw failures.peek()
  }

  @Test def entersFinallyBlocksInThread(): Unit = inThreadAwait(() => {
    var visited = false

    assertThrows(
      classOf[StackOverflowError],
      () =>
        try stackoverflow()
        finally { visited = true }
    )
    assertTrue("finally block not visited", visited)
  })

  @Test def exitsMonitorsInThread(): Unit = inThreadAwait(() => {
    val devNull = new PrintStream(
      new File(if (Platform.isWindows) "NUL" else "/dev/null")
    )
    @noinline()
    @Platform.nooptimize
    def stackoverflow(): Int = {
      // println uses synchronized blocks (recursively)
      devNull.println(".")
      1 + stackoverflow()
    }
    assertThrows(classOf[StackOverflowError], () => stackoverflow())
    assertFalse(Thread.holdsLock(devNull))
  })

  private def inThreadAwait(task: Runnable): Unit = {
    assumeTrue("requires multithreading", Platform.isMultithreadingEnabled)
    val failure = new java.util.concurrent.atomic.AtomicReference[Throwable]()
    val t = new Thread(task)
    t.setUncaughtExceptionHandler((_, ex) => failure.set(ex))
    t.start()
    t.join()
    if (failure.get() != null) throw failure.get()
  }

}
