package scala.scalanative.runtime.io

import java.io.IOException

import scala.scalanative.unsafe._

/** [[EventQueue]] over an IO completion port (Windows). Each armed socket has
 *  one AFD poll request in flight, which completes on the port once the socket
 *  has an event of its interest; one-shot handles are then disarmed,
 *  level-triggered ones get a new request when the next wait starts, so their
 *  readiness is checked then and not when the event was taken (a request made
 *  at once would complete on readiness that the caller then consumes).
 *  Re-arming or disarming cancels the pending request; its completion still
 *  arrives and is dropped by its arm generation, which is also when its native
 *  memory is freed. Wakeups are packets posted to the port. Only sockets can be
 *  registered.
 */
private[io] final class IocpQueue extends EventQueue {
  import EventQueue._
  import IocpQueue._
  import NativeIO._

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

  // Per handle, guarded by `lock`: the request in flight (0 if none) and the
  // base socket it polls.
  private var requests = new Array[Long](64)
  private var bases = new Array[Long](64)
  private var inFlight = 0 // requests whose completion has not been dequeued
  // Level-triggered handles to poll again when the next wait starts.
  private var repolls = new Array[Int](16)
  private var repollCount = 0

  private[io] def internalHandles: List[Int] = Nil

  private[scalanative] def readinessHandle: Int = -1

  protected def arm(
      fd: Int,
      current: HandleState,
      next: HandleState
  ): Boolean = {
    if (fd >= requests.length) {
      val n = grownSize(requests.length, fd)
      requests = java.util.Arrays.copyOf(requests, n)
      bases = java.util.Arrays.copyOf(bases, n)
    }
    cancelRequest(fd)
    if (!next.isArmed) false
    else {
      if (!current.isRegistered || bases(fd) == 0L) bases(fd) = baseOf(fd)
      submit(fd, next.generation, next.interest)
      true
    }
  }

  protected def waitKernel(events: Events, timeoutNanos: Long): Int = {
    val max = events.capacity
    val entries = scratch.ensure(max, WinIocp.entrySize)
    val count = stackalloc[CInt]()
    val ms = timeoutMillis(timeoutNanos)
    if (repollCount > 0) locked(submitRepolls())
    val err =
      if (ms == 0) WinIocpNow.await(port, entries, max, 0, count)
      else WinIocp.await(port, entries, max, ms, count)
    if (err != 0) throw winException("GetQueuedCompletionStatusEx", err)
    var written = 0
    var i = 0
    while (i < !count) {
      val key = WinIocp.entryKey(entries, i)
      if (key == WakeKey) wakeConsumed()
      else if (key == AfdKey) {
        val op = WinIocp.entryOverlapped(entries, i)
        if (completed(events, written, op)) written += 1
      }
      i += 1
    }
    written
  }

  protected def signalKernel(): Unit = WinIocp.post(port, WakeKey)

  /** Cancels every request and waits (bounded) for their completions before
   *  freeing them; requests still pending after that are leaked, since the
   *  kernel may yet write to them.
   */
  protected def releaseKernel(): Unit = {
    WinIocp.cancelAll(afd)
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
    WinIocp.closeHandle(afd)
    WinIocp.closeHandle(port)
  }

  /** Under `lock`. */
  private def cancelRequest(fd: Int): Unit = {
    val op = requests(fd)
    if (op != 0L) {
      WinIocp.cancel(afd, ptr(op))
      requests(fd) = 0L
    }
  }

  /** Under `lock`. */
  private def submit(fd: Int, generation: Int, interest: Int): Unit = {
    val op = WinIocp.newOp(fd, generation)
    if (op == null) throw new OutOfMemoryError("AFD poll request")
    val err = WinIocp.poll(afd, op, bases(fd), afdEvents(interest))
    if (err != 0) {
      WinIocp.freeOp(op)
      throw winException("AFD poll", err)
    }
    requests(fd) = addr(op)
    inFlight += 1
  }

  /** Handles a dequeued poll request: emits its event at `idx` if its arm is
   *  current, then disarms or re-polls. Frees the request.
   */
  private def completed(events: Events, idx: Int, op: CVoidPtr): Boolean = {
    val fd = WinIocp.opHandle(op)
    val generation = WinIocp.opGeneration(op)
    val result = WinIocp.opEvents(op)
    WinIocp.freeOp(op)
    locked {
      inFlight -= 1
      if (fd < requests.length && requests(fd) == addr(op)) requests(fd) = 0L
      val table = handles
      val state = table.state(fd)
      val current = result >= 0 && state.isRegistered && state.inKernel &&
        state.generation == generation
      current && {
        val flags = eventFlags(result)
        if (flags == 0) { repoll(fd, state); false }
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
  private def deferRepoll(fd: Int): Unit = {
    if (repollCount == repolls.length)
      repolls = java.util.Arrays.copyOf(repolls, repollCount * 2)
    repolls(repollCount) = fd
    repollCount += 1
  }

  /** Polls the deferred handles still armed with no request in flight (a re-arm
   *  since made its own). Under `lock`.
   */
  private def submitRepolls(): Unit = {
    var i = 0
    while (i < repollCount) {
      val fd = repolls(i)
      val state = handles.state(fd)
      if (state.isRegistered && state.inKernel && state.isArmed &&
          requests(fd) == 0L)
        repoll(fd, state)
      i += 1
    }
    repollCount = 0
  }

  /** Polls again under the same arm; a failure disarms the handle. Under
   *  `lock`.
   */
  private def repoll(fd: Int, state: HandleState): Unit =
    try submit(fd, state.generation, state.interest)
    catch {
      case _: IOException => handles(fd) = state.disarmed
    }

  private def baseOf(fd: Int): Long = {
    val p = stackalloc[Long]()
    val err = WinIocp.socketBase(fd.toLong, p)
    if (err != 0) throw winException("SIO_BASE_HANDLE", err)
    !p
  }

  @inline private def addr(op: CVoidPtr): Long = op.toLong
  @inline private def ptr(op: Long): CVoidPtr =
    scala.scalanative.runtime.fromRawPtr[Byte](
      scala.scalanative.runtime.Intrinsics.castLongToRawPtr(op)
    )
}

private[io] object IocpQueue {
  import EventQueue._
  import NativeIO._

  private final val AfdKey = 1L
  private final val WakeKey = 2L
  private final val DrainNanos = 1000000000L

  // AFD poll events.
  private final val AFD_POLL_RECEIVE = 0x0001
  private final val AFD_POLL_SEND = 0x0004
  private final val AFD_POLL_DISCONNECT = 0x0008
  private final val AFD_POLL_ABORT = 0x0010
  private final val AFD_POLL_LOCAL_CLOSE = 0x0020
  private final val AFD_POLL_ACCEPT = 0x0080
  private final val AFD_POLL_CONNECT_FAIL = 0x0100

  private final val Always =
    AFD_POLL_ABORT | AFD_POLL_LOCAL_CLOSE | AFD_POLL_CONNECT_FAIL

  def afdEvents(interest: Int): Int =
    Always |
      flagIf(
        interest.hasAny(Read),
        AFD_POLL_RECEIVE | AFD_POLL_ACCEPT | AFD_POLL_DISCONNECT
      ) |
      flagIf(interest.hasAny(Write), AFD_POLL_SEND)

  def eventFlags(afd: Int): Int =
    flagIf(
      afd.hasAny(AFD_POLL_RECEIVE | AFD_POLL_ACCEPT | AFD_POLL_DISCONNECT),
      Readable
    ) |
      flagIf(afd.hasAny(AFD_POLL_SEND), Writable) |
      flagIf(
        afd.hasAny(
          AFD_POLL_ABORT | AFD_POLL_CONNECT_FAIL | AFD_POLL_LOCAL_CLOSE
        ),
        Error
      ) |
      flagIf(afd.hasAny(AFD_POLL_ABORT), HangUp)

  def winException(what: String, err: Int): IOException =
    new IOException(s"$what failed: Windows error $err")
}
