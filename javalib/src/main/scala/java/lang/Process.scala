package java.lang

import java.io._
import java.nio.charset.Charset
import java.time.Duration
import java.util.Objects
import java.util.concurrent.{CompletableFuture, TimeUnit}
import java.util.function.Supplier
import java.util.stream.Stream

import scala.scalanative.concurrent.NativeExecutionContext
import scala.scalanative.meta.LinktimeInfo

abstract class Process {
  import Process.CharsetBound

  private var stdoutReader: CharsetBound[BufferedReader] = _
  private var stderrReader: CharsetBound[BufferedReader] = _
  private var stdinWriter: CharsetBound[BufferedWriter] = _

  /** @since JDK 9 */
  def children(): Stream[ProcessHandle] =
    toHandle().children()

  /** @since JDK 9 */
  def descendants(): Stream[ProcessHandle] =
    toHandle().descendants()

  def destroy(): Unit

  def destroyForcibly(): Process = {
    destroy()
    this
  }

  /** @since JDK 17 */
  final def errorReader(): BufferedReader = errorReader(Process.nativeCharset())

  /** @since JDK 17 */
  final def errorReader(charset: Charset): BufferedReader = synchronized {
    if (stderrReader == null)
      stderrReader = new CharsetBound(cs =>
        new BufferedReader(new InputStreamReader(getErrorStream(), cs))
      )
    stderrReader.get(charset)
  }

  def exitValue(): Int

  def getErrorStream(): InputStream

  def getInputStream(): InputStream

  def getOutputStream(): OutputStream

  /** @since JDK 9 */
  def info(): ProcessHandle.Info =
    toHandle().info()

  /** @since JDK 17 */
  final def inputReader(): BufferedReader = inputReader(Process.nativeCharset())

  /** @since JDK 17 */
  final def inputReader(charset: Charset): BufferedReader = synchronized {
    if (stdoutReader == null)
      stdoutReader = new CharsetBound(cs =>
        new BufferedReader(new InputStreamReader(getInputStream(), cs))
      )
    stdoutReader.get(charset)
  }

  def isAlive(): scala.Boolean = !hasExited()

  /** @since JDK 9 */
  def onExit(): CompletableFuture[Process] =
    if (LinktimeInfo.isMultithreadingEnabled)
      CompletableFuture.supplyAsync(new Supplier[Process] {
        def get(): Process = {
          waitForUninterruptibly()
          Process.this
        }
      })
    else {
      // Without threads, poll from the task queue so callers can time out
      val result = new CompletableFuture[Process]()
      NativeExecutionContext.queue.execute(new Runnable {
        def run(): Unit =
          if (!result.isDone())
            try {
              if (hasExited()) {
                waitForUninterruptibly()
                result.complete(Process.this)
              } else NativeExecutionContext.queue.execute(this)
            } catch { case t: Throwable => result.completeExceptionally(t) }
      })
      result
    }

  /** @since JDK 17 */
  final def outputWriter(): BufferedWriter =
    outputWriter(Process.nativeCharset())

  /** @since JDK 17 */
  final def outputWriter(charset: Charset): BufferedWriter = synchronized {
    if (stdinWriter == null)
      stdinWriter = new CharsetBound(cs =>
        new BufferedWriter(new OutputStreamWriter(getOutputStream(), cs))
      )
    stdinWriter.get(charset)
  }

  /** @since JDK 9 */
  def pid(): scala.Long =
    toHandle().pid()

  /** @since JDK 9 */
  def supportsNormalTermination(): scala.Boolean =
    throw new UnsupportedOperationException(
      "Process.supportsNormalTermination()"
    )

  /** @since JDK 9 */
  def toHandle(): ProcessHandle =
    throw new UnsupportedOperationException("Process.toHandle()")

  def waitFor(): Int

  def waitFor(timeout: scala.Long, unit: TimeUnit): scala.Boolean = {
    val deadline = System.nanoTime() + Math.max(unit.toNanos(timeout), 0L)
    while (!hasExited()) {
      val remaining = deadline - System.nanoTime()
      if (remaining <= 0) return false
      Thread.sleep(Math.min(TimeUnit.NANOSECONDS.toMillis(remaining) + 1, 100L))
    }
    true
  }

  /** @since JDK 24 */
  def waitFor(duration: Duration): scala.Boolean = {
    Objects.requireNonNull(duration, "duration")
    waitFor(TimeUnit.NANOSECONDS.convert(duration), TimeUnit.NANOSECONDS)
  }

  private def waitForUninterruptibly(): Unit = {
    def tryWait(): scala.Boolean =
      try { waitFor(); true }
      catch { case _: InterruptedException => false }
    var interrupted = false
    try while (!tryWait()) interrupted = true
    finally if (interrupted) Thread.currentThread().interrupt()
  }

  private def hasExited(): scala.Boolean =
    try {
      exitValue()
      true
    } catch {
      case _: IllegalThreadStateException => false
    }
}

private object Process {
  private def nativeCharset(): Charset = {
    val name = System.getProperty("native.encoding")
    if (name == null) Charset.defaultCharset()
    else Charset.forName(name, Charset.defaultCharset())
  }

  /** A value created once for the first charset asked for. */
  private final class CharsetBound[T <: AnyRef](create: Charset => T) {
    private var charset: Charset = _
    private var value: T = _

    def get(cs: Charset): T = {
      Objects.requireNonNull(cs, "charset")
      if (value == null) {
        value = create(cs)
        charset = cs
      } else if (charset != cs) {
        val kind = value.getClass().getSimpleName()
        throw new IllegalStateException(
          s"$kind was created with charset: $charset"
        )
      }
      value
    }
  }
}
