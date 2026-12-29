package scala.scalanative.nio.net

import java.lang.impl.Interruptible
import java.nio.channels.{AsynchronousCloseException, ClosedChannelException}
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock

import scala.scalanative.meta.LinktimeInfo.{isApple, isWindows}
import scala.scalanative.posix.pthread.pthread_self
import scala.scalanative.posix.sys.socket
import scala.scalanative.posix.sys.types.pthread_t
import scala.scalanative.posix.{errno, fcntl, unistd}
import scala.scalanative.runtime.IOPoller
import scala.scalanative.runtime.io.unix.Wakeup
import scala.scalanative.runtime.io.{BuiltinIOPoller, IOWait, ReadyCallback}
import scala.scalanative.unsafe._

/** Owns one non-blocking socket descriptor (N1, N3).
 *
 *  Every syscall on the fd runs between [[acquire]] and [[release]]. [[close]]
 *  marks the descriptor closed at once, but the real `close(2)` is deferred
 *  until the last in-flight operation leaves, so an fd number is never reused
 *  under a thread that is still inside a syscall on it.
 *
 *  [[await]] is the only place a thread waits for readiness, and [[close]]
 *  releases every waiter without blocking:
 *    - a virtual thread parks on its scheduler's [[IOPoller]] with this fd's
 *      cancellation flag (this object). `close` sets the flag, then calls
 *      `poller.wakeup(fd)`: the poller checks the flag after registering the
 *      waiter, so the wakeup either finds the waiter or the waiter sees the
 *      flag, even when it has not parked yet;
 *    - a platform (or pinned virtual) thread waits in `poll(2)` on the fd and
 *      on a cancel descriptor (an eventfd or a pipe, kept while such waits
 *      last, so idle channels cost no extra fds). `close` makes it readable. On
 *      Windows such a thread parks on the builtin poller like a virtual thread
 *      instead (see `IOWait`).
 *  Leases are a counter with a closing bit, changed by CAS, so an operation
 *  takes no lock. `close` sets the bit while holding a lease of its own, then
 *  wakes waiters under `lock`; registration and the closed check happen under
 *  the same lock, so no wakeup can fall between them. Interrupts reach this
 *  class as a close: the channel closes itself from `onInterrupt`.
 *
 *  Blocking mode. A connected stream socket may clear `O_NONBLOCK`
 *  ([[enterBlockingMode]]) so that a platform thread makes one blocking call
 *  instead of `EAGAIN`, a wait and a retry, which costs several microseconds
 *  per round trip on cheap sockets. The first virtual thread to use the fd, or
 *  a switch of the channel to non-blocking mode, sets `O_NONBLOCK` again for
 *  good ([[leaveBlockingMode]]), as no carrier may block in a syscall. A thread
 *  inside such a call is recorded ([[beginDirect]]), and `close` ends the call:
 *    - on a stream socket (`stream`) with `shutdown(2)`, which ends blocked
 *      reads and writes, then a signal to each recorded thread: a call that was
 *      just starting can miss the shutdown;
 *    - on any other fd (pipes, datagram sockets) by `dup2` of a placeholder
 *      over the fd, so a call that has not started yet fails at once, then a
 *      signal to each recorded thread, so a call that has started fails with
 *      `EINTR`. The record is cleared under `lock`, which `close` holds while
 *      signalling, so a signal never reaches a thread that has moved on.
 *  Without the signal handler (the application has its own) such an fd stays
 *  non-blocking. On Windows only stream sockets block: `shutdown` fails the
 *  calls that start later and `CancelIoEx` ends the blocked ones.
 *
 *  This object owns the fd, so it parks with [[IOPoller.parkOwned]] (callers
 *  wait only after `EAGAIN`), and the poller may keep the fd registered between
 *  waits. Every poller it parked on gets [[IOPoller.release]] right before the
 *  `close(2)`, so a reused fd number never inherits that registration.
 */
final class NetFd(val fd: Int, stream: Boolean = true)
    extends IOPoller.Cancellation {
  import NetFd._

  // Waiter registration, the cancel fd and the blocking-mode flags.
  private val lock = new ReentrantLock()
  // Leases in the low bits, plus the Closing bit.
  private val state = new AtomicInteger()
  // Guarded by `lock`: blocking mode may not come back.
  private var nonBlockingForGood = false
  // O_NONBLOCK is clear; written under `lock`.
  @volatile private var blockingMode = false

  /** Set once `SO_LINGER` may ask close to wait for queued output. */
  @volatile private[net] var lingers = false

  /** Set before `shutdown(SHUT_WR)`, so writes it fails see it. */
  @volatile private[net] var outputShut = false
  // Under `lock`: the threads inside a call that may block, by direction.
  private var readerInCall = false
  private var readerThread: pthread_t = _
  private var writerInCall = false
  private var writerThread: pthread_t = _
  private var readerPoller: IOPoller = _
  private var writerPoller: IOPoller = _
  private var cancel: Wakeup = _
  private var cancelUsers = 0 // waits on `cancel`, under `lock`
  private var owners: List[IOPoller] = Nil // every poller parked on, to release

  private def closing: Boolean = (state.get() & Closing) != 0

  /** Takes `lock`. An interrupt closes the channel, which needs `lock` in
   *  [[wakeAll]], so that must not run on a thread that holds `lock`: the
   *  result goes to [[unlock]], which runs it if an interrupt came meanwhile.
   */
  private def lockQuietly(): AnyRef = {
    val suspended = Interruptible.suspend()
    lock.lock()
    suspended
  }

  private def unlock(suspended: AnyRef): Unit = {
    lock.unlock()
    Interruptible.resume(suspended)
  }

  /** Leases the fd; throws `ClosedChannelException` once closed. */
  def acquire(): Unit =
    if (!tryAcquire()) throw new ClosedChannelException()

  private def tryAcquire(): Boolean = {
    var s = state.get()
    while ((s & Closing) == 0 && !state.compareAndSet(s, s + 1))
      s = state.get()
    (s & Closing) == 0
  }

  /** Ends a lease; the last one out after [[close]] closes the fd. Leases are
   *  only taken while open, so the count reaches zero with the bit set once.
   */
  def release(): Unit =
    if (state.decrementAndGet() == Closing) closeFd()

  @inline def use[T](body: Int => T): T = {
    acquire()
    try body(fd)
    finally release()
  }

  /** Throws `AsynchronousCloseException` if [[close]] ran (for operations that
   *  were in progress when it did).
   */
  def checkNotClosed(): Unit =
    if (closing) throw new AsynchronousCloseException()

  /** The cancellation flag a virtual thread parks with. */
  def isCancelled: Boolean = closing

  /** Marks the fd closed and releases its waiters. Never blocks. */
  def close(): Unit = {
    var s = state.get()
    var done = false
    while (!done) {
      if ((s & Closing) != 0) done = true // closed before
      else if (s == 0) {
        if (state.compareAndSet(0, Closing)) { closeFd(); done = true }
      } else if (state.compareAndSet(s, (s + 1) | Closing)) {
        // With a lease of its own: the fd stays open until the wakeups.
        try wakeAll()
        finally release()
        done = true
      }
      if (!done) s = state.get()
    }
  }

  private def wakeAll(): Unit = {
    val suspended = lockQuietly()
    try {
      if (cancel != null) cancel.signal()
      wake(readerPoller)
      wake(writerPoller)
      /* beginDirect checks `closing` under this lock, which this runs under
       * after setting it: either that thread sees the close or it is
       * recorded here and its call is ended.
       */
      if (readerInCall || writerInCall) {
        if (isWindows) WinSock.endBlockedCalls(fd)
        else if (stream) {
          socket.shutdown(fd, socket.SHUT_RDWR)
          // A recv that was just starting can miss the shutdown (macOS).
          if (signalHandlerInstalled) signalCallers()
        } else endCallsBySignal()
      }
    } finally unlock(suspended)
  }

  /** True while the fd is in blocking mode: a call on it may block. */
  def inBlockingMode: Boolean = blockingMode

  /** Clears `O_NONBLOCK` unless the fd has to stay non-blocking. Only for a
   *  connected stream socket whose blocked calls `shutdown(2)` ends, by a
   *  thread that is not an unpinned virtual thread, and holding no lease.
   *
   *  Does nothing while another operation holds a lease: it may have seen the
   *  fd non-blocking and be about to make a call that must not block (a virtual
   *  thread would block its carrier). The flag is set before the leases are
   *  read, and an operation reads it after taking its lease, so one of the two
   *  sees the other.
   */
  def enterBlockingMode(): Unit =
    if (canEndDirectCalls && tryAcquire()) {
      try {
        val suspended = lockQuietly()
        try
          if (!nonBlockingForGood && !blockingMode) {
            blockingMode = true
            val alone = (state.get() & ~Closing) == 1
            if (!alone || !setNonBlocking(false)) blockingMode = false
          }
        finally unlock(suspended)
      } finally release()
    }

  /** Whether `close` can always end a blocked call: on Apple systems a recv
   *  that was just starting can miss the shutdown, so stream sockets need the
   *  signal.
   */
  private def canEndDirectCalls: Boolean =
    if (isWindows) stream
    else if (stream) { if (isApple) signalHandlerInstalled else true }
    else signalHandlerInstalled && placeholderFd() >= 0

  /** Sets `O_NONBLOCK` for good: a virtual thread is about to wait on the fd,
   *  or an operation does not block. The caller holds a lease, so this works
   *  while closing too. A call that already blocks keeps blocking until data,
   *  an error or `close` ends it.
   */
  def leaveBlockingMode(): Unit = {
    val suspended = lockQuietly()
    try {
      nonBlockingForGood = true
      if (blockingMode) {
        if (!setNonBlocking(true))
          throw Net.socketException(
            if (isWindows) "ioctlsocket" else "fcntl",
            Net.lastError()
          )
        blockingMode = false
      }
    } finally unlock(suspended)
  }

  /** [[leaveBlockingMode]] without a lease (the channel went non-blocking);
   *  nothing to do once closed.
   */
  def leaveBlockingModeIfOpen(): Unit =
    if (tryAcquire()) {
      try leaveBlockingMode()
      finally release()
    }

  private def setNonBlocking(on: Boolean): Boolean =
    if (isWindows) WinSock.setNonBlocking(fd, on)
    else setNonBlockingPosix(on)

  private def setNonBlockingPosix(on: Boolean): Boolean = {
    val flags = fcntl.fcntl(fd, fcntl.F_GETFL, 0)
    flags != -1 && {
      val next =
        if (on) flags | fcntl.O_NONBLOCK else flags & ~fcntl.O_NONBLOCK
      next == flags || fcntl.fcntl(fd, fcntl.F_SETFL, next) != -1
    }
  }

  /** Before a call that may block, under a lease, by the only such thread for
   *  `events` (`IOPoller.Interest.Read` or `IOPoller.Interest.Write`); throws
   *  `AsynchronousCloseException` once closed. Pair with [[endDirect]]. After a
   *  close the call fails or returns early (EOF, `EINTR`, `EPIPE`, `EBADF`,
   *  `ENOTSOCK`): check [[checkNotClosed]] before reading its result.
   */
  def beginDirect(events: IOPoller.Interest): Unit = {
    val suspended = lockQuietly()
    try {
      if (closing) throw new AsynchronousCloseException()
      if (events == IOPoller.Interest.Read) {
        readerInCall = true
        readerThread = currentThread()
      } else {
        writerInCall = true
        writerThread = currentThread()
      }
    } finally unlock(suspended)
  }

  // Under `lock`. Never on Windows, where only stream sockets block.
  private def endCallsBySignal(): Unit = if (!isWindows) {
    // dup2 clears FD_CLOEXEC; the fd is closed soon, at the last lease.
    var rc = unistd.dup2(placeholderFd(), fd)
    while (rc < 0 && errno.errno == errno.EINTR)
      rc = unistd.dup2(placeholderFd(), fd)
    if (rc >= 0) fcntl.fcntl(fd, fcntl.F_SETFD, fcntl.FD_CLOEXEC)
    signalCallers()
  }

  // Under `lock`: the threads recorded by beginDirect get `EINTR`.
  private def signalCallers(): Unit = if (!isWindows) {
    if (readerInCall) NetFdWake.wake(readerThread)
    if (writerInCall) NetFdWake.wake(writerThread)
  }

  // Link-time guard: posixlib's pthread links a library Windows lacks.
  private def currentThread(): pthread_t =
    if (isWindows) readerThread // unused: only stream sockets block there
    else pthread_self()

  def endDirect(events: IOPoller.Interest): Unit = {
    val suspended = lockQuietly()
    try
      if (events == IOPoller.Interest.Read) readerInCall = false
      else writerInCall = false
    finally unlock(suspended)
  }

  private def wake(poller: IOPoller): Unit =
    if (poller != null) poller.wakeup(fd.toLong)

  // Once, with no lease left after the Closing bit: nothing else uses the fd.
  private def closeFd(): Unit = {
    var c: Wakeup = null
    var pollers: List[IOPoller] = Nil
    val suspended = lockQuietly()
    try { c = cancel; pollers = owners }
    finally unlock(suspended)
    pollers.foreach { p =>
      try p.release(fd.toLong)
      catch { case _: Throwable => () } // the fd is closed regardless
    }
    // A lingering close may wait: a blocking call lets a virtual thread's
    // carrier be compensated.
    if (isWindows) WinSock.close(fd, lingers)
    else {
      if (lingers) LingeringClose.close(fd) else unistd.close(fd)
      if (c != null) c.close()
    }
  }

  /** Registers `callback` with the builtin poller for one readiness of `events`
   *  (asynchronous channels: no thread waits). Like [[await]], call it only
   *  after `EAGAIN`, at most once per direction at a time. The poller is
   *  released at close like one parked on, and its [[IOPoller.release]] runs
   *  every callback still pending, so none outlives the fd. Returns false when
   *  the caller should retry at once; throws `AsynchronousCloseException` once
   *  closed.
   */
  def awaitAsync(
      events: IOPoller.Interest,
      callback: ReadyCallback
  ): Boolean = {
    val suspended = lockQuietly()
    try {
      if (closing) throw new AsynchronousCloseException()
      addOwner(BuiltinIOPoller)
      BuiltinIOPoller.awaitAsync(fd, events, callback)
    } finally unlock(suspended)
  }

  /** Drops a pending [[awaitAsync]] registration for `events`; its callback
   *  then never runs.
   */
  def cancelAsync(events: IOPoller.Interest, callback: ReadyCallback): Unit =
    BuiltinIOPoller.cancelAsync(fd, events, callback)

  // Under `lock`: a poller to release at close.
  private def addOwner(p: IOPoller): Unit =
    if (!owners.exists(_ eq p)) owners ::= p

  /** Waits until the fd may be ready for `events` (`IOPoller.Interest.Read` or
   *  `IOPoller.Interest.Write`), the deadline passes, or the fd is closed;
   *  spurious returns are allowed. The caller holds a lease and is the only
   *  waiter for that direction.
   */
  def await(events: IOPoller.Interest, deadlineNanos: Long): Unit = {
    val poller = IOWait.currentPoller()
    var cancelFd = -1
    val suspended = lockQuietly()
    try {
      if (closing) throw new AsynchronousCloseException()
      if (poller == null) {
        // Never on Windows, where every thread has a poller.
        if (!isWindows) {
          if (cancel == null) cancel = new Wakeup()
          cancelUsers += 1
          cancelFd = cancel.readFd
        }
      } else {
        if (events == IOPoller.Interest.Read) readerPoller = poller
        else writerPoller = poller
        addOwner(poller)
      }
    } finally unlock(suspended)
    try {
      if (poller != null)
        poller.parkOwned(fd.toLong, events, deadlineNanos, this)
      else IOWait.blockingWait(fd, events, deadlineNanos, cancelFd)
    } finally {
      var unused: Wakeup = null
      val suspendedAgain = lockQuietly()
      try {
        if (poller != null) {
          if (events == IOPoller.Interest.Read) readerPoller = null
          else writerPoller = null
        } else if (cancelFd >= 0) {
          cancelUsers -= 1
          if (cancelUsers == 0) { unused = cancel; cancel = null }
        }
      } finally unlock(suspendedAgain)
      // close signals `cancel` under `lock`, so it is not in use any more.
      if (unused != null) unused.close()
    }
  }
}

private object NetFd {
  // The state bit set by close; the lower bits count leases.
  final val Closing = 1 << 30

  /** Whether the handler that lets a signal end a blocked call is installed. */
  lazy val signalHandlerInstalled: Boolean =
    if (isWindows) false else NetFdWake.install() == 0

  /** Read-only `/dev/null`, put over a closing fd: a read returns EOF at once,
   *  any other call fails at once (EBADF, ENOTSOCK), and none raises SIGPIPE.
   *  Kept once opened; -1 while no descriptor is free, and tried again later.
   */
  def placeholderFd(): Int = {
    val fd = placeholder
    if (fd >= 0) fd else openPlaceholder()
  }

  @volatile private var placeholder = -1

  private def openPlaceholder(): Int = synchronized {
    if (placeholder < 0)
      placeholder = fcntl.open(c"/dev/null", fcntl.O_RDONLY | fcntl.O_CLOEXEC)
    placeholder
  }
}

@extern
private object LingeringClose {
  @blocking def close(fd: CInt): CInt = extern
}

@define("__SCALANATIVE_JAVALIB_NETFD_WAKE")
@extern
private object NetFdWake {
  @name("scalanative_netfd_wake_install")
  def install(): CInt = extern

  @name("scalanative_netfd_wake")
  def wake(thread: pthread_t): CInt = extern
}
