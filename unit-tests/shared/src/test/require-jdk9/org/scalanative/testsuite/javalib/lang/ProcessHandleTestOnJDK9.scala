package org.scalanative.testsuite.javalib.lang

import java.io.{BufferedReader, InputStreamReader}
import java.nio.file.{Files, Paths}
import java.util.concurrent.TimeUnit

import org.junit.Assert._
import org.junit.Assume._
import org.junit._

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform

import scala.scalanative.junit.utils.AssumesHelper._

import Platform._

class ProcessHandleTestOnJDK9 {
  import ProcessUtils._

  private def assumeSubprocesses(): Unit = {
    assumeTrue(isMultithreadingEnabled)
    assumeSupportsSubprocesses()
  }

  // Runs until stopped. On Unix it has finished exec: until then NetBSD hides
  // its start time and loses signals sent to it, which the JDK does not handle.
  private def sleeper(): Process = {
    val cmd =
      if (isWindows) Seq("ping", "-n", "60", "127.0.0.1")
      else Seq(shellCommand, "-c", "echo ready; read line")
    val proc = processForCommand(cmd: _*).start()
    if (!isWindows) assertEquals("ready", firstLine(proc))
    assertTrue(proc.isAlive())
    proc
  }

  private def firstLine(proc: Process): String =
    new BufferedReader(new InputStreamReader(proc.getInputStream())).readLine()

  private def stop(proc: Process): Unit = {
    proc.destroyForcibly()
    proc.waitFor(30, TimeUnit.SECONDS)
  }

  @Test def current(): Unit = {
    val cur = ProcessHandle.current()
    assertSame(cur, ProcessHandle.current())
    assertTrue(cur.isAlive())
    assertEquals(cur.pid().toString, cur.toString)
    assertEquals(java.lang.Long.hashCode(cur.pid()), cur.hashCode())
    assertEquals(!isWindows, cur.supportsNormalTermination())

    val other = ProcessHandle.of(cur.pid())
    assertTrue(other.isPresent())
    assertEquals(cur, other.get())
    assertEquals(0, cur.compareTo(other.get()))
    assertTrue(ProcessHandle.allProcesses().anyMatch(_ == cur))

    assertThrows(classOf[IllegalStateException], cur.destroy())
    assertThrows(classOf[IllegalStateException], cur.destroyForcibly())
    assertThrows(classOf[IllegalStateException], cur.onExit())
  }

  // startInstant and totalCpuDuration need java.time, not in javalib
  @Test def currentInfo(): Unit = {
    val info = ProcessHandle.current().info()
    assertTrue(s"$info", info.user().isPresent())
    val user = System.getProperty("user.name")
    // In Apple simulators the uid has no passwd entry, the user is its number
    if (user != null && !isAndroid && !isAppleSimulator)
      assertTrue(
        s"$info",
        info.user().get().toLowerCase().endsWith(user.toLowerCase())
      )

    if (executingInScalaNative && !isOpenBSD && !isAppleEmbedded)
      assertTrue(s"$info", info.command().isPresent())
    info.command().ifPresent { cmd => assertFalse(cmd.isEmpty()) }
  }

  @Test def ofInvalidPid(): Unit = {
    assertFalse(ProcessHandle.of(-1L).isPresent())
    assertFalse(ProcessHandle.of(Long.MaxValue).isPresent())
  }

  @Test def childRelations(): Unit = {
    assumeSubprocesses()
    val cur = ProcessHandle.current()
    val proc = sleeper()
    try {
      val child = proc.toHandle()
      assertEquals(cur, child.parent().orElse(null))

      val handle = ProcessHandle.of(proc.pid()).orElse(null)
      assertNotNull(handle)
      assertEquals(child, handle)
      assertEquals(child.hashCode(), handle.hashCode())
      assertEquals(cur, handle.parent().orElse(null))
      assertTrue(cur.compareTo(child) != 0)

      assertTrue(cur.children().anyMatch(_ == child))
      assertTrue(cur.descendants().anyMatch(_ == child))
      assertTrue(ProcessHandle.allProcesses().anyMatch(_ == child))
      assertTrue(handle.isAlive())
    } finally stop(proc)
  }

  @Test def ofExitedProcess(): Unit = {
    assumeSubprocesses()
    val proc = sleeper()
    val handle = ProcessHandle.of(proc.pid()).get()
    stop(proc)
    assertFalse(proc.isAlive())
    assertFalse(handle.isAlive())
    assertFalse(ProcessHandle.of(proc.pid()).isPresent())
    assertFalse(handle.parent().isPresent())
    assertEquals(0L, handle.children().count())
    assertFalse(handle.destroy())
    assertSame(handle, handle.onExit().get(30, TimeUnit.SECONDS))
  }

  @Test def destroyChildThroughOf(): Unit = {
    assumeSubprocesses()
    val proc = sleeper()
    try {
      val handle = ProcessHandle.of(proc.pid()).get()
      val f1, f2 = handle.onExit()
      assertNotSame(f1, f2)
      assertFalse(f1.isDone())
      assertTrue(handle.destroy())
      assertSame(handle, f1.get(30, TimeUnit.SECONDS))
      assertSame(handle, f2.get(30, TimeUnit.SECONDS))
      assertFalse(handle.isAlive())
      assertTrue(proc.waitFor(30, TimeUnit.SECONDS))
    } finally stop(proc)
  }

  @Test def destroyRightAfterStart(): Unit = {
    assumeSubprocesses()
    assumeFalse("needs sleep", isWindows)
    assumeFalse(
      "The JDK loses signals sent during exec on NetBSD",
      isNetBSD && executingInJVM
    )
    for (_ <- 0 until 10) {
      val proc = processForCommand("sleep", "60").start()
      try {
        proc.destroyForcibly()
        assertTrue(proc.waitFor(30, TimeUnit.SECONDS))
      } finally stop(proc)
    }
  }

  // Exited but possibly not yet reaped
  @Test def destroyExitedChild(): Unit = {
    assumeSupportsSubprocesses()
    assumeFalse("needs true", isWindows)
    val proc = processForCommand("true").start()
    val handle = proc.toHandle()
    // The OS table drops zombies without reaping; with threads, the watcher
    // reaps and records the exit that destroy reads, so wait for it too.
    def pending =
      ProcessHandle.of(proc.pid()).isPresent() ||
        (isMultithreadingEnabled && handle.isAlive())
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
    while (pending && System.nanoTime() < deadline) Thread.sleep(20)
    assertFalse(ProcessHandle.of(proc.pid()).isPresent())
    assertFalse(handle.destroy())
    assertFalse(handle.isAlive())
    assertTrue(proc.waitFor(30, TimeUnit.SECONDS))
  }

  // A grandchild is not started by this process, so it is not reaped by it.
  @Test def grandchild(): Unit = {
    assumeSubprocesses()
    assumeFalse("needs sh", isWindows)
    assumeFalse(
      "The NetBSD JDK does not tell when `sleep` has finished exec",
      isNetBSD && executingInJVM
    )
    val proc = new ProcessBuilder(
      shellCommand,
      "-c",
      "sleep 60 & echo $!; wait"
    ).start()
    try {
      val pid = firstLine(proc).trim.toLong
      val handle = ProcessHandle.of(pid).orElse(null)
      assertNotNull(s"grandchild $pid", handle)
      assertEquals(proc.toHandle(), handle.parent().orElse(null))
      assertTrue(proc.toHandle().children().anyMatch(_ == handle))
      assertTrue(ProcessHandle.current().descendants().anyMatch(_ == handle))
      assertFalse(ProcessHandle.current().children().anyMatch(_ == handle))

      // `sleep` may be a link to a multicall binary, e.g. on Termux
      val sleepPaths = (sys.env.getOrElse("PATH", "").split(':') :+ unixBinDir)
        .map(dir => Paths.get(dir, "sleep"))
        .filter(p => Files.exists(p))
        .map(_.toRealPath().toString)
        .toSet
      def isSleep(cmd: String) = cmd.contains("sleep") || sleepPaths(cmd)
      // sh and sleep may be the same multicall binary: check arguments too
      val needsArgs = executingInScalaNative && !isAppleEmbedded
      def execed(info: ProcessHandle.Info) =
        info.command().map[Boolean](c => isSleep(c)).orElse(true) &&
          info.arguments().map[Boolean](_.toSeq == Seq("60")).orElse(!needsArgs)
      // The pid is printed before the background shell execs `sleep`
      val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
      var info = handle.info()
      while (!execed(info) && System.nanoTime() < deadline) {
        Thread.sleep(50)
        info = handle.info()
      }
      info.command().ifPresent(cmd => assertTrue(cmd, isSleep(cmd)))
      info.arguments().ifPresent { args =>
        assertEquals(Seq("60"), args.toSeq)
      }
      if (needsArgs) assertTrue(s"$info", info.arguments().isPresent())

      val exit = handle.onExit()
      assertFalse(exit.isDone())
      assertTrue(handle.supportsNormalTermination())
      assertTrue(handle.destroy())
      assertSame(handle, exit.get(30, TimeUnit.SECONDS))
      assertFalse(handle.isAlive())
      assertTrue(proc.waitFor(30, TimeUnit.SECONDS))
    } finally stop(proc)
  }
}
