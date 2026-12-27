package scala.scalanative.runtime.io.windows

import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.LockSupport

import scala.scalanative.runtime.io.{IOWait, NativeBuffer}
import scala.scalanative.unsafe._
import scala.scalanative.windows.ErrorCodes._

/** Overlapped IO on Windows handles that have no readiness (pipes): a request
 *  is started, and the calling thread parks until its completion arrives on a
 *  process-wide completion port, dequeued by one daemon thread that unparks it.
 *  A virtual thread therefore unmounts while it waits. A request that completes
 *  at once queues no completion, and a thread that may block waits for its own
 *  request in place. The wait does not end on interrupt; cancelling the
 *  handle's IO ([[cancel]]) completes the request with
 *  `ERROR_OPERATION_ABORTED`.
 */
object WinOverlapped {

  private final val RequestKey = 1L
  private final val MaxCompletions = 64 // dequeued at once

  private final class Waiter(val thread: Thread) {
    @volatile var done = false
    @volatile var bytes = 0
  }

  private val waiters = new ConcurrentHashMap[java.lang.Long, Waiter]()

  private lazy val port: Long = {
    val p = stackalloc[Long]()
    val err = WinIocp.createPort(p)
    if (err != 0) throw IocpQueue.winException("CreateIoCompletionPort", err)
    // Read here: `p` is this frame's stack, gone once the thread runs.
    val handle = !p
    try {
      // Allocated here: a failure closes the port and a later use retries.
      val buffer = new NativeBuffer()
      buffer.ensure(MaxCompletions, WinIocp.entrySize)
      val t = new Thread(
        null,
        () => completionLoop(handle, buffer),
        "IOCompletion-0",
        0L,
        /* inheritThreadLocals = */ false
      )
      t.setDaemon(true)
      t.start()
      handle
    } catch {
      case ex: Throwable =>
        WinIocp.closeHandle(handle)
        throw ex
    }
  }

  /** Lets `handle` (opened with `FILE_FLAG_OVERLAPPED`) be used here. */
  def associate(handle: Long): Unit = {
    val err = Native.associate(handle, port, RequestKey)
    if (err != 0) throw IocpQueue.winException("CreateIoCompletionPort", err)
  }

  def close(handle: Long): Unit = WinIocp.closeHandle(handle)

  /** Requests ending with `ERROR_OPERATION_ABORTED`; never blocks. */
  def cancel(handle: Long): Unit = Native.cancel(handle)

  /** A request with room for `capacity` bytes; [[free]] it after use. */
  def allocate(capacity: Int): CVoidPtr = {
    val op = Native.newOp(capacity)
    if (op == null) throw new OutOfMemoryError("overlapped request")
    op
  }

  def free(op: CVoidPtr): Unit = Native.freeOp(op)

  def data(op: CVoidPtr): Ptr[Byte] = Native.data(op)

  /** Reads up to `len` bytes into `op`'s buffer and waits: the count, -1 at end
   *  of stream (the writer closed), or throws `IOException`; aborted is
   *  reported as -2.
   *
   *  A closer sets `cancellation`, then calls [[cancel]]: the request is
   *  aborted even when it was issued after that `cancel`.
   */
  def read(
      handle: Long,
      op: CVoidPtr,
      len: Int,
      cancellation: Cancellation = null
  ): Int =
    run(handle, op, cancellation, len, isRead = true)

  /** Writes `len` bytes from `op`'s buffer and waits: the count written, -2 if
   *  aborted, or throws `IOException` (`Broken pipe` once the reader is gone).
   *  `cancellation` as for [[read]].
   */
  def write(
      handle: Long,
      op: CVoidPtr,
      len: Int,
      cancellation: Cancellation = null
  ): Int =
    run(handle, op, cancellation, len, isRead = false)

  final val Aborted = -2

  /** Set by a closer before it calls [[cancel]]. */
  abstract class Cancellation {
    def isCancelled: Boolean
  }

  private def run(
      handle: Long,
      op: CVoidPtr,
      cancellation: Cancellation,
      len: Int,
      isRead: Boolean
  ): Int = {
    val bytes = stackalloc[CInt]()
    // A thread that may block waits in place, with no hop through the
    // completion thread.
    val inPlace = IOWait.threadMayBlock()
    var w: Waiter = null
    var key: java.lang.Long = null
    if (!inPlace) {
      key = java.lang.Long.valueOf(addr(op))
      w = new Waiter(Thread.currentThread())
      waiters.put(key, w)
    }
    val flag = if (inPlace) 1 else 0
    val err =
      if (isRead) Native.read(handle, op, len, flag, bytes)
      else Native.write(handle, op, len, flag, bytes)
    if (err != 0) {
      // Failed or completed at once: no completion is queued.
      if (w != null) waiters.remove(key)
      if (err == Completed) !bytes else result(err, 0)
    } else {
      // The closer's cancel may have run before the request existed.
      if (cancellation != null && cancellation.isCancelled)
        Native.cancel(handle)
      if (inPlace) result(Native.await(handle, op, bytes), !bytes)
      else {
        await(w)
        result(Native.error(handle, op), w.bytes)
      }
    }
  }

  private final val Completed = -1

  private def result(err: Int, bytes: Int): Int =
    if (err == 0) bytes
    else if (err == ERROR_OPERATION_ABORTED.toInt) Aborted
    else if (err == ERROR_BROKEN_PIPE.toInt || err == ERROR_HANDLE_EOF.toInt ||
        err == ERROR_PIPE_NOT_CONNECTED.toInt) -1
    else if (err == ERROR_NO_DATA.toInt) throw new IOException("Broken pipe")
    else throw IocpQueue.winException("pipe IO", err)

  /** Parks until the completion; an interrupt is kept, not acted on. */
  private def await(w: Waiter): Unit = {
    var interrupted = false
    while (!w.done) {
      LockSupport.park(this)
      if (Thread.interrupted()) interrupted = true
    }
    if (interrupted) w.thread.interrupt()
  }

  private def completionLoop(port: Long, buffer: NativeBuffer): Unit = {
    val max = MaxCompletions
    val entries = buffer.ensure(max, WinIocp.entrySize)
    val count = stackalloc[CInt]()
    while (true) {
      val err = WinIocp.await(port, entries, max, -1, count)
      // The port is never closed, so a failure is transient (say, no memory):
      // back off and retry. This thread must not end, every request needs it.
      if (err != 0)
        try Thread.sleep(1)
        catch { case _: InterruptedException => () }
      else {
        var i = 0
        while (i < !count) {
          val op = WinIocp.entryOverlapped(entries, i)
          val w = waiters.remove(java.lang.Long.valueOf(addr(op)))
          if (w != null) {
            w.bytes = WinIocp.entryBytes(entries, i)
            w.done = true
            // A scheduler rejecting one thread must not strand the others.
            try LockSupport.unpark(w.thread)
            catch { case _: Throwable => () }
          }
          i += 1
        }
      }
    }
  }

  @inline private def addr(op: CVoidPtr): Long = op.toLong

  @extern
  private object Native {
    @define("__SCALANATIVE_JAVALIB_NIO_WIN_OVERLAPPED")
    @name("scalanative_win_ov_new")
    def newOp(capacity: CInt): CVoidPtr = extern
    @define("__SCALANATIVE_JAVALIB_NIO_WIN_OVERLAPPED")
    @name("scalanative_win_ov_free")
    def freeOp(op: CVoidPtr): Unit = extern
    @define("__SCALANATIVE_JAVALIB_NIO_WIN_OVERLAPPED")
    @name("scalanative_win_ov_data")
    def data(op: CVoidPtr): Ptr[Byte] = extern
    @define("__SCALANATIVE_JAVALIB_NIO_WIN_OVERLAPPED")
    @name("scalanative_win_ov_error")
    def error(handle: Long, op: CVoidPtr): CInt = extern
    @define("__SCALANATIVE_JAVALIB_NIO_WIN_OVERLAPPED")
    @name("scalanative_win_ov_associate")
    def associate(handle: Long, port: Long, key: Long): CInt = extern
    @define("__SCALANATIVE_JAVALIB_NIO_WIN_OVERLAPPED")
    @name("scalanative_win_ov_read")
    def read(
        handle: Long,
        op: CVoidPtr,
        len: CInt,
        inPlace: CInt,
        bytes: Ptr[CInt]
    ): CInt = extern
    @define("__SCALANATIVE_JAVALIB_NIO_WIN_OVERLAPPED")
    @name("scalanative_win_ov_wait")
    @blocking
    def await(handle: Long, op: CVoidPtr, bytes: Ptr[CInt]): CInt = extern
    @define("__SCALANATIVE_JAVALIB_NIO_WIN_OVERLAPPED")
    @name("scalanative_win_ov_write")
    def write(
        handle: Long,
        op: CVoidPtr,
        len: CInt,
        inPlace: CInt,
        bytes: Ptr[CInt]
    ): CInt = extern
    @define("__SCALANATIVE_JAVALIB_NIO_WIN_OVERLAPPED")
    @name("scalanative_win_ov_cancel")
    def cancel(handle: Long): Unit = extern
    @define("__SCALANATIVE_JAVALIB_NIO_WIN_OVERLAPPED")
    @name("scalanative_win_pipe_available")
    def available(handle: Long, err: Ptr[CInt]): CInt = extern
    @define("__SCALANATIVE_JAVALIB_NIO_WIN_OVERLAPPED")
    @name("scalanative_win_pipe_create")
    def createPipe(
        name: Ptr[CChar16],
        parentReads: CInt,
        parent: Ptr[Long],
        child: Ptr[Long]
    ): CInt = extern
  }

  /** Bytes readable from pipe `handle` now; throws `IOException`. */
  def available(handle: Long): Int = {
    val err = stackalloc[CInt]()
    val n = Native.available(handle, err)
    if (n >= 0) n
    else if (!err == ERROR_BROKEN_PIPE.toInt) 0
    else throw IocpQueue.winException("PeekNamedPipe", !err)
  }

  private val pipeCounter = new java.util.concurrent.atomic.AtomicLong()

  /** A new pipe: (parent end, child end). The parent end is overlapped,
   *  associated here and not inherited; the child end is synchronous and
   *  inheritable.
   */
  def createPipe(parentReads: Boolean): (Long, Long) = {
    val name =
      s"\\\\.\\pipe\\scala-native-${scala.scalanative.windows.ProcessThreadsApi.GetCurrentProcessId()}-" +
        s"${pipeCounter.incrementAndGet()}-${System.nanoTime()}"
    val parent = stackalloc[Long]()
    val child = stackalloc[Long]()
    val err = Zone.acquire { implicit z =>
      Native.createPipe(
        toCWideStringUTF16LE(name),
        if (parentReads) 1 else 0,
        parent,
        child
      )
    }
    if (err != 0) throw IocpQueue.winException("CreateNamedPipe", err)
    try associate(!parent)
    catch {
      case e: Throwable =>
        WinIocp.closeHandle(!parent)
        WinIocp.closeHandle(!child)
        throw e
    }
    (!parent, !child)
  }
}
