package org.scalanative.testsuite.javalib.lang

import java.io._
import java.nio.charset.StandardCharsets.UTF_8
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.{CountDownLatch, TimeUnit}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{After, BeforeClass, Test}

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform._

import scala.scalanative.junit.utils.AssumesHelper._

/* Blocking reads and writes on a child's pipes: closing a stream, destroying
 * the process, and a reader that went away release the blocked thread
 * instead of leaving it (or the whole program) stuck.
 */
object ProcessPipeTest {
  @BeforeClass def checkRuntime(): Unit = {
    assumeSupportsSubprocesses()
    assumeMultithreadingIsEnabled()
    // Scala Native keeps its own Windows process implementation.
    assumeFalse("POSIX pipes only", isWindows)
  }

  final val Bound = 30000L // ms
  final val SettleMillis = 300L

  /** Runs `body` on a thread from `start` (a platform daemon by default); the
   *  outcome is either its result or the exception it threw. `parks` tells that
   *  a blocked `body` shows as a waiting thread state.
   */
  class Blocked(
      name: String,
      start: Runnable => Thread = daemon,
      parks: Boolean = false
  )(body: => Any) {
    private val started = new CountDownLatch(1)
    private val outcome = new AtomicReference[Either[Throwable, Any]]()
    val thread: Thread = start { () =>
      started.countDown()
      outcome.set(
        try Right(body)
        catch { case t: Throwable => Left(t) }
      )
    }

    /** Waits until `body` is blocked. A thread inside a blocking system call
     *  looks runnable, so without `parks` it gets some time after its start.
     */
    def awaitBlocked(): Unit = {
      assertTrue(started.await(Bound, TimeUnit.MILLISECONDS))
      if (!parks) Thread.sleep(SettleMillis)
      else {
        val deadline = System.nanoTime() + Bound * 1000000L
        while (!isWaiting && !isDone && System.nanoTime() - deadline < 0)
          Thread.sleep(1)
        assertTrue(s"$name is ${thread.getState()}", isDone || isWaiting)
      }
      assertFalse(s"$name did not block: ${outcome.get()}", isDone)
    }

    private def isWaiting: Boolean = thread.getState() match {
      case Thread.State.WAITING | Thread.State.TIMED_WAITING => true
      case _                                                 => false
    }

    def isDone: Boolean = outcome.get() != null

    def await(): Either[Throwable, Any] = {
      thread.join(Bound)
      val r = outcome.get()
      assertNotNull(s"$name still blocked after $Bound ms", r)
      r
    }
  }

  def daemon(r: Runnable): Thread = {
    val t = new Thread(r)
    t.setDaemon(true)
    t.start()
    t
  }

  def sh(script: String): ProcessBuilder =
    new ProcessBuilder(ProcessUtils.shellCommand, "-c", script)

  // Outlives Bound, so a blocked reader does not see its natural exit.
  final val LongSleep = "60"
}

class ProcessPipeTest {
  import ProcessPipeTest._

  private var procs: List[Process] = Nil

  private def start(pb: ProcessBuilder): Process = {
    val p = pb.start()
    procs ::= p
    p
  }

  @After def cleanup(): Unit = procs.foreach { p =>
    p.destroyForcibly()
    p.waitFor(Bound, TimeUnit.MILLISECONDS)
  }

  private def assertIOException(r: Either[Throwable, Any]): Unit = r match {
    case Left(_: IOException) => ()
    case other                => fail(s"expected an IOException, got $other")
  }

  @Test def closeReleasesBlockedReader(): Unit = {
    // On Linux the JDK leaves a read blocked after the close.
    assumeFalse("Scala Native behaviour", executingInJVM)
    val p = start(new ProcessBuilder("sleep", LongSleep))
    val in = p.getInputStream()
    val reader = new Blocked("reader")(in.read())
    reader.awaitBlocked()
    in.close()
    assertEquals(Right(-1), reader.await())
    assertThrows(classOf[IOException], in.read())
    in.close() // closing again is harmless
  }

  /** Destroys a child while a thread reads its `stream`. A grandchild keeps the
   *  write end open, so only closing the stream can release the reader.
   */
  private def destroyReleasesReader(
      stream: Process => InputStream
  )(destroy: Process => Unit): Unit = {
    // On Linux the JDK leaves a read blocked after the close.
    assumeFalse("Scala Native behaviour", executingInJVM)
    val p = start(sh(s"sleep $LongSleep & echo $$!; exec sleep $LongSleep"))
    val pid = readLine(p.getInputStream())
    var held = false
    try {
      val in = stream(p)
      val reader = new Blocked("reader")(in.read())
      reader.awaitBlocked()
      destroy(p)
      assertEquals(Right(-1), reader.await())
      assertThrows(classOf[IOException], in.read())
    } finally held = new ProcessBuilder("kill", pid).start().waitFor() == 0
    assertTrue("the grandchild was gone before the reader returned", held)
  }

  // Unbuffered: leaves the rest to the test.
  private def readLine(in: InputStream): String = {
    val line = new StringBuilder()
    var c = in.read()
    while (c != -1 && c != '\n') {
      line.append(c.toChar)
      c = in.read()
    }
    line.toString
  }

  @Test def destroyReleasesReaderWhileAGrandchildHoldsThePipe(): Unit =
    destroyReleasesReader(_.getInputStream())(_.destroy())

  @Test def destroyForciblyReleasesErrorStreamReader(): Unit =
    destroyReleasesReader(_.getErrorStream())(_.destroyForcibly())

  @Test def destroyReleasesBlockedWriter(): Unit = {
    // `sleep` never reads its stdin, so the write fills the pipe and blocks.
    val p = start(new ProcessBuilder("sleep", LongSleep))
    val out = p.getOutputStream()
    val writer = new Blocked("writer")({
      out.write(new Array[Byte](4 * 1024 * 1024))
      out.flush()
    })
    writer.awaitBlocked()
    p.destroy()
    assertIOException(writer.await())
  }

  @Test def writeThatLosesItsReaderPartWayThrows(): Unit = {
    // The child takes one byte and exits; the rest of the write cannot go out.
    val p = start(sh("head -c 1 >/dev/null"))
    val writer = new Blocked("writer")({
      val out = p.getOutputStream()
      out.write(new Array[Byte](4 * 1024 * 1024))
      out.flush()
    })
    assertIOException(writer.await())
  }

  @Test def writeAfterTheChildClosedStdinThrows(): Unit = {
    /* Without a SIGPIPE policy the write raises SIGPIPE and kills this test
     * program; it must fail with an IOException instead.
     */
    val p = start(sh("exec 0<&-; echo ready; sleep 20"))
    val lines = new BufferedReader(new InputStreamReader(p.getInputStream()))
    assertEquals("ready", lines.readLine())
    val writer = new Blocked("writer")({
      val out = p.getOutputStream()
      out.write("lost".getBytes(UTF_8))
      out.flush()
    })
    assertIOException(writer.await())
    assertTrue("the child should still be running", p.isAlive())
  }

  @Test def largeTransferThroughCat(): Unit = {
    // Both pipes fill up, so each side waits for the other many times.
    val size = 4 * 1024 * 1024
    val data = Array.tabulate[Byte](size)(i => (i * 31 + (i >> 9)).toByte)
    val p = start(new ProcessBuilder("cat"))
    val writer = new Blocked("writer")({
      val out = p.getOutputStream()
      var off = 0
      while (off < size) {
        val n = Math.min(65536 + 17, size - off)
        out.write(data, off, n)
        off += n
      }
      out.flush()
      out.close()
    })
    val got = new ByteArrayOutputStream(size)
    val reader = new Blocked("reader")({
      val in = p.getInputStream()
      val buf = new Array[Byte](50000)
      var n = in.read(buf)
      while (n >= 0) {
        got.write(buf, 0, n)
        n = in.read(buf)
      }
    })
    assertEquals(Right(()), reader.await())
    assertEquals(Right(()), writer.await())
    assertTrue(p.waitFor(Bound, TimeUnit.MILLISECONDS))
    assertEquals(0, p.exitValue())
    assertArrayEquals(data, got.toByteArray())
  }

  @Test def availableCountsUnreadOutput(): Unit = {
    val p = start(sh("printf abc; sleep 20"))
    val in = p.getInputStream()
    val deadline = System.currentTimeMillis() + Bound
    while (in.available() < 3 && System.currentTimeMillis() < deadline)
      Thread.sleep(20)
    assertEquals(3, in.available())
    val buf = new Array[Byte](8)
    assertEquals(3, in.read(buf))
    assertEquals("abc", new String(buf, 0, 3, UTF_8))
    assertEquals(0, in.available())
  }

  @Test def outputStaysReadableAfterExit(): Unit = {
    val p = start(sh("printf hello; printf oops >&2"))
    assertTrue(p.waitFor(Bound, TimeUnit.MILLISECONDS))
    Thread.sleep(SettleMillis) // let the exit handlers run
    assertEquals("hello", new String(p.getInputStream().readAllBytes(), UTF_8))
    assertEquals("oops", new String(p.getErrorStream().readAllBytes(), UTF_8))
    assertEquals(-1, p.getInputStream().read())
  }

  @Test def readInProgressAtExitReleasesThePipeWhenItEnds(): Unit = {
    // On the JVM the next read may start before the pipe is released.
    assumeFalse("Scala Native behaviour", executingInJVM)
    // The grandchild writes once the child is gone, then keeps the pipe open.
    val grandchild =
      s"while kill -0 $$$$; do sleep 0.1; done 2>/dev/null; sleep 0.5; " +
        s"printf x; exec sleep $LongSleep"
    val p = start(sh(s"($grandchild) & echo $$!; read line"))
    val in = p.getInputStream()
    val pid = readLine(in)
    var held = false
    try {
      val reader = new Blocked("reader")((in.read(), in.read()))
      reader.awaitBlocked()
      p.getOutputStream().write('\n')
      p.getOutputStream().flush()
      assertTrue(p.waitFor(Bound, TimeUnit.MILLISECONDS))
      assertEquals(Right(('x'.toInt, -1)), reader.await())
    } finally held = new ProcessBuilder("kill", pid).start().waitFor() == 0
    assertTrue("the grandchild was gone before the reader returned", held)
  }

  @Test def readReturnsWhatIsAvailable(): Unit = {
    // #4023: a read returns as soon as some bytes are there.
    val p = start(sh("printf 'x'; sleep 20"))
    val in = p.getInputStream()
    val reader = new Blocked("reader")(in.read(new Array[Byte](1024)))
    assertEquals(Right(1), reader.await())
  }

  @Test def zeroLengthOperations(): Unit = {
    val p = start(new ProcessBuilder("cat"))
    assertEquals(0, p.getInputStream().read(new Array[Byte](4), 0, 0))
    p.getOutputStream().write(new Array[Byte](4), 0, 0)
    assertThrows(
      classOf[IndexOutOfBoundsException],
      p.getInputStream().read(new Array[Byte](4), 2, 3)
    )
  }
}
