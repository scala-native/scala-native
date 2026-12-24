package scala.scalanative.runtime

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths}
import java.util.concurrent.{CountDownLatch, TimeUnit}

import org.junit.Assert._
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

  // None where the test does not know how to read the name
  private def currentNativeName(): Option[String] =
    if (isWindows) {
      val name = stackalloc[Ptr[CChar16]]()
      val status =
        windows.GetThreadDescription(GetCurrentThread(), name)
      assertTrue(s"GetThreadDescription: $status", status >= 0)
      try Some(fromCWideString(!name, StandardCharsets.UTF_16LE))
      finally LocalFree(!name)
    } else if (isApple) {
      val name = stackalloc[CChar](64)
      assertEquals(
        0,
        apple.pthread_getname_np(pthread_self(), name, 64.toUSize)
      )
      Some(fromCString(name, StandardCharsets.UTF_8))
    } else if (isLinux) {
      val tid = NativeThread.currentNativeThread.osThreadId
      val comm = Files.readAllBytes(Paths.get(s"/proc/self/task/$tid/comm"))
      Some(new String(comm, StandardCharsets.UTF_8).stripSuffix("\n"))
    } else None

  private def assertNativeName(expected: String, actual: Option[String]): Unit =
    actual.foreach(assertEquals(expected, _))
}

class NativeThreadNameTest {
  import NativeThreadNameTest._

  private def nativeNameOfThread(name: String): Option[String] = {
    var result: Option[String] = None
    val thread = new Thread(() => result = currentNativeName(), name)
    thread.start()
    thread.join()
    result
  }

  @Test def namesStartedThread(): Unit = {
    assertNativeName("sn-worker", nativeNameOfThread("sn-worker"))
    assertNativeName("", nativeNameOfThread(""))
  }

  @Test def cutsLongNamesBetweenCharacters(): Unit = {
    val name = "x" * 100
    assertNativeName(name.take(MaxNameLength), nativeNameOfThread(name))

    // The two byte characters start at odd offsets, both limits are odd
    val wide = "x" + "\u0119" * 100
    assertNativeName(
      wide.take(1 + (MaxNameLength - 1) / 2),
      nativeNameOfThread(wide)
    )
    val shifted = "\u0119" * 100
    assertNativeName(
      shifted.take(MaxNameLength / 2),
      nativeNameOfThread(shifted)
    )
  }

  @Test def renamesCurrentThread(): Unit = {
    var result: Option[String] = None
    val thread = new Thread(() => {
      Thread.currentThread().setName("renamed")
      result = currentNativeName()
    })
    thread.start()
    thread.join()
    assertNativeName("renamed", result)
  }

  @Test def renamesOtherThread(): Unit = {
    val renamed = new CountDownLatch(1)
    var result: Option[String] = None
    val thread = new Thread(
      () => {
        assertTrue(renamed.await(30, TimeUnit.SECONDS))
        result = currentNativeName()
      },
      "original"
    )
    thread.start()
    thread.setName("by-other")
    renamed.countDown()
    thread.join()
    // macOS can only name the current thread
    assertNativeName(if (isApple) "original" else "by-other", result)
  }

  @Test def setNameOfUnstartedAndTerminatedThread(): Unit = {
    var result: Option[String] = None
    val thread = new Thread(() => result = currentNativeName(), "initial")
    thread.setName("unstarted")
    thread.start()
    thread.join()
    assertNativeName("unstarted", result)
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
