package scala.scalanative.nio.net

import java.lang.impl.Interruptible
import java.nio.channels.{AsynchronousCloseException, ClosedChannelException}
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock

import scala.scalanative.meta.LinktimeInfo.{isApple, isWindows}
import scala.scalanative.nio.FdIO
import scala.scalanative.posix.pthread.pthread_self
import scala.scalanative.posix.sys.socket
import scala.scalanative.posix.sys.types.pthread_t
import scala.scalanative.posix.{errno, fcntl, unistd}
import scala.scalanative.runtime.IOPoller
import scala.scalanative.runtime.io.unix.Wakeup
import scala.scalanative.runtime.io.{BuiltinIOPoller, IOWait, ReadyCallback}
import scala.scalanative.unsafe._

/** Owns one non-blocking socket or pipe descriptor.
 *
 *  Every syscall on the fd runs between [[acquire]] and [[release]]. [[close]]
 *  marks it closed and wakes all waiters without blocking; the real `close(2)`
 *  follows the last lease, so an fd number is never reused under a thread still
 *  using it. An interrupt reaches this class as a close.
 *
 *  A waiter ([[await]]) parks on its scheduler's [[IOPoller]], with this object
 *  as the cancellation flag, or, without a poller, polls the fd and a cancel
 *  descriptor. Registration and the closed check share `lock`, so no wakeup
 *  falls between them.
 *
 *  For platform threads the fd may be in blocking mode ([[enterBlockingMode]]):
 *  one blocking call is cheaper than `EAGAIN`, a wait and a retry. The first
 *  virtual thread to use it ends that mode for good, as no carrier may block.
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

  @volatile private var outputShut = false

  // Who waits or blocks, by direction; guarded by `lock`.
  private val reader = new Side()
  private val writer = new Side()

  private def side(events: IOPoller.Interest): Side =
    if (events == IOPoller.Interest.Read) reader else writer

  private var cancel: Wakeup = _
  private var cancelUsers = 0 // waits on `cancel`, under `lock`
  private var owners: List[IOPoller] = Nil // every poller parked on, to release

  /** Whether the write half was shut down. Set before `shutdown(2)`, so writes
   *  it fails see it.
   */
  def isOutputShut: Boolean = outputShut
  private[net] def setOutputShut(shut: Boolean): Unit = outputShut = shut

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
    while ((s & Closing) == 0 && !state.compareAndSet(s, (s + 1) | Closing))
      s = state.get()
    // Closed by this call, which holds a lease of its own: the fd stays open
    // until the wakeups. Without other leases there is nobody to wake.
    if ((s & Closing) == 0)
      try if (s != 0) wakeAll()
      finally release()
  }

  private def wakeAll(): Unit = {
    val suspended = lockQuietly()
    try {
      if (cancel != null) cancel.signal()
      wake(reader.poller)
      wake(writer.poller)
      /* beginDirect checks `closing` under this lock, which this runs under
       * after setting it: either that thread sees the close or it is
       * recorded here and its call is ended.
       */
      if (reader.inCall || writer.inCall) endBlockedCalls()
    } finally unlock(suspended)
  }

  /** Ends the calls recorded by [[beginDirect]] and makes ones that start later
   *  fail at once. Under `lock`, so a signal never reaches a thread that has
   *  left its call.
   *    - Windows, where only stream sockets block: `shutdown` and `CancelIoEx`;
   *    - a stream socket: `shutdown(2)`, then a signal to each thread, as a
   *      recv that was just starting can miss the shutdown (macOS);
   *    - any other fd (a pipe, a datagram socket): `dup2` of a placeholder over
   *      it, then the signal, which fails a started call with `EINTR`.
   */
  private def endBlockedCalls(): Unit =
    if (isWindows) WinSock.endBlockedCalls(fd)
    else if (stream) {
      socket.shutdown(fd, socket.SHUT_RDWR)
      if (signalHandlerInstalled) signalCallers()
    } else endCallsBySignal()

  /** True while the fd is in blocking mode: a call on it may block. */
  def inBlockingMode: Boolean = blockingMode

  /** Clears `O_NONBLOCK`, for a connected socket or a pipe; the caller holds no
   *  lease. Does nothing on an unpinned virtual thread, when the fd has to stay
   *  non-blocking, or when `close` could not end a blocked call.
   *
   *  Also does nothing while another operation holds a lease, as that one may
   *  have seen the fd non-blocking and be about to make a call that must not
   *  block. The flag is set before the leases are read, and an operation reads
   *  it after taking its lease, so one of the two sees the other.
   */
  def enterBlockingMode(): Unit =
    if (IOWait.threadMayBlock() && canEndDirectCalls && tryAcquire()) {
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
    else FdIO.setNonBlocking(fd, on)

  /** Before a call that may block, under a lease, by the only such thread for
   *  `events`; throws `AsynchronousCloseException` once closed. Pair with
   *  [[endDirect]]. After a close the call fails or returns early (EOF,
   *  `EINTR`, `EPIPE`, `EBADF`, `ENOTSOCK`): check [[checkNotClosed]] before
   *  reading its result.
   */
  def beginDirect(events: IOPoller.Interest): Unit = {
    val suspended = lockQuietly()
    try {
      if (closing) throw new AsynchronousCloseException()
      val s = side(events)
      s.inCall = true
      // Not on Windows, where only stream sockets block and need no signal;
      // posixlib's pthread links a library Windows lacks.
      if (!isWindows) s.thread = pthread_self()
    } finally unlock(suspended)
  }

  // Under `lock`. Never on Windows, where only stream sockets block.
  private def endCallsBySignal(): Unit = if (!isWindows) {
    // dup2 clears FD_CLOEXEC; the fd is closed soon, at the last lease.
    var rc = unistd.dup2(placeholderFd(), fd)
    while (rc < 0 && errno.errno == errno.EINTR)
      rc = unistd.dup2(placeholderFd(), fd)
    if (rc >= 0) FdIO.setCloseOnExec(fd)
    signalCallers()
  }

  // Under `lock`: the threads recorded by beginDirect get `EINTR`.
  private def signalCallers(): Unit = if (!isWindows) {
    if (reader.inCall) NetFdWake.wake(reader.thread)
    if (writer.inCall) NetFdWake.wake(writer.thread)
  }

  def endDirect(events: IOPoller.Interest): Unit = {
    val suspended = lockQuietly()
    try side(events).inCall = false
    finally unlock(suspended)
  }

  /** Puts the socket of `other`, non-blocking and owned by the caller, behind
   *  this fd. The caller holds a lease and excludes every other operation.
   *  Selectors must register the fd again. If it throws, the fd still names its
   *  old socket. Not on Windows.
   */
  private[net] def replaceWith(other: Int): Unit = {
    val suspended = lockQuietly()
    try {
      // Like close: parks register the new socket anew.
      owners.foreach(_.release(fd.toLong))
      // Before the fd names it, as the flag belongs to the socket.
      if (blockingMode && !FdIO.setNonBlocking(other, false))
        throw Net.socketException("fcntl", Net.lastError())
      var rc = NetCloexec.replace(other, fd)
      while (rc < 0 && errno.errno == errno.EINTR)
        rc = NetCloexec.replace(other, fd)
      if (rc < 0) throw Net.socketException("dup2", Net.lastError())
      // For Apple, which has no dup3. Cannot fail on an open fd.
      FdIO.setCloseOnExec(fd)
    } finally unlock(suspended)
  }

  private def wake(poller: IOPoller): Unit =
    if (poller != null) poller.wakeup(fd.toLong)

  // Once, with no lease left after the Closing bit: nothing else uses the fd.
  private def closeFd(): Unit = {
    val suspended = lockQuietly()
    val pollers =
      try owners
      finally unlock(suspended)
    // Before the close, so a reused fd number inherits no registration.
    pollers.foreach { p =>
      try p.release(fd.toLong)
      catch { case _: Throwable => () } // the fd is closed regardless
    }
    // A lingering close may wait: a blocking call lets a virtual thread's
    // carrier be compensated.
    if (isWindows) WinSock.close(fd, lingers)
    else if (lingers) {
      // BSD systems do not linger on a non-blocking socket.
      FdIO.setNonBlocking(fd, false)
      LingeringClose.close(fd)
    } else unistd.close(fd)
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

  /** Waits until the fd may be ready for `events`, the deadline passes, or the
   *  fd is closed; spurious returns are allowed. The caller holds a lease and
   *  is the only waiter for that direction.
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
        side(events).poller = poller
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
        if (poller != null) side(events).poller = null
        else if (cancelFd >= 0) {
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

  /** One direction's waiter: the poller it parked on, or the thread inside a
   *  call that may block.
   */
  final class Side {
    var poller: IOPoller = _
    var inCall = false
    var thread: pthread_t = _
  }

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
