package org.scalanative.testsuite.javalib.lang

import java.io.{BufferedReader, InputStreamReader}
import java.time.Instant
import java.util.concurrent.TimeUnit

import org.junit.Assert._
import org.junit.Assume._
import org.junit._

import org.scalanative.testsuite.utils.Platform

import scala.scalanative.junit.utils.AssertThrows.assertThrows
import scala.scalanative.junit.utils.AssumesHelper._

import Platform._

class ProcessHandleTestOnJDK9 {
  import ProcessUtils._

  private def assumeSubprocesses(): Unit = {
    assumeTrue(isMultithreadingEnabled)
    assumeSupportsSubprocesses()
  }

  private def sleeper(): Process = {
    val cmd =
      if (isWindows) Seq("ping", "-n", "60", "127.0.0.1")
      else Seq("sleep", "60")
    val proc = processForCommand(cmd: _*).start()
    assertTrue(proc.isAlive())
    proc
  }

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
  }

  @Test def currentCannotBeDestroyedOrAwaited(): Unit = {
    for (cur <- Seq(ProcessHandle.current(), ProcessHandle.of(pidOf).get())) {
      assertThrows(classOf[IllegalStateException], cur.destroy())
      assertThrows(classOf[IllegalStateException], cur.destroyForcibly())
      assertThrows(classOf[IllegalStateException], cur.onExit())
    }
  }

  private def pidOf: Long = ProcessHandle.current().pid()

  @Test def currentInfo(): Unit = {
    val info = ProcessHandle.current().info()
    val now = Instant.now()

    if (executingInJVM) assumeTrue(info.startInstant().isPresent())
    assertTrue(s"$info", info.startInstant().isPresent())
    val start = info.startInstant().get()
    assertFalse(s"start $start after $now", start.isAfter(now))

    assertTrue(s"$info", info.user().isPresent())
    val user = System.getProperty("user.name")
    if (user != null && !isAndroid)
      assertTrue(
        s"$info",
        info.user().get().toLowerCase().endsWith(user.toLowerCase())
      )

    info.totalCpuDuration().ifPresent { cpu =>
      assertFalse(s"cpu: $cpu", cpu.isNegative())
    }
    if (executingInScalaNative && !isOpenBSD && !isAppleEmbedded) {
      assertTrue(s"$info", info.command().isPresent())
      assertTrue(s"$info", info.totalCpuDuration().isPresent())
    }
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
      assertEquals(handle, child)
      assertEquals(child.hashCode(), handle.hashCode())
      assertEquals(0, handle.compareTo(child))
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

  // A grandchild is not started by this process, so it is not reaped by it.
  @Test def grandchild(): Unit = {
    assumeSubprocesses()
    assumeFalse("needs sh", isWindows)
    val proc = new ProcessBuilder(
      shellCommand,
      "-c",
      "sleep 60 & echo $!; wait"
    ).start()
    try {
      val line = new BufferedReader(
        new InputStreamReader(proc.getInputStream())
      ).readLine()
      val pid = line.trim.toLong
      val handle = ProcessHandle.of(pid).orElse(null)
      assertNotNull(s"grandchild $pid", handle)
      assertEquals(proc.toHandle(), handle.parent().orElse(null))
      assertTrue(proc.toHandle().children().anyMatch(_ == handle))
      assertTrue(ProcessHandle.current().descendants().anyMatch(_ == handle))
      assertFalse(ProcessHandle.current().children().anyMatch(_ == handle))

      val info = handle.info()
      info.arguments().ifPresent { args =>
        assertEquals(Seq("60"), args.toSeq)
      }
      info.command().ifPresent { cmd => assertTrue(cmd, cmd.contains("sleep")) }
      if (executingInScalaNative && !isAppleEmbedded)
        assertTrue(s"$info", info.arguments().isPresent())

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
