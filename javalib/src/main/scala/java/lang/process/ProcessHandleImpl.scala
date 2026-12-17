package java.lang.process

import java.util.Optional
import java.util.concurrent.{CompletableFuture, ConcurrentHashMap}
import java.util.stream.Stream
import java.{util => ju}

import scala.scalanative.meta.LinktimeInfo

/** Handle of any process identified by its pid and start time. */
private[lang] final class ProcessHandleImpl private (
    _pid: Long,
    private[process] val startMillis: Long
) extends ProcessHandle {
  import ProcessHandleImpl._
  import ProcessTable._

  // Completed by the exit poller, created on first onExit()
  @volatile private[process] var exitFuture: CompletableFuture[ProcessHandle] =
    _

  private def isCurrent: Boolean = _pid == table.currentPid()

  override def pid(): Long = _pid

  override def isAlive(): Boolean = {
    val alive = sameStart(startMillis, table.startTime(_pid))
    if (!alive) {
      val f = exitFuture
      if (f != null) f.complete(this)
    }
    alive
  }

  override def parent(): Optional[ProcessHandle] =
    parentOf(_pid, startMillis)

  override def children(): Stream[ProcessHandle] =
    ProcessHandleImpl.children(_pid, startMillis, recursive = false)

  override def descendants(): Stream[ProcessHandle] =
    ProcessHandleImpl.children(_pid, startMillis, recursive = true)

  override def info(): ProcessHandle.Info = {
    val info = table.info(_pid)
    // The pid might have been reused in the meantime
    if (isAlive()) info else ProcessInfoImpl.empty
  }

  override def onExit(): CompletableFuture[ProcessHandle] = {
    if (isCurrent)
      throw new IllegalStateException(
        "onExit for current process not allowed"
      )
    ExitPoller.watch(this).copy()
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

  override def compareTo(other: ProcessHandle): Int =
    ProcessHandleImpl.compare(this, other)

  override def equals(that: Any): Boolean = ProcessHandleImpl.equal(this, that)

  override def hashCode(): Int = java.lang.Long.hashCode(_pid)

  override def toString(): String = _pid.toString
}

private[lang] object ProcessHandleImpl {
  import ProcessTable._

  private[process] def table: ProcessTable = ProcessTable.instance

  lazy val current: ProcessHandle = {
    val pid = table.currentPid()
    new ProcessHandleImpl(pid, table.startTime(pid))
  }

  def of(pid: Long): Optional[ProcessHandle] = {
    val child = GenericProcessWatcher.lookup(pid)
    if (child != null && child.isAlive()) Optional.of(child)
    else if (pid == table.currentPid()) Optional.of(current)
    else {
      val start = table.startTime(pid)
      if (start == NotFound) Optional.empty()
      else Optional.of(new ProcessHandleImpl(pid, start))
    }
  }

  def allProcesses(): Stream[ProcessHandle] = {
    val res = new ju.ArrayList[ProcessHandle]()
    val it = table.list().iterator()
    while (it.hasNext()) {
      val e = it.next()
      res.add(new ProcessHandleImpl(e.pid, e.start))
    }
    res.stream()
  }

  private[process] def parentOf(
      pid: Long,
      startMillis: Long
  ): Optional[ProcessHandle] = {
    val ppid = table.parentPid(pid)
    if (ppid <= 0 || !sameStart(startMillis, table.startTime(pid)))
      Optional.empty()
    else {
      val parentStart = table.startTime(ppid)
      // A parent started later is a new process reusing the pid
      if (parentStart == NotFound ||
          (parentStart != Unknown && startMillis != Unknown &&
          parentStart > startMillis))
        Optional.empty()
      else Optional.of(new ProcessHandleImpl(ppid, parentStart))
    }
  }

  private[process] def children(
      pid: Long,
      startMillis: Long,
      recursive: Boolean
  ): Stream[ProcessHandle] = {
    val all = table.list()
    val res = new ju.ArrayList[ProcessHandle]()
    val parents = new ju.ArrayDeque[Array[Long]]()
    parents.add(Array(pid, startMillis))
    while (!parents.isEmpty()) {
      val parent = parents.poll()
      val it = all.iterator()
      while (it.hasNext()) {
        val e = it.next()
        if (e.ppid == parent(0) && e.pid != parent(0) &&
            (e.start == Unknown || parent(1) == Unknown ||
            e.start >= parent(1))) {
          res.add(new ProcessHandleImpl(e.pid, e.start))
          if (recursive) parents.add(Array(e.pid, e.start))
        }
      }
    }
    res.stream()
  }

  /* All handles of a pid are equal, as in the JDK. Handles held for a pid
   * that got reused stop being alive, so they are not confused in practice.
   */
  private[process] def compare(self: ProcessHandle, other: ProcessHandle) =
    java.lang.Long.compare(self.pid(), other.pid())

  private[process] def equal(self: ProcessHandle, that: Any): Boolean =
    that match {
      case other: ProcessHandleImpl    => self.pid() == other.pid()
      case other: GenericProcessHandle => self.pid() == other.pid()
      case _                           => false
    }

  /** Completes onExit futures of non-child processes by polling. */
  private object ExitPoller {
    private final val IntervalMillis = 50L
    // Keyed by the future: distinct handles of one pid are equal
    private val watched =
      new ConcurrentHashMap[CompletableFuture[ProcessHandle], ProcessHandleImpl]
    private var running = false

    def watch(handle: ProcessHandleImpl): CompletableFuture[ProcessHandle] = {
      var f = handle.exitFuture
      if (f == null) handle.synchronized {
        f = handle.exitFuture
        if (f == null) {
          f = new CompletableFuture[ProcessHandle]()
          handle.exitFuture = f
        }
      }
      // isAlive completes the future if the process is gone. Without
      // multithreading, only later isAlive calls can complete it.
      if (LinktimeInfo.isMultithreadingEnabled) {
        if (handle.isAlive()) {
          watched.put(f, handle)
          startPolling()
        }
      } else handle.isAlive()
      f
    }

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
        val it = watched.entrySet().iterator()
        while (it.hasNext()) {
          val entry = it.next()
          if (entry.getKey().isDone() || !entry.getValue().isAlive())
            it.remove()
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
