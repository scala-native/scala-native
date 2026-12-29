package org.scalanative.testsuite.javalib.lang

import java.io._
import java.lang.ProcessBuilder
import java.nio.charset.StandardCharsets
import java.nio.file._
import java.util.concurrent.TimeUnit

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent._
import scala.concurrent.duration._
import scala.io.Source

import org.junit.Assert._
import org.junit.Assume._
import org.junit._

import org.scalanative.testsuite.utils.Platform

import scala.scalanative.junit.utils.AssumesHelper._

import Platform._

object ProcessTestOnJDK9 {
  @BeforeClass
  def checkRuntime(): Unit = {
    assumeTrue(isMultithreadingEnabled)
    assumeSupportsSubprocesses()
  }
}

class ProcessTestOnJDK9 {
  import ProcessUtils._

  @Test def onExitHandles(): Unit = {
    val proc = processSleep(0.1).start()
    val handle = proc.toHandle()
    val f1, f2 = handle.onExit()
    val f3, f4 = proc.onExit()

    assertNotSame("each onExit invocation should return a new instance", f1, f2)
    assertNotSame("each onExit invocation should return a new instance", f3, f4)
    assertEquals(
      "All completions should refer to the same pid",
      1,
      Seq(f1, f2, f3, f4)
        .map(_.get())
        .map {
          case handle: ProcessHandle => handle.pid()
          case proc: Process         => proc.pid()
        }
        .distinct
        .size
    )

  }

  @Test def onExitTerminates(): Unit = {
    val proc = processSleep(1).start()
    val completion = proc.onExit()
    assertFalse(completion.isDone())
    assertFalse(completion.isCancelled())

    completion.get()
    assertTrue(completion.isDone())
    assertFalse(completion.isCancelled())
    assertFalse(proc.isAlive())
  }

  private val commandForDestruction: Seq[String] =
    if (isWindows) Seq("ping", "-n", "20", "127.0.0.1")
    else {
      val cmd = processSleep(20).command()
      (0 until cmd.size()).map(cmd.get)
    }

  private def processForDestruction(): Process = {
    /* Ensure child process stays alive long enough to generate
     * either info() or be 'destroy'ed.
     */
    if (isWindows) {
      val proc = processForCommand(commandForDestruction: _*).start()
      proc.getInputStream().read()
      proc
    } else processSleep(20).start()
  }

  @Test def processInfo(): Unit = {
    val proc = processForDestruction()
    try {
      // On Android the forked child may not have called exec yet
      def execed(info: ProcessHandle.Info) =
        isWindows ||
          info.command().map[Boolean](isSleep(_)).orElse(executingInJVM)
      val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
      var info = proc.toHandle().info()
      while (!execed(info) && System.nanoTime() < deadline) {
        Thread.sleep(20)
        info = proc.toHandle().info()
      }
      if (executingInJVM) {
        // Might be empty sometimes on JVM but needs to be defined in SN runtime
        assumeTrue(s"no command on JVM - $info", info.command().isPresent())
        assumeTrue(s"no args on JVM - $info", info.arguments().isPresent())
        assumeTrue(
          s"no commandLine on JVM - $info",
          info.commandLine().isPresent()
        )
      }
      val cmd = info.command().get()
      assertTrue(
        s"command: $cmd",
        // On Windows every binary is wrapped in cmd invocation
        if (isWindows) Seq("ping", "cmd").exists(cmd.contains(_))
        else isSleep(cmd)
      )
      // On windows first argument would be ping
      val expectedArgs = commandForDestruction.tail
      assertEquals(
        expectedArgs,
        info.arguments().get().toSeq.takeRight(expectedArgs.size)
      )
      assertTrue(
        s"command line (cmd): ${info.commandLine()}",
        info.commandLine().get().contains(if (isWindows) "ping" else cmd)
      )
      assertTrue(
        s"command line (args): ${info.commandLine()}",
        info.commandLine().get().contains(expectedArgs.head)
      )
      // TODO not implemented:
      // startInstant: Optional[Instant]
      // totalCpuDuration: Optional[Duration]
      // user: Optional[String]
    } finally proc.destroy()
  }

  @Test def destroy(): Unit = {
    val proc = processForDestruction()
    val handle = proc.toHandle()

    assertTrue("destroy()", handle.destroy())

    // waitFor reaps the child; do not rely on a short onExit().get alone
    // (async completion has been flaky under Windows CI load).
    assertTrue(
      "process should have exited",
      proc.waitFor(30, TimeUnit.SECONDS)
    )
    assertFalse(
      "process should have been terminated",
      handle.onExit().get(5, TimeUnit.SECONDS).isAlive()
    )
    assertEquals(
      "exitValue",
      // SIGTERM, use unix signal 'excess 128' convention on non-Windows.
      if (isWindows) 1 else 0x80 + 15,
      proc.exitValue
    )
  }

  @Test def destroyForcibly(): Unit = {
    val proc = processForDestruction()
    val handle = proc.toHandle()

    assertTrue("destroyForcibly()", handle.destroyForcibly())

    assertTrue(
      "process should have exited",
      proc.waitFor(30, TimeUnit.SECONDS)
    )
    assertFalse(
      "process should have been terminated",
      handle.onExit().get(5, TimeUnit.SECONDS).isAlive()
    )
    assertEquals(
      "exitValue",
      // SIGKILL, use unix signal 'excess 128' convention on non-Windows.
      if (isWindows) 1 else 0x80 + 9,
      proc.exitValue
    )
  }

  private def runOutputWith(redirect: ProcessBuilder.Redirect): String = {
    val argv =
      if (Platform.isWindows) Seq("ping", "-n", "1", "127.0.0.1")
      else Seq("echo", "hello")

    val proc: Process =
      processForCommand(argv: _*).redirectOutput(redirect).start()

    val stdout =
      new String(proc.getInputStream.readAllBytes(), StandardCharsets.UTF_8)

    proc.waitFor(5, TimeUnit.SECONDS) // Report any unexpected exit latency.
    stdout
  }

  @Test def redirectPIPE(): Unit = {
    val stdout = runOutputWith(ProcessBuilder.Redirect.PIPE)
    if (Platform.isWindows) {
      val expected = "\r\nPinging 127.0.0.1 "
      assertEquals("redirect stdout", expected, stdout.take(expected.length))
    } else {
      assertEquals("redirect stdout", s"hello$EOL", stdout)
    }
  }

  @Test def redirectDISCARD(): Unit = {
    val stdout = runOutputWith(ProcessBuilder.Redirect.DISCARD)
    assertEquals("redirect stdout", "", stdout)
  }

}
