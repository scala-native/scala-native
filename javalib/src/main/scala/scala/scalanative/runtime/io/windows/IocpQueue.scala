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
private[io] final class IocpQueue extends EventQueue {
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
    val err = WinIocp.openAfd(port, AfdKey, p)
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

  // Per handle, guarded by `lock`: the request in flight (0 if none) and the
  // base socket it polls (`Waitable` for other objects).
  private var requests = new Array[Long](64)
  private var bases = new Array[Long](64)

  // Per waitable object: its wait packet (0 if none yet), the context of the
  // association in flight (0 if none) and the generation it was made for.
  private var packets = new Array[Long](0)
  private var waits = new Array[Long](0)
  private var waitGenerations = new Array[Int](0)
  private var associations = 0 // made so far, makes contexts unique

  private var inFlight = 0 // requests whose completion has not been dequeued

  // Level-triggered handles to poll again when the next wait starts.
  private var repolls = new Array[Int](16)
  private var repollCount = 0

  /** How many of the next poll requests fail; for tests, set under `lock`. */
  private var failingSubmits = 0
  private[io] def failNextSubmits(n: Int): Unit = locked { failingSubmits = n }

  private[io] def internalHandles: List[Int] = Nil

  private[scalanative] def readinessHandle: Int = ready.toInt

  protected def arm(
      fd: Int,
      current: HandleState,
      next: HandleState
  ): Boolean = {
    if (fd >= requests.length) {
      val n = grownSize(requests.length, fd)
      requests = Arrays.copyOf(requests, n)
      bases = Arrays.copyOf(bases, n)
    }

    if (!current.isRegistered || bases(fd) == 0L) {
      cancelRequest(fd)
      cancelWait(fd)
      bases(fd) = baseOf(fd)
    }

    if (bases(fd) == Waitable) {
      if (next.isArmed) associate(fd, next.generation) else cancelWait(fd)
    } else {
      val pending = requests(fd) != 0L
      cancelRequest(fd)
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
      if (key == WakeKey) wakeConsumed()
      else if (key == AfdKey) {
        val op = WinIocp.entryOverlapped(entries, i)
        if (completed(events, written, op)) written += 1
      } else if (key == WaitKey) {
        val context = WinIocp.entryOverlapped(entries, i).toLong
        if (signaled(events, written, context)) written += 1
      }
      i += 1
    }
    written
  }

  protected def signalKernel(): Unit = {
    WinIocp.post(port, WakeKey)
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
    for (fd <- 0 until packets.length) {
      if (packets(fd) != 0L) {
        WinIocp.cancelWaitPacket(packets(fd))
        WinIocp.closeHandle(packets(fd))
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
          if (WinIocp.entryKey(entries, i) == AfdKey) {
            WinIocp.freeOp(WinIocp.entryOverlapped(entries, i))
            inFlight -= 1
          }
          i += 1
        }
      }
    }
  }

  /** Under `lock`. */
  private def cancelRequest(fd: Int): Unit = {
    val op = requests(fd)
    if (op != 0L) {
      WinIocp.cancel(afd, ptr(op))
      requests(fd) = 0L
    }
  }

  /** Under `lock`, with no request in flight for `fd`. */
  private def submit(fd: Int, generation: Int, interest: Interest): Unit = {
    if (failingSubmits > 0) {
      failingSubmits -= 1
      throw new IOException("AFD poll failed for a test")
    }

    val op = WinIocp.newOp(fd, generation)
    if (op == null) throw new OutOfMemoryError("AFD poll request")
    val err = WinIocp.poll(afd, op, bases(fd), afdEvents(interest), ready)
    if (err != 0) {
      WinIocp.freeOp(op)
      throw winException("AFD poll", err)
    }

    requests(fd) = addr(op)
    inFlight += 1
  }

  /** Handles a dequeued poll request: emits its event at `idx` if its arm is
   *  current, then disarms or re-polls. Frees the request, after dropping it
   *  from `requests`: freed first, its address could be reused by a request
   *  made meanwhile, which the check would then clear.
   */
  private def completed(events: Events, idx: Int, op: CVoidPtr): Boolean = {
    val fd = WinIocp.opHandle(op)
    val generation = WinIocp.opGeneration(op)
    val result = WinIocp.opEvents(op)
    locked {
      inFlight -= 1
      if (fd < requests.length && requests(fd) == addr(op)) requests(fd) = 0L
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
          if (!state.isLevelTriggered || result.hasAny(AFD_POLL_LOCAL_CLOSE))
            table(fd) = state.disarmed
          else deferRepoll(fd)
          emitted
        }
      }
    }
  }

  /** Under `lock`. */
  private def cancelWait(fd: Int): Unit =
    if (fd < waits.length && waits(fd) != 0L) {
      waits(fd) = 0L
      if (WinIocp.cancelWaitPacket(packets(fd)) == 2) {
        WinIocp.closeHandle(packets(fd))
        packets(fd) = 0L
      }
    }

  /** Watches waitable object `fd` for the arm `generation`, in place of the
   *  association in flight, if any, which stays if this throws. Under `lock`.
   */
  private def associate(fd: Int, generation: Int): Unit = {
    if (fd >= packets.length) {
      val n = grownSize(Math.max(packets.length, 16), fd)
      packets = Arrays.copyOf(packets, n)
      waits = Arrays.copyOf(waits, n)
      waitGenerations = Arrays.copyOf(waitGenerations, n)
    }

    // A packet holds one association: replacing a live one takes a new packet.
    val current = packets(fd)
    val live = waits(fd) != 0L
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
      WaitKey,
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

    packets(fd) = packet
    waits(fd) = context
    waitGenerations(fd) = generation
  }

  /** Handles a dequeued wait packet: emits a read event at `idx` if its
   *  association and arm are current, then disarms or re-arms.
   */
  private def signaled(events: Events, idx: Int, context: Long): Boolean =
    locked {
      val fd = (context >>> 32).toInt
      fd < waits.length && waits(fd) == context && {
        waits(fd) = 0L
        val generation = waitGenerations(fd)
        val table = handles
        val state = table.state(fd)
        state.isRegistered && state.inKernel &&
          state.generation == generation && {
            val emitted = emit(events, idx, fd, generation, Readable)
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
      val state = handles.state(fd)
      val idle =
        if (bases(fd) == Waitable) fd >= waits.length || waits(fd) == 0L
        else requests(fd) == 0L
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
      if (bases(fd) == Waitable) associate(fd, state.generation)
      else submit(fd, state.generation, state.interest)
      true
    } catch { case _: IOException => false }

  /** Reports a handle that can no longer be polled as an error at `idx`, once:
   *  it is disarmed. Under `lock`.
   */
  private def fail(
      events: Events,
      idx: Int,
      fd: Int,
      state: HandleState
  ): Boolean = {
    val emitted = emit(events, idx, fd, state.generation, Error)
    handles(fd) = state.disarmed
    emitted
  }

  // A waitable handle is checked first: the socket queries would all fail.
  private def baseOf(fd: Int): Long =
    if (waitables.contains(fd)) Waitable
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

  private final val AfdKey = 1L
  private final val WakeKey = 2L
  private final val WaitKey = 3L
  private final val Waitable = -1L
  private final val DrainNanos = 1000000000L

  private val waitables =
    ConcurrentHashMap.newKeySet[Integer]

  /** Lets waitable object `handle` be registered with any queue; undo it with
   *  [[removeWaitable]] before closing the handle.
   */
  private[scalanative] def addWaitable(handle: Long): Unit =
    waitables.add(handle.toInt)

  private[scalanative] def removeWaitable(handle: Long): Unit =
    waitables.remove(handle.toInt)

  // AFD poll events.
  private final val AFD_POLL_RECEIVE = 0x0001
  private final val AFD_POLL_SEND = 0x0004
  private final val AFD_POLL_DISCONNECT = 0x0008
  private final val AFD_POLL_ABORT = 0x0010
  private final val AFD_POLL_LOCAL_CLOSE = 0x0020
  private final val AFD_POLL_ACCEPT = 0x0080
  private final val AFD_POLL_CONNECT_FAIL = 0x0100

  private final val ReadEvents =
    AFD_POLL_RECEIVE | AFD_POLL_ACCEPT | AFD_POLL_DISCONNECT

  /** Polled for whatever the interest is. */
  private final val ErrorEvents =
    AFD_POLL_ABORT | AFD_POLL_LOCAL_CLOSE | AFD_POLL_CONNECT_FAIL

  def afdEvents(interest: Interest): Int =
    ErrorEvents |
      flagIf(interest.hasAny(Interest.Read), ReadEvents) |
      flagIf(interest.hasAny(Interest.Write), AFD_POLL_SEND)

  def eventFlags(afd: Int): Int =
    flagIf(afd.hasAny(ReadEvents), Readable) |
      flagIf(afd.hasAny(AFD_POLL_SEND), Writable) |
      flagIf(afd.hasAny(ErrorEvents), Error) |
      flagIf(afd.hasAny(AFD_POLL_ABORT), HangUp)

  def winException(what: String, err: Int): IOException =
    new IOException(
      s"$what failed: ${ErrorHandlingApiOps.errorMessage(err.toUInt)} ($err)"
    )
}
