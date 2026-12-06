package scala.scalanative.runtime.io

import java.io.IOException
import java.util.concurrent.locks.{LockSupport, ReentrantLock}

import scala.annotation.tailrec

import scala.scalanative.runtime.{IOPoller, VirtualThread}

/** The default [[IOPoller]]: one [[EventQueue]] and a daemon thread that
 *  unparks waiters. Each fd has an entry with at most one reader and one
 *  writer, registered one-shot with token `(generation << 32) | fd`, so stale
 *  events never wake a later waiter. Created on the first virtual-thread park.
 */
private[scalanative] object BuiltinIOPoller extends IOPoller {
  import EventQueue.{Error, HangUp, OneShot, Readable, Writable}
  import IOPoller.{Read, Write}
  import NativeIO._

  private final class Waiter(val thread: Thread) {
    @volatile private var outcome = Waiter.Pending

    def isPending: Boolean = outcome == Waiter.Pending
    def isReady: Boolean = outcome == Waiter.Ready

    /** Sets the outcome; under `lock`, so a timed-out waiter sees it. */
    def resolve(ready: Boolean): Unit =
      outcome = if (ready) Waiter.Ready else Waiter.Cancelled

    def unpark(): Unit = LockSupport.unpark(thread)
  }
  private object Waiter {
    final val Pending = 0
    final val Ready = 1
    final val Cancelled = 2
  }

  /** Waiters of one fd. Guarded by `lock`. */
  private final class Entry(val generation: Int) {
    var reader: Waiter = _
    var writer: Waiter = _
    var registered = false

    def token(fd: Int): Long =
      (generation.toLong << 32) | (fd.toLong & 0xffffffffL)
    def isEmpty: Boolean = reader == null && writer == null
    def interest: Int =
      flagIf(reader != null, Read) | flagIf(writer != null, Write)

    def isTaken(events: Int): Boolean =
      (events.hasAny(Read) && reader != null) ||
        (events.hasAny(Write) && writer != null)

    def add(waiter: Waiter, events: Int): Unit = {
      if (events.hasAny(Read)) reader = waiter
      if (events.hasAny(Write)) writer = waiter
    }

    /** Removes `waiter`; returns whether it was there. */
    def remove(waiter: Waiter): Boolean = {
      val wasReader = reader eq waiter
      val wasWriter = writer eq waiter
      if (wasReader) reader = null
      if (wasWriter) writer = null
      wasReader || wasWriter
    }

    def takeReader(): Waiter = { val w = reader; reader = null; w }
    def takeWriter(): Waiter = { val w = writer; writer = null; w }
  }

  // Not a monitor: a contended monitor parks a virtual thread's carrier.
  private val lock = new ReentrantLock()
  @inline private def locked[T](body: => T): T = {
    lock.lock()
    try body
    finally lock.unlock()
  }
  private var entries = new Array[Entry](256)
  private var nextGeneration = 0

  private lazy val queue: EventQueue = {
    val q = EventQueue.open()
    try {
      // Allocated here: a failure closes `q` and a later park retries.
      val events = new EventQueue.Events(256)
      // No inherited thread locals: the first parking thread is arbitrary.
      val t = new Thread(
        null,
        () => pollLoop(q, events),
        "IOPoller-0",
        0L,
        /* inheritThreadLocals = */ false
      )
      t.setDaemon(true)
      t.start()
      q
    } catch {
      case ex: Throwable =>
        q.close()
        throw ex
    }
  }

  override def park(fd: Long, events: Int, deadlineNanos: Long): Boolean = {
    IOWait.checkArgs(fd, events)
    Thread.currentThread() match {
      case vt: VirtualThread if !vt.isPinned =>
        parkVirtual(vt, fd.toInt, events, deadlineNanos)
      case _ =>
        IOWait.blockingWait(fd.toInt, events, deadlineNanos)
    }
  }

  override def wakeup(fd: Long): Unit =
    if (fd >= 0 && fd <= Int.MaxValue) {
      var reader: Waiter = null
      var writer: Waiter = null
      lock.lock()
      try {
        val e = entry(fd.toInt)
        if (e != null) {
          reader = resolved(e.takeReader(), ready = false)
          writer = resolved(e.takeWriter(), ready = false)
        }
      } finally lock.unlock()
      unparkAll(reader, writer)
    }

  private def parkVirtual(
      vt: VirtualThread,
      fd: Int,
      events: Int,
      deadline: Long
  ): Boolean = {
    val timed = deadline != IOPoller.NoDeadline
    if (timed && deadline - System.nanoTime() <= 0) false
    else {
      val q = queue
      val waiter = new Waiter(vt.asInstanceOf[Thread])
      locked(enqueue(q, fd, events, waiter))
      try awaitCompletion(waiter, timed, deadline)
      finally unparkAll(locked(dequeue(q, fd, waiter)), null)
      waiter.isReady
    }
  }

  @tailrec private def awaitCompletion(
      waiter: Waiter,
      timed: Boolean,
      deadline: Long
  ): Unit =
    if (waiter.isPending && !waiter.thread.isInterrupted()) {
      if (!timed) {
        LockSupport.park(this)
        awaitCompletion(waiter, timed, deadline)
      } else {
        val remaining = deadline - System.nanoTime()
        if (remaining > 0) {
          LockSupport.parkNanos(this, remaining)
          awaitCompletion(waiter, timed, deadline)
        }
      }
    }

  /** Adds `waiter` to the entry of `fd` and arms it. Under `lock`. */
  private def enqueue(
      q: EventQueue,
      fd: Int,
      events: Int,
      waiter: Waiter
  ): Unit = {
    val e = entryFor(fd)
    if (e.isTaken(events)) {
      dropIfEmpty(q, fd, e)
      throw new IllegalStateException(
        s"another thread is already waiting on fd $fd for the same event"
      )
    }
    e.add(waiter, events)
    try arm(q, fd, e)
    catch {
      case ex: Throwable =>
        e.remove(waiter)
        dropIfEmpty(q, fd, e)
        throw ex
    }
  }

  /** Removes `waiter` if still queued, re-arms for the other one, and drops the
   *  entry once nobody waits (also when `dispatch` already took the waiter).
   *  Returns the other waiter if re-arming failed, resolved and detached, for
   *  the caller to unpark outside the lock. Under `lock`.
   */
  private def dequeue(q: EventQueue, fd: Int, waiter: Waiter): Waiter = {
    val e = entry(fd)
    if (e == null) null
    else if (e.remove(waiter) && !e.isEmpty) {
      if (rearm(q, fd, e)) null
      else {
        // Only one direction is left: `waiter` held the other.
        val other = if (e.reader != null) e.takeReader() else e.takeWriter()
        dropIfEmpty(q, fd, e)
        resolved(other, ready = true)
      }
    } else {
      dropIfEmpty(q, fd, e)
      null
    }
  }

  /** Registers or re-arms `e` for its waiters. Under `lock`. */
  private def arm(q: EventQueue, fd: Int, e: Entry): Unit =
    if (e.registered) q.modify(fd, e.interest, OneShot, e.token(fd))
    else {
      q.register(fd, e.interest, OneShot, e.token(fd))
      e.registered = true
    }

  /** Returns false if arming failed; the caller then releases the waiters,
   *  which retry and see the error. Under `lock`.
   */
  private def rearm(q: EventQueue, fd: Int, e: Entry): Boolean =
    try { arm(q, fd, e); true }
    catch { case _: IOException => false }

  /** Sets `w`'s outcome (if any) and returns it. Under `lock`. */
  private def resolved(w: Waiter, ready: Boolean): Waiter = {
    if (w != null) w.resolve(ready)
    w
  }

  /** Unparks both waiters outside the lock, each in its own `try`, so one
   *  failing (say, a scheduler rejecting the task) cannot strand the other.
   *  Rethrows the first failure with the second suppressed.
   */
  private def unparkAll(first: Waiter, second: Waiter): Unit = {
    val failure = unparkCatching(first, null)
    val all =
      if (second eq first) failure else unparkCatching(second, failure)
    if (all != null) throw all
  }

  private def unparkCatching(w: Waiter, prior: Throwable): Throwable =
    if (w == null) prior
    else
      try { w.unpark(); prior }
      catch {
        case t: Throwable =>
          if (prior == null) t
          else { prior.addSuppressed(t); prior }
      }

  private def dropIfEmpty(q: EventQueue, fd: Int, e: Entry): Unit =
    if (e.isEmpty) {
      if (e.registered) q.unregister(fd)
      entries(fd) = null
    }

  private def entry(fd: Int): Entry =
    if (fd < entries.length) entries(fd) else null

  private def entryFor(fd: Int): Entry = {
    if (fd >= entries.length)
      entries = java.util.Arrays.copyOf(entries, grownSize(entries.length, fd))
    val existing = entries(fd)
    if (existing != null) existing
    else {
      nextGeneration += 1
      val e = new Entry(nextGeneration)
      entries(fd) = e
      e
    }
  }

  // Must never die: parked threads would hang.
  private def pollLoop(q: EventQueue, events: EventQueue.Events): Unit = {
    while (true) {
      val n =
        try q.poll(events, -1L)
        catch {
          case _: Throwable => // e.g. ENOMEM: back off
            try Thread.sleep(1)
            catch { case _: InterruptedException => () }
            0
        }
      for (i <- 0 until n) {
        try dispatch(q, events.token(i), events.flags(i))
        catch { case _: Throwable => () }
      }
    }
  }

  /** Resolves the waiters an event is for; unparks outside the lock. */
  private def dispatch(q: EventQueue, token: Long, flags: Int): Unit = {
    val fd = token.toInt
    val generation = (token >>> 32).toInt
    val failed = flags.hasAny(Error | HangUp)
    var reader: Waiter = null
    var writer: Waiter = null
    lock.lock()
    try {
      val e = entry(fd)
      if (e != null && e.generation == generation) {
        if (failed || flags.hasAny(Readable)) reader = e.takeReader()
        if (failed || flags.hasAny(Writable)) writer = e.takeWriter()
        // One-shot: re-arm for a waiter still pending; if that fails, wake it.
        if (!e.isEmpty && !rearm(q, fd, e)) {
          if (reader == null) reader = e.takeReader()
          if (writer == null) writer = e.takeWriter()
        }
        resolved(reader, ready = true)
        resolved(writer, ready = true)
      }
    } finally lock.unlock()
    unparkAll(reader, writer)
  }
}
