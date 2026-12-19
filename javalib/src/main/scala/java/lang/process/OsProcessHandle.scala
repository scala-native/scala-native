package java.lang.process

import java.util.Optional
import java.util.concurrent.CompletableFuture
import java.util.function.Supplier
import java.util.stream.Stream
import java.{util => ju}

import scala.scalanative.concurrent.NativeExecutionContext
import scala.scalanative.meta.LinktimeInfo

/** Identity and process tree queries shared by all process handles. As in the
 *  JDK, handles of the same pid are equal; a handle of a pid that got reused is
 *  no longer alive.
 */
private[process] trait PidProcessHandle extends ProcessHandle {
  import OsProcessHandle._

  /** OS start time in epoch millis, or [[ProcessTable.Unknown]]. */
  protected def startMillis: Long

  override final def parent(): Optional[ProcessHandle] =
    if (!isAlive()) Optional.empty() else parentOf(pid(), startMillis)

  override final def children(): Stream[ProcessHandle] = tree(false)
  override final def descendants(): Stream[ProcessHandle] = tree(true)

  private def tree(recursive: Boolean): Stream[ProcessHandle] =
    if (!isAlive()) Stream.empty()
    else childrenOf(pid(), startMillis, recursive)

  override final def compareTo(other: ProcessHandle): Int = other match {
    case other: PidProcessHandle => java.lang.Long.compare(pid(), other.pid())
    case _ => throw new ClassCastException(other.getClass().getName())
  }

  override final def equals(that: Any): Boolean = that match {
    case other: PidProcessHandle => pid() == other.pid()
    case _                       => false
  }

  override final def hashCode(): Int = java.lang.Long.hashCode(pid())
}

/** Handle of any process, identified by its pid and start time. */
private[lang] final class OsProcessHandle private (
    _pid: Long,
    protected val startMillis: Long
) extends PidProcessHandle {
  import OsProcessHandle._
  import ProcessTable._

  private def isCurrent: Boolean = _pid == instance.currentPid()

  override def pid(): Long = _pid

  override def isAlive(): Boolean =
    sameStart(startMillis, instance.startTime(_pid))

  override def info(): ProcessHandle.Info = instance.info(_pid) match {
    // The pid might have been reused in the meantime
    case info if info != null && sameStart(startMillis, info.startMillis) =>
      info
    case _ => ProcessInfoImpl.empty
  }

  override def onExit(): CompletableFuture[ProcessHandle] = {
    if (isCurrent)
      throw new IllegalStateException("onExit for current process not allowed")
    if (LinktimeInfo.isMultithreadingEnabled)
      CompletableFuture.supplyAsync(new Supplier[ProcessHandle] {
        def get(): ProcessHandle = {
          var interrupted = false
          try {
            while (isAlive())
              try Thread.sleep(PollMillis)
              catch { case _: InterruptedException => interrupted = true }
          } finally if (interrupted) Thread.currentThread().interrupt()
          OsProcessHandle.this
        }
      })
    else {
      val result = new CompletableFuture[ProcessHandle]()
      NativeExecutionContext.queue.execute(new Runnable {
        def run(): Unit =
          if (!result.isDone())
            try {
              if (!isAlive()) result.complete(OsProcessHandle.this)
              else NativeExecutionContext.queue.execute(this)
            } catch { case t: Throwable => result.completeExceptionally(t) }
      })
      result
    }
  }

  override def supportsNormalTermination(): Boolean =
    instance.supportsNormalTermination

  override def destroy(): Boolean = destroy(force = false)
  override def destroyForcibly(): Boolean = destroy(force = true)

  private def destroy(force: Boolean): Boolean = {
    if (isCurrent)
      throw new IllegalStateException("destroy of current process not allowed")
    isAlive() && instance.terminate(_pid, startMillis, force)
  }

  override def toString(): String = _pid.toString
}

private[lang] object OsProcessHandle {
  import ProcessTable._

  private final val PollMillis = 50L

  lazy val current: ProcessHandle = {
    val pid = instance.currentPid()
    new OsProcessHandle(pid, instance.startTime(pid))
  }

  def of(pid: Long): Optional[ProcessHandle] = {
    if (pid == instance.currentPid()) Optional.of(current)
    else {
      val start = instance.startTime(pid)
      if (start == NotFound) Optional.empty()
      else Optional.of(new OsProcessHandle(pid, start))
    }
  }

  def allProcesses(): Stream[ProcessHandle] = {
    val res = new ju.ArrayList[ProcessHandle]()
    instance.list().forEach(e => res.add(new OsProcessHandle(e.pid, e.start)))
    res.stream()
  }

  private[process] def parentOf(
      pid: Long,
      startMillis: Long
  ): Optional[ProcessHandle] = {
    val e = instance.entry(pid)
    if (e == null || e.ppid <= 0 || !sameStart(startMillis, e.start))
      Optional.empty()
    else {
      val parentStart = instance.startTime(e.ppid)
      if (parentStart == NotFound || !mayBeChild(e.start, parentStart))
        Optional.empty()
      else Optional.of(new OsProcessHandle(e.ppid, parentStart))
    }
  }

  private[process] def childrenOf(
      pid: Long,
      startMillis: Long,
      recursive: Boolean
  ): Stream[ProcessHandle] = {
    val byParent = new ju.HashMap[java.lang.Long, ju.List[Entry]]()
    instance.list().forEach { e =>
      if (e.pid != e.ppid)
        byParent.computeIfAbsent(e.ppid, _ => new ju.ArrayList[Entry]()).add(e)
    }
    val res = new ju.ArrayList[ProcessHandle]()
    val parents = new ju.ArrayDeque[Entry]()
    parents.add(new Entry(pid, Unknown, startMillis))
    while (!parents.isEmpty()) {
      val parent = parents.poll()
      val kids = byParent.get(parent.pid)
      if (kids != null) kids.forEach { e =>
        if (mayBeChild(e.start, parent.start)) {
          res.add(new OsProcessHandle(e.pid, e.start))
          if (recursive) parents.add(e)
        }
      }
    }
    res.stream()
  }
}
