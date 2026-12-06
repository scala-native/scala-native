package org.scalanative.testsuite.javalib.lang

import java.io.{File, IOException}
import java.lang.ProcessBuilder.Redirect
import java.nio.file.Files
import java.util.concurrent.TimeUnit

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{BeforeClass, Test}

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

import scala.scalanative.junit.utils.AssumesHelper._
import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.unsafe._
import scala.scalanative.windows._

import HandleApi.Handle

object WindowsProcessTest {
  @BeforeClass
  def checkRuntime(): Unit = {
    assumeTrue("Windows only", isWindows)
    assumeSupportsSubprocesses()
  }

  @extern
  private object Kernel32 {
    def GetProcessHandleCount(process: Handle, count: Ptr[DWord]): Boolean =
      extern
  }

  private def handleCount(): Int =
    if (!isWindows) 0
    else {
      val count = stackalloc[DWord]()
      assertTrue(
        Kernel32.GetProcessHandleCount(
          ProcessThreadsApi.GetCurrentProcess(),
          count
        )
      )
      (!count).toInt
    }
}

class WindowsProcessTest {
  import WindowsProcessTest._

  private def cmd(args: String*): ProcessBuilder =
    new ProcessBuilder(("cmd.exe" +: "/c" +: args): _*)

  private def withTempDir(body: File => Unit): Unit = {
    val dir = Files.createTempDirectory("windows-process").toFile
    try body(dir)
    finally {
      dir.listFiles().foreach(_.delete())
      dir.delete()
    }
  }

  @Test def exitCodeEqualToStillActive(): Unit = {
    val proc = cmd("exit 259").start()
    assertTrue(proc.waitFor(30, TimeUnit.SECONDS))
    assertFalse(proc.isAlive())
    assertEquals(259, proc.exitValue())
    assertEquals(259, proc.waitFor())
  }

  @Test def startDoesNotLeakHandles(): Unit = withTempDir { dir =>
    val in = new File(dir, "in.txt")
    Files.write(in.toPath(), "x".getBytes())
    val out = new File(dir, "out.txt")
    val err = new File(dir, "err.txt")

    def startAll(): Unit = {
      val redirected = cmd("exit 0")
        .redirectInput(in)
        .redirectOutput(out)
        .redirectError(Redirect.appendTo(err))
        .start()
      assertEquals(0, redirected.waitFor())

      val merged = cmd("echo merged").redirectErrorStream(true).start()
      assertEquals(0, merged.waitFor())
      merged.getInputStream().close()

      val failing = new ProcessBuilder("sn-windows-no-such-command")
        .redirectInput(in)
        .redirectOutput(out)
      assertThrows(classOf[IOException], failing.start())
    }

    (0 until 3).foreach(_ => startAll())
    val before = handleCount()
    val iterations = 30
    (0 until iterations).foreach(_ => startAll())
    // Exit callbacks release the pipes and process handles asynchronously
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
    var leaked = handleCount() - before
    while (leaked >= iterations / 2 && System.nanoTime() < deadline) {
      Thread.sleep(50)
      leaked = handleCount() - before
    }
    assertTrue(s"leaked $leaked handles", leaked < iterations / 2)
  }

  private def withStdHandles(handle: Handle, stds: DWord*)(body: => Process) = {
    if (!isWindows) body
    else {
      import ConsoleApi._
      val saved = stds.map(GetStdHandle(_))
      try {
        stds.foreach(SetStdHandle(_, handle))
        body
      } finally
        stds.zip(saved).foreach { case (std, h) => SetStdHandle(std, h) }
    }
  }

  @Test def inheritWithoutParentStdHandle(): Unit = if (isWindows) {
    import ConsoleApi._
    for (missing <- Seq[Handle](null, HandleApiExt.INVALID_HANDLE_VALUE)) {
      val proc = withStdHandles(missing, STD_INPUT_HANDLE) {
        cmd("exit 3").redirectInput(Redirect.INHERIT).start()
      }
      assertEquals(3, proc.waitFor())

      val all = Seq(STD_INPUT_HANDLE, STD_OUTPUT_HANDLE, STD_ERROR_HANDLE)
      val inheritAll = withStdHandles(missing, all: _*) {
        cmd("exit 4").inheritIO().start()
      }
      assertEquals(4, inheritAll.waitFor())
    }
  }

}
