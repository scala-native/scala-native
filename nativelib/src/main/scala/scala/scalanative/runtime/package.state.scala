package scala.scalanative.runtime

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.LockSupport

import scala.scalanative.meta.LinktimeInfo.isMultithreadingEnabled

// Extracted fields from runtime package to ensure it does not require initialization
private[scalanative] object MainThreadShutdownContext {
  @volatile var shutdownThread: Thread = _
  private final val ShutdownNotStarted = 0
  private final val ShutdownOnExit = 1
  private final val ShutdownOnSignal = 2
  private val shutdownCause = new AtomicInteger(ShutdownNotStarted)

  def hasStarted: Boolean = shutdownCause.get() != ShutdownNotStarted
  def gracefully: Boolean = shutdownCause.get() != ShutdownOnSignal

  def claimExit(): Unit =
    shutdownCause.compareAndSet(ShutdownNotStarted, ShutdownOnExit)

  def claimSignal(): Boolean = {
    val claimed =
      shutdownCause.compareAndSet(ShutdownNotStarted, ShutdownOnSignal)
    if (claimed) signal()
    claimed
  }

  def inShutdown: Boolean = shutdownThread != null

  /* Notify that thread has  */
  def onThreadFinished(thread: Thread): Unit = if (!thread.isDaemon()) signal()
  def onTaskEnqueued(): Unit = signal()

  private def signal() =
    if (isMultithreadingEnabled)
      if (inShutdown)
        LockSupport.unpark(shutdownThread)
}

private object ExecInfo {
  var filename: String = null
  var startTime: Long = 0L
}
