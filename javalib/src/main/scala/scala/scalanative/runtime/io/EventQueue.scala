package scala.scalanative.runtime.io

import java.io.IOException
import java.lang.impl.Interruptible
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock

import scala.annotation.tailrec

import scala.scalanative.libc.errno.errno
import scala.scalanative.meta.LinktimeInfo._
import scala.scalanative.posix.errno.EINTR
import scala.scalanative.runtime.IOPoller.Interest
import scala.scalanative.runtime.io.unix.{EpollQueue, KqueueQueue, PollQueue}
import scala.scalanative.runtime.io.windows.IocpQueue

/** Readiness queue over epoll (Linux), kqueue (macOS, FreeBSD), `poll(2)` or an
 *  IO completion port (Windows, sockets only).
 *
 *  Handles carry an interest set (`0` = disarmed), a mode and a token reported
 *  with their events. [[EventQueue.Mode.OneShot]] reports once (on kqueue once
 *  per direction), [[EventQueue.Mode.LevelTriggered]] on every [[poll]] while
 *  ready, [[EventQueue.Mode.EdgeTriggered]] when a direction becomes ready (and
 *  once at registration if it already is); the owner must then read or write
 *  until `EAGAIN` before relying on another event. `poll(2)` has no edge mode
 *  ([[supportsEdgeTriggered]]), nor has the completion port. A registered
 *  handle that can no longer be watched (on `poll(2)`, a closed one) is
 *  reported once as [[EventQueue.Readiness.Error]]. [[poll]] is
 *  single-consumer; the rest is thread-safe.
 */
abstract class EventQueue private[io] () extends AutoCloseable {
  import EventQueue._

  def backend: Backend

  /** Whether [[EventQueue.Mode.EdgeTriggered]] is accepted. */
  final def supportsEdgeTriggered: Boolean = backend.supportsEdgeTriggered

  // Not a monitor: a contended monitor parks a virtual thread's carrier.
  private val lock = new ReentrantLock()

  /** Takes the lock. A close on interrupt may use this queue, so it must not
   *  run on a thread that holds the lock: the result goes to [[unlock]], which
   *  runs it if an interrupt came meanwhile.
   */
  protected final def acquire(): AnyRef = {
    val suspended = Interruptible.suspend()
    lock.lock()
    suspended
  }

  protected final def unlock(suspended: AnyRef): Unit = {
    lock.unlock()
    Interruptible.resume(suspended)
  }

  @inline protected final def locked[T](body: => T): T = {
    val suspended = acquire()
    try body
    finally unlock(suspended)
  }

  protected final val handles = new HandleTable

  @volatile private var closed = false
  private var released = false // guarded by `lock`

  private val polling = new AtomicBoolean(false)
  private val wakePending = new AtomicBoolean(false)
  private val signalled = new AtomicBoolean(false)

  /** Native scratch space, owned by the polling thread. */
  protected final val scratch = new ScratchBuffer

  final def register(
      handle: Handle,
      interest: Interest,
      mode: Mode,
      token: Long
  ): Unit = update(handle, interest, mode, token, register = true)

  final def modify(
      handle: Handle,
      interest: Interest,
      mode: Mode,
      token: Long
  ): Unit = update(handle, interest, mode, token, register = false)

  /** No-op when `handle` is not registered. */
  final def unregister(handle: Handle): Unit = {
    val fd = toFd(handle)
    locked {
      ensureOpen()
      val state = handles.state(fd)
      if (state.isRegistered) {
        disarm(fd, state)
        handles(fd) = state.unregistered
      }
    }
  }

  final def poll(events: Events, timeoutNanos: Long): Int = {
    if (events == null) throw new NullPointerException("events")
    // Open check and claim under the lock `close` takes: a close either
    // comes first (this throws) or sees the claim and leaves releasing the
    // kernel objects to this poll's `finally`.
    locked {
      ensureOpen()
      if (!polling.compareAndSet(false, true))
        throw new IllegalStateException("another thread is polling")
    }

    try {
      val deadline =
        if (timeoutNanos > 0) System.nanoTime() + timeoutNanos else 0L
      pollUntil(events, timeoutNanos, deadline)
    } finally {
      polling.set(false)
      if (closed) release()
    }
  }

  final def wakeup(): Unit =
    if (!closed) {
      wakePending.set(true)
      signal()
    }

  final def close(): Unit = {
    val first = locked {
      val wasOpen = !closed
      closed = true
      wasOpen
    }

    if (first) {
      signal()
      if (!polling.get()) release()
    }
  }

  final def isClosed: Boolean = closed

  /** Whether a thread is inside [[poll]], for tests. */
  private[io] def isPolling: Boolean = polling.get()

  /** A descriptor that polls readable (on Windows, an event that is set) while
   *  this queue has events to report or a wakeup pending, so a waiter can park
   *  on its readiness (for example on an
   *  [[scala.scalanative.runtime.IOPoller]]). Before each park, call [[poll]]
   *  with a zero timeout until it reports nothing: a completion port watches
   *  level-triggered sockets again only then. Waitable objects registered with
   *  [[IocpQueue.addWaitable]] do not set the event. `-1` when the backend has
   *  none (`poll(2)`). Valid until [[close]].
   */
  private[scalanative] def readinessHandle: Int

  /** Kernel descriptors owned by this queue, for tests. */
  private[io] def internalHandles: List[Int]

  /** Applies `next` to the kernel, under `lock`; returns whether the handle is
   *  now in the kernel (or poll set).
   */
  protected def arm(fd: Int, current: HandleState, next: HandleState): Boolean

  /** One kernel wait; returns the events written or -1 after `EINTR`. */
  protected def waitKernel(events: Events, timeoutNanos: Long): Int

  /** Makes the kernel wait return. Under `lock`. */
  protected def signalKernel(): Unit

  /** Closes kernel objects once, under `lock`, with no poll running. */
  protected def releaseKernel(): Unit

  /** Call after draining the wakeup object. */
  protected final def wakeConsumed(): Unit = signalled.set(false)

  /** Signals the kernel without a user-visible wakeup. */
  protected final def signal(): Unit =
    if (signalled.compareAndSet(false, true)) locked {
      if (!released) signalKernel()
    }

  /** Writes an event at `idx` if `fd` is still registered with the arm
   *  `generation` the kernel reported; returns whether it did. Events of an
   *  older arm are dropped: that arm's token may already be replaced. Under
   *  `lock`, so the generation check and the token read see one registration.
   */
  protected final def emit(
      events: Events,
      idx: Int,
      fd: Int,
      generation: Int,
      flags: Readiness
  ): Boolean = {
    val table = handles
    val state = table.state(fd)
    state.isRegistered && state.generation == generation && {
      events.set(idx, table.token(fd), fd, flags)
      true
    }
  }

  /** -1 for `EINTR` (the caller retries), otherwise throws. */
  protected final def waitFailed(what: String): Int = {
    val err = errno
    if (err == EINTR) -1 else throw ioException(what, err)
  }

  /** Waits until an event, a wakeup, close or the deadline; retries after
   *  `EINTR` and internal wakeups.
   */
  @tailrec private def pollUntil(
      events: Events,
      timeoutNanos: Long,
      deadline: Long
  ): Int = {
    val remaining =
      if (wakePending.get() || closed) 0L
      else if (timeoutNanos <= 0) timeoutNanos
      else Math.max(0L, deadline - System.nanoTime())

    val n = waitKernel(events, remaining)
    val woken = wakePending.get() && wakePending.getAndSet(false)

    // n < 0 is EINTR: the check did not complete, so retry even a zero wait.
    if (n > 0 || woken || closed || (remaining == 0L && n == 0)) Math.max(n, 0)
    else if (timeoutNanos > 0 && deadline - System.nanoTime() <= 0) 0
    else pollUntil(events, timeoutNanos, deadline)
  }

  private def release(): Unit = locked {
    if (!released) {
      released = true
      releaseKernel()
    }
  }

  private def update(
      handle: Handle,
      interest: Interest,
      mode: Mode,
      token: Long,
      register: Boolean
  ): Unit = {
    val fd = toFd(handle)
    checkArgs(interest, mode)
    locked {
      ensureOpen()
      if (register) handles.add(fd)
      val table = handles
      val current = table.state(fd)
      if (register && current.isRegistered)
        throw new IllegalStateException(s"handle $fd is already registered")
      if (!register && !current.isRegistered)
        throw new IllegalStateException(s"handle $fd is not registered")

      // A fresh generation per attempt, also after a failed one: events of a
      // failed arm must not match its retry.
      val next = current.rearmed(interest, mode, table.nextGeneration(fd))
      val oldToken = table.token(fd)

      // Publish first: `poll` drops events of unregistered handles.
      table.set(fd, next.registered(current.inKernel), token)
      val inKernel =
        try arm(fd, current, next)
        catch {
          case ex: Throwable =>
            table.set(fd, current, oldToken)
            throw ex
        }
      table(fd) = next.registered(inKernel)
    }
  }

  /** Removes the handle from the kernel, ignoring errors. Under `lock`. */
  private def disarm(fd: Int, state: HandleState): Unit =
    try arm(fd, state, state.unregistered)
    catch { case _: IOException => () }

  private def ensureOpen(): Unit =
    if (closed) throw new IllegalStateException("EventQueue is closed")

  private def toFd(handle: Handle): Int = {
    if (handle < 0 || handle > Int.MaxValue)
      throw new IllegalArgumentException(s"invalid handle: $handle")
    handle.toInt
  }

  private def checkArgs(interest: Interest, mode: Mode): Unit = {
    if (interest.hasAny(~Interest.ReadWrite))
      throw new IllegalArgumentException(s"invalid interest set: $interest")
    if (!Mode.isValid(mode))
      throw new IllegalArgumentException(s"invalid mode: $mode")
    if (mode == Mode.EdgeTriggered && !supportsEdgeTriggered)
      throw new UnsupportedOperationException(
        s"$backend does not support edge-triggered handles"
      )
  }
}

object EventQueue {

  /** A POSIX file descriptor; wide enough for a Windows `SOCKET`. */
  type Handle = Long

  /** When a registered handle reports events. */
  type Mode = Int
  object Mode {

    /** Once, then the handle is disarmed until `modify`. */
    final val OneShot = 0

    /** On every `poll` while the handle is ready. */
    final val LevelTriggered = 1

    /** When a direction becomes ready. */
    final val EdgeTriggered = 2

    private[io] def isValid(mode: Mode): Boolean =
      mode >= OneShot && mode <= EdgeTriggered
  }

  /** What an event reports: a set of the bits below. */
  type Readiness = Int
  object Readiness {
    final val Readable = 1
    final val Writable = 2

    /** The handle failed, or can no longer be watched. */
    final val Error = 4

    /** The peer closed its end. */
    final val HangUp = 8
  }

  sealed abstract class Backend(
      val name: String,
      val supportsEdgeTriggered: Boolean
  ) {
    override def toString(): String = name
  }

  object Backend {
    case object Epoll extends Backend("epoll", true)
    case object Kqueue extends Backend("kqueue", true)
    case object Poll extends Backend("poll", false)
    case object Iocp extends Backend("iocp", false)
  }

  /** Reusable, caller-owned result buffer. Not thread-safe. */
  final class Events(val capacity: Int) {
    if (capacity <= 0 || capacity > Events.MaxCapacity)
      throw new IllegalArgumentException(
        s"capacity must be in 1..${Events.MaxCapacity}: $capacity"
      )
    private val tokens = new Array[Long](capacity)
    private val handles = new Array[Long](capacity)
    private val flagsArray = new Array[Readiness](capacity)

    def token(i: Int): Long = tokens(i)
    def handle(i: Int): Handle = handles(i)
    def flags(i: Int): Readiness = flagsArray(i)

    private[io] def set(
        i: Int,
        token: Long,
        fd: Int,
        flags: Readiness
    ): Unit = {
      tokens(i) = token
      handles(i) = fd.toLong
      flagsArray(i) = flags
    }
  }

  object Events {

    /** Largest capacity: its kernel event buffer (at most 64 bytes per event)
     *  must stay addressable with `Int` sizes.
     */
    final val MaxCapacity = Int.MaxValue / 64
  }

  /** Backends usable on this platform, best first. */
  val availableBackends: List[Backend] =
    if (isWindows) List(Backend.Iocp)
    else if (isLinux) List(Backend.Epoll, Backend.Poll)
    else if (isApple || isFreeBSD) List(Backend.Kqueue, Backend.Poll)
    else List(Backend.Poll)

  /** Opens a queue on the best backend for this platform. */
  def open(): EventQueue = open(
    availableBackends.headOption.getOrElse(
      throw new UnsupportedOperationException(
        "EventQueue is not supported on this platform yet"
      )
    )
  )

  /** @throws UnsupportedOperationException if `backend` is not available */
  def open(backend: Backend): EventQueue = {
    def unavailable() = throw new UnsupportedOperationException(
      s"EventQueue backend $backend is not available on this platform"
    )

    // Link-time conditions keep other platforms' syscalls out of the binary.
    backend match {
      case Backend.Iocp =>
        if (isWindows) new IocpQueue() else unavailable()
      case Backend.Epoll =>
        if (isLinux) new EpollQueue() else unavailable()
      case Backend.Kqueue =>
        if (isApple || isFreeBSD) new KqueueQueue() else unavailable()
      case Backend.Poll =>
        if (isWindows) unavailable() else new PollQueue()
    }
  }
}
