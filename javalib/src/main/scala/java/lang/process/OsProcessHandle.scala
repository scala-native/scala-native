package java.lang.process

import java.util.Optional
import java.util.concurrent.{CompletableFuture, ConcurrentHashMap}
import java.util.stream.Stream
import java.{util => ju}

import scala.scalanative.meta.LinktimeInfo

/** Identity and process tree queries shared by all process handles. As in the
 *  JDK, handles of the same pid are equal; a handle of a pid that got reused is
 *  no longer alive.
 */
private[process] trait PidProcessHandle extends ProcessHandle {
  import OsProcessHandle._

  /** OS start time in epoch millis, or [[ProcessTable.Unknown]]. */
  protected def startMillis: Long

  override def parent(): Optional[ProcessHandle] = parentOf(pid(), startMillis)

  override def children(): Stream[ProcessHandle] =
    childrenOf(pid(), startMillis, recursive = false)

  override def descendants(): Stream[ProcessHandle] =
    childrenOf(pid(), startMillis, recursive = true)

  override final def compareTo(other: ProcessHandle): Int =
    java.lang.Long.compare(pid(), other.pid())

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

  private[process] val exitFuture = new CompletableFuture[ProcessHandle]()

  private def isCurrent: Boolean = _pid == table.currentPid()

  override def pid(): Long = _pid

  override def isAlive(): Boolean = {
    val alive = sameStart(startMillis, table.startTime(_pid))
    if (!alive) exitFuture.complete(this)
    alive
  }

  override def info(): ProcessHandle.Info = table.info(_pid) match {
    // The pid might have been reused in the meantime
    case info if info != null && sameStart(startMillis, info.startMillis) =>
      info
    case _ => ProcessInfoImpl.empty
  }

  override def onExit(): CompletableFuture[ProcessHandle] = {
    if (isCurrent)
      throw new IllegalStateException("onExit for current process not allowed")
    ExitPoller.watch(this)
    exitFuture.copy()
  }

  override def supportsNormalTermination(): Boolean =
    table.supportsNormalTermination

  override def destroy(): Boolean = destroy(force = false)
  override def destroyForcibly(): Boolean = destroy(force = true)

  private def destroy(force: Boolean): Boolean = {
    if (isCurrent)
      throw new IllegalStateException("destroy of current process not allowed")
    isAlive() && table.terminate(_pid, force)
  }

  override def toString(): String = _pid.toString
}

private[lang] object OsProcessHandle {
  import ProcessTable._

  private[process] def table: ProcessTable = ProcessTable.instance

  lazy val current: ProcessHandle = {
    val pid = table.currentPid()
    new OsProcessHandle(pid, table.startTime(pid))
  }

  def of(pid: Long): Optional[ProcessHandle] = {
    val child = GenericProcessWatcher.lookup(pid)
    if (child != null && child.isAlive()) Optional.of(child)
    else if (pid == table.currentPid()) Optional.of(current)
    else {
      val start = table.startTime(pid)
      if (start == NotFound) Optional.empty()
      else Optional.of(new OsProcessHandle(pid, start))
    }
  }

  def allProcesses(): Stream[ProcessHandle] = {
    val res = new ju.ArrayList[ProcessHandle]()
    table.list().forEach(e => res.add(new OsProcessHandle(e.pid, e.start)))
    res.stream()
  }

  private[process] def parentOf(
      pid: Long,
      startMillis: Long
  ): Optional[ProcessHandle] = {
    val e = table.entry(pid)
    if (e == null || e.ppid <= 0 || !sameStart(startMillis, e.start))
      Optional.empty()
    else {
      val parentStart = table.startTime(e.ppid)
      // A parent started later is a new process reusing the pid
      if (parentStart == NotFound ||
          (parentStart != Unknown && e.start != Unknown &&
          parentStart > e.start))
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
    table.list().forEach { e =>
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
        // A child started earlier belongs to a former owner of the pid
        if (e.start == Unknown || parent.start == Unknown ||
            e.start >= parent.start) {
          res.add(new OsProcessHandle(e.pid, e.start))
          if (recursive) parents.add(e)
        }
      }
    }
    res.stream()
  }

  /** Completes onExit futures of non-child processes by polling. Without
   *  multithreading, only isAlive calls complete them.
   */
  private object ExitPoller {
    private final val IntervalMillis = 50L
    // Keyed by the future: distinct handles of one pid are equal
    private val watched =
      new ConcurrentHashMap[CompletableFuture[ProcessHandle], OsProcessHandle]
    private var running = false

    def watch(handle: OsProcessHandle): Unit =
      if (LinktimeInfo.isMultithreadingEnabled) {
        if (handle.isAlive()) {
          watched.put(handle.exitFuture, handle)
          startPolling()
        }
      } else handle.isAlive()

    private def startPolling(): Unit = synchronized {
      if (!running) {
        running = true
        val t = new Thread(() => poll(), "ProcessHandle exit poller")
        t.setDaemon(true)
        t.start()
      }
    }

    private def poll(): Unit = {
      var keepPolling = true
      while (keepPolling) {
        try Thread.sleep(IntervalMillis)
        catch { case _: InterruptedException => () }
        watched.forEach { (f, handle) =>
          if (f.isDone() || !handle.isAlive()) watched.remove(f)
        }
        synchronized {
          if (watched.isEmpty()) {
            running = false
            keepPolling = false
          }
        }
      }
    }
  }
}
