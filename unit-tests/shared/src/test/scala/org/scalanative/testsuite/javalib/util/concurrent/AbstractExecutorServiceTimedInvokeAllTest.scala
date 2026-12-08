// SPDX-License-Identifier: Apache-2.0
// Part of Scala Native. See LICENSE.md for the Apache License, Version 2.0.

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.TimeUnit.NANOSECONDS
import java.util.concurrent.{
  AbstractExecutorService, Callable, FutureTask, RunnableFuture, TimeUnit
}
import java.util.{Collections, List => JList}

import scala.collection.mutable.ListBuffer

import org.junit.Assert._
import org.junit.Test

class AbstractExecutorServiceTimedInvokeAllTest {
  private final class RecordingExecutor(onCancel: Int => Unit = _ => ())
      extends AbstractExecutorService {
    val cancelRequests = ListBuffer.empty[Boolean]
    var executeCalls = 0
    private var stopped = false

    override protected def newTaskFor[T](
        callable: Callable[T]
    ): RunnableFuture[T] = new FutureTask[T](callable) {
      override def cancel(mayInterruptIfRunning: Boolean): Boolean = {
        cancelRequests += mayInterruptIfRunning
        onCancel(cancelRequests.size)
        super.cancel(mayInterruptIfRunning)
      }
    }

    override def execute(task: Runnable): Unit = {
      executeCalls += 1
      task.run()
    }

    override def shutdown(): Unit = { stopped = true }

    override def shutdownNow(): JList[Runnable] = {
      shutdown()
      Collections.emptyList[Runnable]()
    }

    override def isShutdown(): Boolean = stopped
    override def isTerminated(): Boolean = stopped

    override def awaitTermination(timeout: Long, unit: TimeUnit): Boolean =
      stopped
  }

  private def taskReturning(value: AnyRef): JList[Callable[AnyRef]] =
    Collections.singletonList[Callable[AnyRef]](() => value)

  @Test def testTimeoutCancellationIsNotRetriedWhenCancelThrows(): Unit = {
    val primary = new IllegalStateException("first cancel")
    val secondary = new IllegalStateException("second cancel")
    val executor = new RecordingExecutor(attempt =>
      throw (if (attempt == 1) primary else secondary)
    )

    try {
      executor.invokeAll(taskReturning(new Object), 0L, NANOSECONDS)
      fail("timed invokeAll returned after cancel threw")
    } catch {
      case thrown: IllegalStateException => assertSame(primary, thrown)
    }
    assertEquals(List(true), executor.cancelRequests.toList)
    assertEquals(0, executor.executeCalls)
  }

}
