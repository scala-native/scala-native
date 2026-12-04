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
  import IOPoller.{Read, ReadWrite, Write}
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

    def completeAll(ready: Boolean): Unit = {
      val r = takeReader()
      val w = takeWriter()
      if (r != null) { r.resolve(ready); r.unpark() }
      if (w != null && (w ne r)) { w.resolve(ready); w.unpark() }
    }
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
      // No inherited thread locals: the first parking thread is arbitrary.
      val t = new Thread(
        null,
        () => pollLoop(q),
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

  override def park(fd: Long, events: Int, deadlineNanos: Long): Boolean =
    park(fd, events, deadlineNanos, NotCancelled)

  override def park(
      fd: Long,
      events: Int,
      deadlineNanos: Long,
      cancel: IOPoller.Cancellation
  ): Boolean = {
    if (fd < 0 || fd > Int.MaxValue)
      throw new IllegalArgumentException(s"invalid fd: $fd")
    if (events == 0 || events.hasAny(~ReadWrite))
      throw new IllegalArgumentException(s"invalid events: $events")
    if (cancel.isCancelled) false
    else
      Thread.currentThread() match {
        case vt: VirtualThread if !vt.isPinned =>
          parkVirtual(vt, fd.toInt, events, deadlineNanos, cancel)
        case _ =>
          IOWait.blockingWait(fd.toInt, events, deadlineNanos)
      }
  }

  private object NotCancelled extends IOPoller.Cancellation {
    def isCancelled: Boolean = false
  }

  override def wakeup(fd: Long): Unit =
    if (fd >= 0 && fd <= Int.MaxValue) locked {
      val e = entry(fd.toInt)
      if (e != null) e.completeAll(ready = false)
    }

  private def parkVirtual(
      vt: VirtualThread,
      fd: Int,
      events: Int,
      deadline: Long,
      cancel: IOPoller.Cancellation
  ): Boolean = {
    val timed = deadline != IOPoller.NoDeadline
    if (timed && deadline - System.nanoTime() <= 0) false
    else {
      val q = queue
      val waiter = new Waiter(vt.asInstanceOf[Thread])
      locked(enqueue(q, fd, events, waiter))
      // Checked after enqueue: a canceller's wakeup(fd) that ran before the
      // enqueue had already set the flag.
      try awaitCompletion(waiter, timed, deadline, cancel)
      finally locked(dequeue(q, fd, waiter))
      waiter.isReady
    }
  }

  @tailrec private def awaitCompletion(
      waiter: Waiter,
      timed: Boolean,
      deadline: Long,
      cancel: IOPoller.Cancellation
  ): Unit =
    if (waiter.isPending && !waiter.thread.isInterrupted() &&
        !cancel.isCancelled) {
      if (!timed) {
        LockSupport.park(this)
        awaitCompletion(waiter, timed, deadline, cancel)
      } else {
        val remaining = deadline - System.nanoTime()
        if (remaining > 0) {
          LockSupport.parkNanos(this, remaining)
          awaitCompletion(waiter, timed, deadline, cancel)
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

  /** Removes `waiter` if still queued, re-arms for the others, and drops the
   *  entry once nobody waits (also when `dispatch` already took the waiter).
   *  Under `lock`.
   */
  private def dequeue(q: EventQueue, fd: Int, waiter: Waiter): Unit = {
    val e = entry(fd)
    if (e != null) {
      if (e.remove(waiter) && !e.isEmpty) rearm(q, fd, e)
      else dropIfEmpty(q, fd, e)
    }
  }

  /** Registers or re-arms `e` for its waiters. Under `lock`. */
  private def arm(q: EventQueue, fd: Int, e: Entry): Unit =
    if (e.registered) q.modify(fd, e.interest, OneShot, e.token(fd))
    else {
      q.register(fd, e.interest, OneShot, e.token(fd))
      e.registered = true
    }

  /** On failure wakes the waiters; they retry and see the error. */
  private def rearm(q: EventQueue, fd: Int, e: Entry): Unit =
    try arm(q, fd, e)
    catch { case _: IOException => e.completeAll(ready = true) }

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
  private def pollLoop(q: EventQueue): Unit = {
    val events = new EventQueue.Events(256)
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
        if (reader != null) reader.resolve(ready = true)
        if (writer != null) writer.resolve(ready = true)
        if (!e.isEmpty) rearm(q, fd, e) // one-shot
      }
    } finally lock.unlock()
    if (reader != null) reader.unpark()
    if (writer != null && (writer ne reader)) writer.unpark()
  }
}
