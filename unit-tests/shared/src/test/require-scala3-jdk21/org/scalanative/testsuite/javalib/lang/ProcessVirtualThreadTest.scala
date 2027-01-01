package org.scalanative.testsuite.javalib.lang

import java.io._
import java.nio.charset.StandardCharsets.UTF_8
import java.util.concurrent._

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{After, BeforeClass, Test}

import org.scalanative.testsuite.utils.Platform._

import scala.scalanative.junit.utils.AssumesHelper

/* Virtual threads reading and writing a child's pipes: the operations
 * complete, close and destroy release them, and an interrupt does not abort
 * a pipe read.
 */
object ProcessVirtualThreadTest {
  import ProcessUtils.onPath

  @BeforeClass def checkRuntime(): Unit = {
    AssumesHelper.assumeSupportsSubprocesses()
    AssumesHelper.assumeSupportsVirtualThreads()
    if (isWindows)
      assumeTrue(
        "needs cat, sleep and sh on PATH",
        Seq("cat", "sleep", "sh").forall(onPath)
      )
  }

  import ProcessPipeTest.Blocked

  // The JVM may block a virtual thread's carrier in a pipe read or write.
  final class VBlocked(body: => Any, parks: Boolean = !executingInJVM)
      extends Blocked(
        "virtual thread",
        r => Thread.ofVirtual().start(r),
        parks
      )(body)
}

class ProcessVirtualThreadTest {
  import ProcessVirtualThreadTest._
  import ProcessPipeTest.{Bound, LongSleep, SettleMillis}

  private var procs: List[Process] = Nil

  private def start(cmd: String*): Process = {
    val p = new ProcessBuilder(cmd: _*).start()
    procs ::= p
    p
  }

  @After def cleanup(): Unit = procs.foreach { p =>
    p.destroyForcibly()
    p.waitFor(Bound, TimeUnit.MILLISECONDS)
  }

  @Test def readerAndWriterThroughCat(): Unit = {
    val size = 2 * 1024 * 1024
    val data = Array.tabulate[Byte](size)(i => (i * 7 + (i >> 11)).toByte)
    val p = start("cat")
    val writer = new VBlocked({
      val out = p.getOutputStream()
      out.write(data)
      out.flush()
      out.close()
    })
    val reader = new VBlocked(p.getInputStream().readAllBytes())
    assertEquals(Right(()), writer.await())
    reader.await() match {
      case Right(got: Array[Byte]) => assertArrayEquals(data, got)
      case other                   => fail(s"reader: $other")
    }
  }

  @Test def closeReleasesVirtualReader(): Unit = {
    // On Linux the JDK leaves a read blocked after the close.
    assumeFalse("Scala Native behaviour", executingInJVM)
    val p = start("sleep", LongSleep)
    val in = p.getInputStream()
    val reader = new VBlocked(in.read())
    reader.awaitBlocked()
    in.close()
    assertEquals(Right(-1), reader.await())
  }

  @Test def destroyReleasesVirtualReaderAndWriter(): Unit = {
    val p = start("sleep", LongSleep)
    val reader = new VBlocked(p.getErrorStream().read())
    val writer = new VBlocked({
      val out = p.getOutputStream()
      out.write(new Array[Byte](4 * 1024 * 1024))
      out.flush()
    })
    reader.awaitBlocked()
    writer.awaitBlocked()
    p.destroy()
    assertEquals(Right(-1), reader.await())
    writer.await() match {
      case Left(_: IOException) => ()
      case other                => fail(s"writer: $other")
    }
  }

  @Test def virtualWriteThatLosesItsReaderPartWayThrows(): Unit = {
    if (isWindows) assumeTrue("needs head on PATH", ProcessUtils.onPath("head"))
    // The child takes one byte and exits after the pipe filled up.
    val p = start("sh", "-c", "sleep 0.3; head -c 1 >/dev/null")
    val writer = new VBlocked({
      val out = p.getOutputStream()
      out.write(new Array[Byte](4 * 1024 * 1024))
      out.flush()
    })
    writer.await() match {
      case Left(_: IOException) => ()
      case other                => fail(s"writer: $other")
    }
  }

  @Test def interruptDoesNotAbortVirtualRead(): Unit = {
    val p = start("cat")
    val in = p.getInputStream()
    val reader = new VBlocked({
      val b = in.read()
      (b, Thread.currentThread().isInterrupted())
    })
    reader.awaitBlocked()
    reader.thread.interrupt()
    Thread.sleep(SettleMillis)
    assertFalse("an interrupt ended the read", reader.isDone)
    val out = p.getOutputStream()
    out.write('x')
    out.flush()
    assertEquals(Right(('x'.toInt, true)), reader.await())
  }

  @Test def waitForAndOnExitInVirtualThreads(): Unit = {
    val n = 20
    val ps = (1 to n).map(_ => start("cat"))
    val waited = ps.map(p => new VBlocked(p.waitFor(), parks = true))
    val exited = ps.map { p =>
      new VBlocked(p.onExit().get(Bound, TimeUnit.MILLISECONDS), parks = true)
    }
    // The JDK's waitFor on Windows holds the carrier, so some may not start yet.
    if (executingInJVM && isWindows) Thread.sleep(SettleMillis)
    else (waited ++ exited).foreach(_.awaitBlocked())
    ps.foreach(_.getOutputStream().close()) // cat exits at end of input
    waited.foreach(w => assertEquals(Right(0), w.await()))
    exited.zip(ps).foreach { case (e, p) => assertEquals(Right(p), e.await()) }
  }

  @Test def outputSurvivesExitWhileAVirtualReaderWaits(): Unit = {
    val sh = if (isWindows) "sh" else ProcessUtils.shellCommand
    val p = start(sh, "-c", "read line; printf done")
    val reader =
      new VBlocked(new String(p.getInputStream().readAllBytes(), UTF_8))
    reader.awaitBlocked()
    val out = p.getOutputStream()
    out.write('\n')
    out.flush()
    assertEquals(Right("done"), reader.await())
    assertTrue(p.waitFor(Bound, TimeUnit.MILLISECONDS))
  }
}
