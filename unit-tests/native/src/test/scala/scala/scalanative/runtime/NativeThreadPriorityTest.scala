package scala.scalanative.runtime

import java.util.concurrent.{CountDownLatch, FutureTask}

import org.junit.Assert._
import org.junit.{BeforeClass, Test}

import scala.scalanative.junit.utils.AssumesHelper
import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.posix.pthread._
import scala.scalanative.posix.sched._
import scala.scalanative.posix.schedOps._
import scala.scalanative.unsafe._

object NativeThreadPriorityTest {
  @BeforeClass def checkRuntime(): Unit =
    AssumesHelper.assumeMultithreadingIsEnabled()
}

class NativeThreadPriorityTest {

  private def assertNativePriority(expected: (CInt, CInt) => CInt): Unit =
    if (!isWindows) {
      val policy = stackalloc[CInt]()
      val param = stackalloc[sched_param]()
      assertEquals(0, pthread_getschedparam(pthread_self(), policy, param))
      val min = sched_get_priority_min(!policy)
      val max = sched_get_priority_max(!policy)
      assertEquals(expected(min, max), param.priority)
    }

  private def assertSetsMaxPriority(): Unit = {
    val thread = Thread.currentThread()
    val previous = thread.getPriority()
    thread.setPriority(Thread.MAX_PRIORITY)
    try assertNativePriority((_, max) => max)
    finally thread.setPriority(previous)
  }

  private def onThread(priority: Int)(task: => Unit): Thread = {
    // Thread.start sets the priority when the thread is already running
    val started = new CountDownLatch(1)
    val future = new FutureTask[Unit](() => { started.await(); task })
    val thread = new Thread(future)
    thread.setPriority(priority)
    thread.start()
    started.countDown()
    future.get()
    thread.join()
    thread
  }

  // The test runner uses the main thread
  @Test def ofMainThread(): Unit = assertSetsMaxPriority()

  @Test def ofStartedThread(): Unit =
    onThread(Thread.NORM_PRIORITY)(assertSetsMaxPriority())

  // The system can give the pthread_t of an exited thread to a new one
  @Test def ofTerminatedThread(): Unit = {
    var terminated = onThread(Thread.MIN_PRIORITY)(())
    for (_ <- 0 until 200) {
      Thread.sleep(1)
      terminated = onThread(Thread.MIN_PRIORITY) {
        terminated.setPriority(Thread.MAX_PRIORITY)
        assertNativePriority((min, _) => min)
      }
    }
  }
}
