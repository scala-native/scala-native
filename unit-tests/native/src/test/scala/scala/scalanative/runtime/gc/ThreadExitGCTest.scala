package scala.scalanative.runtime.gc

import org.junit.Assert._
import org.junit.Assume.assumeTrue
import org.junit.Test

import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.unsafe._

class ThreadExitGCTest {
  @Test def collectAfterThreadCalledExitThread(): Unit = {
    assumeTrue("requires Windows", LinktimeInfo.isWindows)
    assumeTrue("requires multithreading", LinktimeInfo.isMultithreadingEnabled)
    assertEquals(0, ThreadExitGCTest.collectAfterExitThread(4))
    System.gc()
  }
}

@extern
private object ThreadExitGCTest {
  @blocking
  @name("scalanative_test_collect_after_exit_thread")
  def collectAfterExitThread(threads: CInt): CInt = extern
}
