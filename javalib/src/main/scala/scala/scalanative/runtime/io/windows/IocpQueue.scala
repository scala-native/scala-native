package scala.scalanative.runtime.io
package windows

import java.io.IOException
import java.util.Arrays
import java.util.concurrent.ConcurrentHashMap

import scala.scalanative.runtime.IOPoller.Interest
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows.{ErrorHandlingApiOps, WinSocketApiExt}

/** [[EventQueue]] over an IO completion port (Windows). Each armed socket has
 *  one AFD poll request in flight, which completes on the port once the socket
 *  has an event of its interest; one-shot handles are then disarmed,
 *  level-triggered ones get a new request when the next wait starts, so their
 *  readiness is checked then and not when the event was taken (a request made
 *  at once would complete on readiness that the caller then consumes).
 *  Re-arming or disarming cancels the pending request; its completion still
 *  arrives and is dropped by its arm generation, which is also when its native
 *  memory is freed. Wakeups are packets posted to the port.
 *
 *  A handle added with [[IocpQueue.addWaitable]] (an event, a process) can be
 *  registered too: it is readable once signaled, watched by a wait completion
 *  packet. Any other handle must be a socket.
 *
 *  The readiness handle is an event that every poll completion and wakeup sets
 *  and each wait clears before taking packets, so it is set while this queue
 *  may have something to report; waits on other objects do not set it.
 */
private[io] class IocpQueue extends EventQueue {
  import EventQueue._
  import IocpQueue._

  def backend: Backend = Backend.Iocp

  private val port: Long = {
    val p = stackalloc[Long]()
    val err = WinIocp.createPort(p)
    if (err != 0) throw winException("CreateIoCompletionPort", err)
    !p
  }

  private val afd: Long = {
    val p = stackalloc[Long]()
    val err = WinIocp.openAfd(port, CompletionKey.Afd, p)
    if (err != 0) {
      WinIocp.closeHandle(port)
      throw winException("open \\Device\\Afd", err)
    }
    !p
  }

  private val ready: Long = {
    val p = stackalloc[Long]()
    val err = WinIocp.createEvent(p)
    if (err != 0) {
      WinIocp.closeHandle(afd)
      WinIocp.closeHandle(port)
      throw winException("CreateEvent", err)
    }

    addWaitable(!p)
    !p
  }

  private val targets = new FdTable[Target] // guarded by `lock`
  private var associations = 0 // made so far, makes contexts unique

  private var inFlight = 0 // requests whose completion has not been dequeued

  // Level-triggered handles to poll again when the next wait starts.
  private var repolls = new Array[Int](16)
  private var repollCount = 0

  private[io] def internalHandles: List[Int] = Nil

  private[scalanative] def readinessHandle: Int = ready.toInt

  protected def arm(
      fd: Int,
      current: HandleState,
      next: HandleState
  ): Boolean = {
    if (targets(fd) == null) targets(fd) = new Target
    val target = targets(fd)
    if (!current.isRegistered || target.base == 0L) {
      cancelRequest(target)
      cancelWait(target)
      target.base = baseOf(fd)
    }

    if (target.base == Waitable) {
      if (next.isArmed) associate(fd, next.generation) else cancelWait(target)
    } else {
      val pending = target.request != 0L
      cancelRequest(target)
      if (next.isArmed)
        try submit(fd, next.generation, next.interest)
        catch {
          case ex: Throwable =>
            // Put the previous request back. It cannot be kept until the new
            // one is accepted: a poll started beside it may never complete.
            if (pending)
              try submit(fd, current.generation, current.interest)
              catch {
                case _: Throwable =>
                  // The next wait tries again, or reports the handle; one
                  // already blocked has to start over.
                  deferRepoll(fd)
                  signal()
              }
            throw ex
        }
    }

    next.isArmed
  }

  protected def waitKernel(events: Events, timeoutNanos: Long): Int = {
    val capacity = events.capacity
    val entries = scratch.ensure(capacity, WinIocp.entrySize)
    val count = stackalloc[CInt]()
    WinIocp.resetEvent(ready)

    val failed = if (repollCount > 0) locked(submitRepolls(events)) else 0
    if (failed == capacity) {
      WinIocp.setEvent(ready) // more may be queued
      return failed
    }

    val max = capacity - failed
    val ms = if (failed > 0) 0 else timeoutMillis(timeoutNanos)
    val err =
      if (ms == 0) NonBlocking.await(port, entries, max, 0, count)
      else WinIocp.await(port, entries, max, ms, count)

    if (err != 0 && failed > 0) return failed // the next wait reports it
    if (err != 0) throw winException("GetQueuedCompletionStatusEx", err)
    if (!count == max) WinIocp.setEvent(ready) // more may be queued

    var written = failed
    var i = 0
    while (i < !count) {
      val key = WinIocp.entryKey(entries, i)
      if (key == CompletionKey.Wake) wakeConsumed()
      else if (key == CompletionKey.Afd) {
        val op = WinIocp.entryOverlapped(entries, i)
        if (completed(events, written, op)) written += 1
      } else if (key == CompletionKey.Wait) {
        val context = WinIocp.entryOverlapped(entries, i).toLong
        if (signaled(events, written, context)) written += 1
      }
      i += 1
    }
    written
  }

  protected def signalKernel(): Unit = {
    WinIocp.post(port, CompletionKey.Wake)
    WinIocp.setEvent(ready)
  }

  /** Cancels every request and waits (bounded) for their completions before
   *  freeing them; requests still pending after that are leaked, since the
   *  kernel may yet write to them.
   */
  protected def releaseKernel(): Unit = {
    WinIocp.cancelAll(afd)
    closeWaitPackets()
    drainRequests()
    WinIocp.closeHandle(afd)
    WinIocp.closeHandle(port)
    removeWaitable(ready)
    WinIocp.closeHandle(ready)
  }

  private def closeWaitPackets(): Unit = locked {
    targets.foreach { (_, target) =>
      if (target.packet != 0L) {
        WinIocp.cancelWaitPacket(target.packet)
        WinIocp.closeHandle(target.packet)
      }
    }
  }

  /** Frees the cancelled requests as they complete, for up to `DrainNanos`. */
  private def drainRequests(): Unit = {
    val entries = scratch.ensure(64, WinIocp.entrySize)
    val count = stackalloc[CInt]()
    val deadline = System.nanoTime() + DrainNanos
    while (inFlight > 0 && deadline - System.nanoTime() > 0) {
      if (WinIocp.await(port, entries, 64, 10, count) != 0) inFlight = 0
      else {
        var i = 0
        while (i < !count) {
          if (WinIocp.entryKey(entries, i) == CompletionKey.Afd) {
            WinIocp.freeOp(WinIocp.entryOverlapped(entries, i))
            inFlight -= 1
          }
          i += 1
        }
      }
    }
  }

  /** Under `lock`. */
  private def cancelRequest(target: Target): Unit =
    if (target.request != 0L) {
      WinIocp.cancel(afd, ptr(target.request))
      target.request = 0L
    }

  /** Under `lock`, with no request in flight for `fd`. */
  private def submit(fd: Int, generation: Int, interest: Interest): Unit = {
    val target = targets(fd)
    val op = WinIocp.newOp(fd, generation)
    if (op == null) throw new OutOfMemoryError("AFD poll request")
    val err = startPoll(op, target.base, afdEvents(interest))
    if (err != 0) {
      WinIocp.freeOp(op)
      throw winException("AFD poll", err)
    }

    target.request = addr(op)
    inFlight += 1
  }

  /** Hands poll request `op` to the kernel; returns 0 or a Win32 error code.
   *  Under `lock`.
   */
  private[io] def startPoll(op: CVoidPtr, socket: Long, events: Int): Int =
    WinIocp.poll(afd, op, socket, events, ready)

  /** Handles a dequeued poll request: emits its event at `idx` if its arm is
   *  current, then disarms or re-polls. Frees the request, after dropping it
   *  from its target: freed first, its address could be reused by a request
   *  made meanwhile, which the check would then clear.
   */
  private def completed(events: Events, idx: Int, op: CVoidPtr): Boolean = {
    val fd = WinIocp.opHandle(op)
    val generation = WinIocp.opGeneration(op)
    val result = WinIocp.opEvents(op)
    locked {
      inFlight -= 1
      val target = targets(fd)
      if (target.request == addr(op)) target.request = 0L
      WinIocp.freeOp(op)
      val table = handles
      val state = table.state(fd)
      val current = result >= 0 && state.isRegistered && state.inKernel &&
        state.generation == generation
      current && {
        val flags = eventFlags(result)
        if (flags == 0) !repoll(fd, state) && fail(events, idx, fd, state)
        else {
          val emitted = emit(events, idx, fd, generation, flags)
          if (!state.isLevelTriggered || result.hasAny(AfdEvents.LocalClose))
            table(fd) = state.disarmed
          else deferRepoll(fd)
          emitted
        }
      }
    }
  }

  /** Under `lock`. */
  private def cancelWait(target: Target): Unit =
    if (target.association != 0L) {
      target.association = 0L
      if (WinIocp.cancelWaitPacket(target.packet) == 2) {
        WinIocp.closeHandle(target.packet)
        target.packet = 0L
      }
    }

  /** Watches waitable object `fd` for the arm `generation`, in place of the
   *  association in flight, if any, which stays if this throws. Under `lock`.
   */
  private def associate(fd: Int, generation: Int): Unit = {
    // A packet holds one association: replacing a live one takes a new packet.
    val target = targets(fd)
    val current = target.packet
    val live = target.association != 0L
    val packet =
      if (current != 0L && !live) current
      else {
        val p = stackalloc[Long]()
        val err = WinIocp.createWaitPacket(p)
        if (err != 0) throw winException("NtCreateWaitCompletionPacket", err)
        !p
      }

    associations = (associations + 1) & Int.MaxValue
    val context = (fd.toLong << 32) | (associations.toLong + 1)
    val err = WinIocp.associateWaitPacket(
      packet,
      port,
      fd.toLong,
      CompletionKey.Wait,
      context
    )

    if (err != 0) {
      if (packet != current) WinIocp.closeHandle(packet)
      throw winException("NtAssociateWaitCompletionPacket", err)
    }

    if (live) {
      WinIocp.cancelWaitPacket(current)
      WinIocp.closeHandle(current)
    }

    target.packet = packet
    target.association = context
    target.associationGeneration = generation
  }

  /** Handles a dequeued wait packet: emits a read event at `idx` if its
   *  association and arm are current, then disarms or re-arms.
   */
  private def signaled(events: Events, idx: Int, context: Long): Boolean =
    locked {
      val fd = (context >>> 32).toInt
      val target = targets(fd)
      target.association == context && {
        target.association = 0L
        val generation = target.associationGeneration
        val table = handles
        val state = table.state(fd)
        state.isRegistered && state.inKernel &&
          state.generation == generation && {
            val emitted = emit(events, idx, fd, generation, Readiness.Readable)
            if (state.isLevelTriggered) deferRepoll(fd)
            else table(fd) = state.disarmed
            emitted
          }
      }
    }

  /** Under `lock`. */
  private def deferRepoll(fd: Int): Unit = {
    if (repollCount == repolls.length)
      repolls = Arrays.copyOf(repolls, repollCount * 2)
    repolls(repollCount) = fd
    repollCount += 1
  }

  /** Polls the deferred handles still armed with no request in flight (a re-arm
   *  since made its own), and reports those that cannot be polled; returns the
   *  events written. Stops once `events` is full. Under `lock`.
   */
  private def submitRepolls(events: Events): Int = {
    var written = 0
    var i = 0
    while (i < repollCount && written < events.capacity) {
      val fd = repolls(i)
      val target = targets(fd)
      val state = handles.state(fd)
      val idle =
        if (target.base == Waitable) target.association == 0L
        else target.request == 0L
      val due = state.isRegistered && state.inKernel && state.isArmed && idle
      if (due && !repoll(fd, state) && fail(events, written, fd, state))
        written += 1
      i += 1
    }

    System.arraycopy(repolls, i, repolls, 0, repollCount - i)
    repollCount -= i
    written
  }

  /** Polls again under the same arm; false if that failed. Under `lock`. */
  private def repoll(fd: Int, state: HandleState): Boolean =
    try {
      if (targets(fd).base == Waitable) associate(fd, state.generation)
      else submit(fd, state.generation, state.interest)
      true
    } catch {
      // Out of memory must not end the poll either: it would lose the events
      // of the other handles.
      case _: IOException | _: OutOfMemoryError => false
    }

  /** Reports a handle that can no longer be polled as an error at `idx`, once:
   *  it is disarmed. Under `lock`.
   */
  private def fail(
      events: Events,
      idx: Int,
      fd: Int,
      state: HandleState
  ): Boolean = {
    val emitted = emit(events, idx, fd, state.generation, Readiness.Error)
    handles(fd) = state.disarmed
    emitted
  }

  // A waitable handle is checked first: the socket queries would all fail.
  private def baseOf(fd: Int): Long =
    if (waitables.containsKey(fd)) Waitable
    else {
      val p = stackalloc[Long]()
      val err = WinIocp.socketBase(fd.toLong, p)
      if (err != 0) throw winException("SIO_BASE_HANDLE", err)
      else !p
    }

  @inline private def addr(op: CVoidPtr): Long = op.toLong
  @inline private def ptr(op: Long): CVoidPtr = op.toPtr[Byte]
}

private[io] object IocpQueue {
  import EventQueue._

  /** `WinIocp.await` without `@blocking`, for zero timeouts: skips the GC state
   *  switch and the carrier thread compensation around the call.
   */
  @extern
  @define("__SCALANATIVE_JAVALIB_NIO_WIN_IOCP")
  private object NonBlocking {
    @name("scalanative_win_iocp_wait")
    def await(
        port: Long,
        entries: CVoidPtr,
        max: CInt,
        timeoutMillis: CInt,
        count: Ptr[CInt]
    ): CInt = extern
  }

  /** Says what a completion packet on the port is. */
  private type CompletionKey = Long
  private object CompletionKey {

    /** An AFD poll request finished. */
    final val Afd = 1L

    /** Posted by `wakeup`. */
    final val Wake = 2L

    /** A waitable object was signalled. */
    final val Wait = 3L
  }

  private final val Waitable = -1L
  private final val DrainNanos = 1000000000L

  /** What a queue keeps per handle. */
  private final class Target {
    var base = 0L // the base socket to poll, or `Waitable` for other objects
    var request = 0L // the poll request in flight, 0 if none

    // Only for waitable objects.
    var packet = 0L // the wait packet, 0 if none yet
    var association = 0L // context of the association in flight, 0 if none
    var associationGeneration = 0 // the arm it was made for
  }

  /** How many `addWaitable` calls are in effect for a handle. */
  private val waitables = new ConcurrentHashMap[Integer, Integer]()

  /** Lets waitable object `handle` be registered with any queue. Undo each call
   *  with one [[removeWaitable]] before closing the handle.
   */
  private[scalanative] def addWaitable(handle: Long): Unit =
    waitables.merge(handle.toInt, 1, (n, _) => n + 1)

  /** Undoes one [[addWaitable]]; other users of `handle` keep theirs. */
  private[scalanative] def removeWaitable(handle: Long): Unit =
    waitables.computeIfPresent(
      handle.toInt,
      (_, n) => if (n > 1) n - 1 else null
    )

  /** What an AFD poll request waits for and reports: a set of these bits. */
  type AfdEvents = Int
  object AfdEvents {
    final val Receive = 0x0001
    final val Send = 0x0004
    final val Disconnect = 0x0008
    final val Abort = 0x0010
    final val LocalClose = 0x0020
    final val Accept = 0x0080
    final val ConnectFail = 0x0100

    final val AnyRead = Receive | Accept | Disconnect

    /** Polled for whatever the interest is. */
    final val AnyError = Abort | LocalClose | ConnectFail
  }

  def afdEvents(interest: Interest): AfdEvents =
    AfdEvents.AnyError |
      flagIf(interest.hasAny(Interest.Read), AfdEvents.AnyRead) |
      flagIf(interest.hasAny(Interest.Write), AfdEvents.Send)

  def eventFlags(afd: AfdEvents): Readiness =
    flagIf(afd.hasAny(AfdEvents.AnyRead), Readiness.Readable) |
      flagIf(afd.hasAny(AfdEvents.Send), Readiness.Writable) |
      flagIf(afd.hasAny(AfdEvents.AnyError), Readiness.Error) |
      flagIf(afd.hasAny(AfdEvents.Abort), Readiness.HangUp)

  def winException(what: String, err: Int): IOException =
    new IOException(
      s"$what failed: ${ErrorHandlingApiOps.errorMessage(err.toUInt)} ($err)"
    )
}
