package java.lang.process

import java.time.Duration
import java.util.concurrent.{CompletableFuture, TimeUnit, TimeoutException}
import java.util.stream.Stream
import java.util.{Optional, function}

import scala.scalanative.javalib.io.ObjectHandle
import scala.scalanative.meta.LinktimeInfo

// Represents ProcessHandle for process started by Scala Native runtime
// Cannot be used with processes started by other programs
private[process] abstract class GenericProcessHandle(
    protected val processId: ObjectHandle
) extends ProcessHandle {
  protected def getExitCodeImpl: Option[Int]
  protected def destroyImpl(force: Boolean): Boolean

  /** Closes any resources associated with a running process.
   *
   *  After this call completes, no attempts should be made to call [[close]]
   *  itself, or any of the `Impl` methods above.
   *
   *  Currently, [[close]] is called only by [[setCachedExitCode]] upon
   *  successful reaping of the terminated child.
   */
  protected def close(): Unit = exitChecker.close()

  val builder: ProcessBuilder

  private val createdAtMillis = System.currentTimeMillis()
  private lazy val processInfo: GenericProcessInfo =
    GenericProcessInfo(builder, this, createdAtMillis)
  protected val completion = new CompletableFuture[java.lang.Integer]()

  /* Make sure we have exactly one entity calling waitpid on a process.
   * Reasons are having fewer kernel interactions, plus an unlikely but
   * theoretically possible scenario whereby by the time a second waiter
   * attempts to waitpid (hoping for an ECHILD), a completely new child
   * had been forked with the same pid. */
  protected val exitChecker: ProcessExitChecker = {
    def createSingle() = {
      implicit val processRegistry: ProcessRegistry = new ProcessRegistry {
        override def completeWith(pid: Long)(ec: Int): Boolean =
          setOrCheckCachedExitCode(ec)
      }
      ProcessExitChecker.factory.createSingle(processId)
    }
    if (!GenericProcessWatcher.isEnabled) createSingle()
    else
      ProcessExitChecker.factory match {
        case _: ProcessExitChecker.MultiFactory => ProcessExitCheckerCompletion
        case _                                  => createSingle()
      }
  }

  override final def isAlive(): Boolean = !hasExited

  final def checkIfExited(): Boolean =
    hasExited || checkAndSetExitCode() || hasExited

  final def hasExited: Boolean = completion.isDone()

  final def getCachedExitCode: Option[Int] = {
    if (!completion.isDone()) None
    else if (completion.isCompletedExceptionally()) Some(-1)
    else {
      val res = completion.getNow(null)
      Some(if (res == null) -1 else res.intValue())
    }
  }

  final def setOrCheckCachedExitCode(value: Int): Boolean =
    if (value < 0) checkIfExited() else setCachedExitCode(value)

  final def setCachedExitCode(value: Int): Boolean = {
    val ok = completion.complete(value)
    if (ok) close()
    ok
  }

  protected final def checkAndSetExitCode(): Boolean =
    getExitCodeImpl.exists(setCachedExitCode)

  def onExitApply[A <: AnyRef](
      fn: function.Function[java.lang.Integer, A]
  ): CompletableFuture[A] =
    completion.thenApply(fn)

  def onExitHandle[A <: AnyRef](
      fn: function.BiFunction[java.lang.Integer, Throwable, A]
  ): CompletableFuture[A] =
    if (LinktimeInfo.isMultithreadingEnabled)
      completion.handleAsync(fn)
    else
      completion.handle(fn)

  override def parent(): Optional[ProcessHandle] =
    if (hasExited) Optional.empty()
    else ProcessHandleImpl.parentOf(pid(), ProcessTable.Unknown)

  override def children(): Stream[ProcessHandle] =
    if (hasExited) Stream.empty()
    else ProcessHandleImpl.children(pid(), ProcessTable.Unknown, false)

  override def descendants(): Stream[ProcessHandle] =
    if (hasExited) Stream.empty()
    else ProcessHandleImpl.children(pid(), ProcessTable.Unknown, true)

  override final def destroy(): Boolean = destroy(force = false)
  override final def destroyForcibly(): Boolean = destroy(force = true)
  @inline private def destroy(force: Boolean) =
    hasExited || destroyImpl(force = force)

  private def waitForWith(check: => Boolean) =
    hasExited || exitedWhileInterrupted() || check && hasExited

  // Single-threaded exit checkers do not observe a pending interrupt.
  private def exitedWhileInterrupted(): Boolean =
    Thread.currentThread().isInterrupted() && (checkIfExited() || {
      Thread.interrupted()
      throw new InterruptedException()
    })

  def waitFor(): Boolean = waitForWith(exitChecker.waitAndReapSome(0, None))

  def waitFor(timeout: scala.Long, unit: TimeUnit): Boolean =
    hasExited || timeout > 0L &&
      waitForWith(exitChecker.waitAndReapSome(timeout, Some(unit)))

  def waitFor(duration: java.time.Duration): Boolean = {
    // Be robust to SN CI uncertainty, use only JDK 8 methods

    var unit = TimeUnit.NANOSECONDS

    val timeout: scala.Long =
      try {
        duration.toNanos()
      } catch {
        /* Note: nanoseconds < 1 second will be lost
         * after approx 292 years, 3 months, 9.7 days and change.
         * Avoiding that loss is an exercise for the reader.
         * Good problem to have when your machine stays up that long.
         */
        case _: ArithmeticException =>
          unit = TimeUnit.SECONDS
          duration.getSeconds()
      }

    waitFor(timeout, unit)
  }

  override def onExit(): CompletableFuture[ProcessHandle] =
    onExitApply(_ => this: ProcessHandle)

  override def info(): ProcessHandle.Info = processInfo

  override def compareTo(other: ProcessHandle): Int =
    ProcessHandleImpl.compare(this, other)
  override def equals(that: Any): Boolean = ProcessHandleImpl.equal(this, that)
  override def hashCode(): Int = java.lang.Long.hashCode(pid())
  override def toString: String =
    s"Process[pid=${pid()}, exitValue=${getCachedExitCode.getOrElse("\"not exited\"")}"

  protected object ProcessExitCheckerCompletion extends ProcessExitChecker {
    override def close(): Unit = {}
    override def waitAndReapSome(
        timeout: Long,
        unitOpt: Option[TimeUnit]
    ): Boolean =
      unitOpt.fold { completion.get(); true } { unit =>
        timeout > 0L && {
          try { completion.get(timeout, unit); true }
          catch { case _: TimeoutException => false }
        }
      }
  }

}
