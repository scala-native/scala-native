package scala.scalanative.runtime

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths}
import java.util.concurrent.{CountDownLatch, FutureTask, TimeUnit}

import org.junit.Assert._
import org.junit.Assume.assumeTrue
import org.junit.{BeforeClass, Test}

import scala.scalanative.junit.utils.AssumesHelper
import scala.scalanative.meta.LinktimeInfo.{isApple, isLinux, isWindows}
import scala.scalanative.posix.pthread.pthread_self
import scala.scalanative.posix.sys.types.pthread_t
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows.HandleApi.Handle
import scala.scalanative.windows.ProcessThreadsApi.GetCurrentThread
import scala.scalanative.windows.WinBaseApi.LocalFree

object NativeThreadNameTest {
  @BeforeClass def checkRuntime(): Unit =
    AssumesHelper.assumeMultithreadingIsEnabled()

  @extern object windows {
    def GetThreadDescription(
        thread: Handle,
        name: Ptr[Ptr[CChar16]]
    ): CInt = extern
  }

  @extern object apple {
    def pthread_getname_np(
        thread: pthread_t,
        name: CString,
        length: CSize
    ): CInt = extern
  }

  private val MaxNameLength =
    if (isLinux) 15
    else if (isApple) 63
    else Int.MaxValue

  private def assumeNativeNameIsReadable(): Unit = {
    val isReadable =
      if (isWindows) true
      else if (isApple) true
      else isLinux
    assumeTrue("Reads names on Windows, macOS and Linux only", isReadable)
  }

  private def currentNativeName(): String =
    if (isWindows) {
      val name = stackalloc[Ptr[CChar16]]()
      val status =
        windows.GetThreadDescription(GetCurrentThread(), name)
      assertTrue(s"GetThreadDescription: $status", status >= 0)
      try fromCWideString(!name, StandardCharsets.UTF_16LE)
      finally LocalFree(!name)
    } else if (isApple) {
      val name = stackalloc[CChar](64)
      assertEquals(
        0,
        apple.pthread_getname_np(pthread_self(), name, 64.toUSize)
      )
      fromCString(name, StandardCharsets.UTF_8)
    } else if (isLinux) {
      val tid = NativeThread.currentNativeThread.osThreadId
      val comm = Files.readAllBytes(Paths.get(s"/proc/self/task/$tid/comm"))
      new String(comm, StandardCharsets.UTF_8).stripSuffix("\n")
    } else throw new UnsupportedOperationException()

  /** Result of `task` on a new thread, given to `afterStart` meanwhile. */
  private def onThread[T](name: String, afterStart: Thread => Unit = _ => ())(
      task: => T
  ): T = {
    val future = new FutureTask[T](() => task)
    val thread = new Thread(future, name)
    thread.start()
    afterStart(thread)
    future.get(60, TimeUnit.SECONDS)
  }

  private def await(latch: CountDownLatch): Unit =
    assertTrue(latch.await(30, TimeUnit.SECONDS))
}

class NativeThreadNameTest {
  import NativeThreadNameTest._

  private def assertStartsWithName(expected: String, name: String): Unit = {
    assumeNativeNameIsReadable()
    assertEquals(expected, onThread(name)(currentNativeName()))
  }

  @Test def namesStartedThread(): Unit = {
    assertStartsWithName("sn-worker", "sn-worker")
    assertStartsWithName("", "")
  }

  @Test def cutsLongNamesBetweenCharacters(): Unit = {
    val name = "x" * 100
    assertStartsWithName(name.take(MaxNameLength), name)

    // The two byte characters start at odd offsets, both limits are odd
    val wide = "x" + "\u0119" * 100
    assertStartsWithName(wide.take(1 + (MaxNameLength - 1) / 2), wide)
    val shifted = "\u0119" * 100
    assertStartsWithName(shifted.take(MaxNameLength / 2), shifted)
  }

  @Test def renamesCurrentThread(): Unit = {
    assumeNativeNameIsReadable()
    val name = onThread("original") {
      Thread.currentThread().setName("renamed")
      currentNativeName()
    }
    assertEquals("renamed", name)
  }

  @Test def renamesCurrentThreadWhenGetIdThrows(): Unit = {
    assumeNativeNameIsReadable()
    @volatile var isRunning = false
    val name = new FutureTask[String](() => {
      isRunning = true
      Thread.currentThread().setName("renamed")
      currentNativeName()
    })
    val thread = new Thread(name, "original") {
      override def getId(): Long =
        if (isRunning) throw new IllegalStateException() else super.getId()
    }
    thread.start()
    assertEquals("renamed", name.get(60, TimeUnit.SECONDS))
    thread.join(10000)
    assertFalse(thread.isAlive())
  }

  @Test def namesThreadWithGetIdOfMainThread(): Unit = {
    assumeNativeNameIsReadable()
    val name = new FutureTask[String](() => currentNativeName())
    val thread = new Thread(name, "sn-worker") {
      override def getId(): Long = 0L
    }
    // Not the test thread, whose identity a wrong start would replace
    val started = onThread("starter") {
      thread.start()
      name.get(10, TimeUnit.SECONDS)
    }
    assertEquals("sn-worker", started)
    thread.join(10000)
    assertFalse(thread.isAlive())
  }

  @Test def renamesOtherThread(): Unit = {
    assumeNativeNameIsReadable()
    val running, renamed = new CountDownLatch(1)
    def rename(thread: Thread): Unit = {
      await(running)
      thread.setName("by-other")
      renamed.countDown()
    }
    val name = onThread("original", rename) {
      running.countDown()
      await(renamed)
      currentNativeName()
    }
    // macOS can only name the current thread
    assertEquals(if (isApple) "original" else "by-other", name)
  }

  @Test def renamesStartingThread(): Unit = if (!isApple) {
    assumeNativeNameIsReadable()
    for (i <- 0 until 500) {
      val renamed = new CountDownLatch(1)
      def rename(thread: Thread): Unit = {
        thread.setName(s"new-$i")
        renamed.countDown()
      }
      val name = onThread("original", rename) {
        await(renamed)
        currentNativeName()
      }
      assertEquals(s"new-$i", name)
    }
  }

  @Test def setNameOfUnstartedAndTerminatedThread(): Unit = {
    assumeNativeNameIsReadable()
    val name = new FutureTask[String](() => currentNativeName())
    val thread = new Thread(name, "initial")
    thread.setName("unstarted")
    thread.start()
    assertEquals("unstarted", name.get(60, TimeUnit.SECONDS))
    thread.join()
    thread.setName("terminated")
    assertEquals("terminated", thread.getName())
  }

  @Test def setNameRacingTermination(): Unit =
    for (i <- 0 until 200) {
      val thread = new Thread(() => ())
      thread.start()
      thread.setName(s"race-$i")
      thread.join()
      assertEquals(s"race-$i", thread.getName())
    }
}
