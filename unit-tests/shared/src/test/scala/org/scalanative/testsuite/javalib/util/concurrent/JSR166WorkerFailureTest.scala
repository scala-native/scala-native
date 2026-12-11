package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.{ExecutionException, FutureTask}

import org.junit.Assert.{
  assertEquals, assertFalse, assertSame, assertThrows, assertTrue
}
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper.assumeMultithreadingIsEnabled

/** Independent Scala Native regressions, written 2026-12-04 under this
 *  project's Apache-2.0 license; these are not upstream TCK cases.
 */
class JSR166WorkerFailureTest {
  @Test def rethrowFirstWorkerFailureOnce(): Unit = {
    assumeMultithreadingIsEnabled()
    val fixture = new JSR166Test {}
    val first = new AssertionError("first worker failure")
    val later = new IllegalStateException("later worker failure")

    // The Future catches the worker's error, just as an executor can. Its
    // completion alone must not hide the failure from the JUnit test thread.
    val task =
      new FutureTask[Void](fixture.checkedRunnable(() => throw first), null)
    fixture.awaitTermination(fixture.newStartedThread(task))
    val captured =
      assertThrows(classOf[ExecutionException], () => task.get(0, MILLISECONDS))
    assertSame(first, captured.getCause)

    fixture.threadRecordFailure(later)
    val current = Thread.currentThread()
    try {
      current.interrupt()
      assertTrue(current.isInterrupted())
      val reported =
        assertThrows(
          classOf[AssertionError],
          () => fixture.rethrowWorkerFailure()
        )
      assertSame(first, reported)
      assertFalse(current.isInterrupted())
    } finally {
      val _ = Thread.interrupted()
    }
    fixture.rethrowWorkerFailure()
  }

  @Test def rejectsAndClearsMainThreadInterrupt(): Unit = {
    assumeMultithreadingIsEnabled()
    val fixture = new JSR166Test {}
    val current = Thread.currentThread()
    try {
      current.interrupt()
      assertTrue(current.isInterrupted())
      val reported =
        assertThrows(
          classOf[AssertionError],
          () => fixture.rethrowWorkerFailure()
        )
      assertEquals("interrupt status set in main thread", reported.getMessage())
      assertFalse(current.isInterrupted())
      fixture.rethrowWorkerFailure()
    } finally {
      val _ = Thread.interrupted()
    }
  }

  @Test def rethrowCheckedExceptionsAndPreserveOtherCauses(): Unit = {
    val fixture = new JSR166Test {}
    val checked = new Exception("checked")
    fixture.threadRecordFailure(checked)
    val reported =
      assertThrows(classOf[Exception], () => fixture.rethrowWorkerFailure())
    assertSame(checked, reported)

    val other = new Throwable("neither Error nor Exception")
    fixture.threadRecordFailure(other)
    val wrapped =
      assertThrows(
        classOf[AssertionError],
        () => fixture.rethrowWorkerFailure()
      )
    assertSame(other, wrapped.getCause)
  }
}
