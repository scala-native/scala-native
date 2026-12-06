package org.scalanative.testsuite.javalib.lang

import java.io._
import java.nio.charset.StandardCharsets.UTF_8
import java.util.concurrent._
import java.util.concurrent.atomic.AtomicReference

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
  @BeforeClass def checkRuntime(): Unit = {
    AssumesHelper.assumeSupportsSubprocesses()
    AssumesHelper.assumeSupportsVirtualThreads()
    assumeFalse("POSIX pipes only", isWindows)
  }

  final val Bound = 30000L // ms
  final val SettleMillis = 300L

  final class VBlocked(body: => Any) {
    private val outcome = new AtomicReference[Either[Throwable, Any]]()
    val thread: Thread = Thread.ofVirtual().start { () =>
      outcome.set(
        try Right(body)
        catch { case t: Throwable => Left(t) }
      )
    }
    def isDone: Boolean = outcome.get() != null
    def await(): Either[Throwable, Any] = {
      thread.join(Bound)
      val r = outcome.get()
      assertNotNull(s"virtual thread still blocked after $Bound ms", r)
      r
    }
  }
}

class ProcessVirtualThreadTest {
  import ProcessVirtualThreadTest._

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
    val p = start("sleep", "20")
    val in = p.getInputStream()
    val reader = new VBlocked(in.read())
    Thread.sleep(SettleMillis)
    assertFalse(reader.isDone)
    in.close()
    assertEquals(Right(-1), reader.await())
  }

  @Test def destroyReleasesVirtualReaderAndWriter(): Unit = {
    val p = start("sleep", "20")
    val reader = new VBlocked(p.getErrorStream().read())
    val writer = new VBlocked({
      val out = p.getOutputStream()
      out.write(new Array[Byte](4 * 1024 * 1024))
      out.flush()
    })
    Thread.sleep(SettleMillis)
    assertFalse(reader.isDone)
    assertFalse(writer.isDone)
    p.destroy()
    assertEquals(Right(-1), reader.await())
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
    Thread.sleep(SettleMillis)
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
    val waited = ps.map(p => new VBlocked(p.waitFor()))
    val exited =
      ps.map(p => new VBlocked(p.onExit().get(Bound, TimeUnit.MILLISECONDS)))
    Thread.sleep(SettleMillis)
    assertFalse(waited.exists(_.isDone))
    ps.foreach(_.getOutputStream().close()) // cat exits at end of input
    waited.foreach(w => assertEquals(Right(0), w.await()))
    exited.zip(ps).foreach { case (e, p) => assertEquals(Right(p), e.await()) }
  }

  @Test def outputSurvivesExitWhileAVirtualReaderWaits(): Unit = {
    val p = start(ProcessUtils.shellCommand, "-c", "sleep 1; printf done")
    val reader =
      new VBlocked(new String(p.getInputStream().readAllBytes(), UTF_8))
    assertEquals(Right("done"), reader.await())
    assertTrue(p.waitFor(Bound, TimeUnit.MILLISECONDS))
  }
}
