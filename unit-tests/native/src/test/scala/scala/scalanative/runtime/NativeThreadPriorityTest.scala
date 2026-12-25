package scala.scalanative.runtime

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

  private def assertSetsMaxPriority(): Unit = if (!isWindows) {
    val thread = Thread.currentThread()
    val previous = thread.getPriority()
    thread.setPriority(Thread.MAX_PRIORITY)
    try {
      val policy = stackalloc[CInt]()
      val param = stackalloc[sched_param]()
      assertEquals(0, pthread_getschedparam(pthread_self(), policy, param))
      assertEquals(sched_get_priority_max(!policy), param.priority)
    } finally thread.setPriority(previous)
  }

  // The test runner uses the main thread
  @Test def ofMainThread(): Unit = assertSetsMaxPriority()

  @Test def ofStartedThread(): Unit = {
    var failure: Throwable = null
    val thread = new Thread(() =>
      try assertSetsMaxPriority()
      catch { case ex: Throwable => failure = ex }
    )
    thread.start()
    thread.join()
    if (failure != null) throw failure
  }
}
