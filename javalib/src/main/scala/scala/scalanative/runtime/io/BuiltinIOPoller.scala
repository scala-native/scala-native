package scala.scalanative.runtime.io

import java.io.IOException
import java.util.concurrent.locks.{LockSupport, ReentrantLock}

import scala.annotation.tailrec

import scala.scalanative.runtime.{IOPoller, VirtualThread}

/** The default [[IOPoller]]: one [[EventQueue]] and a daemon thread that
 *  unparks waiters. Each fd has an entry with at most one reader and one
 *  writer, registered one-shot with token `(arm << 32) | fd`. Every arm gets a
 *  new number, so events of an earlier arm never wake a later waiter. Created
 *  on the first virtual-thread park. If the queue closes (say, after a failed
 *  kqueue rollback), its waiters are released and the next park opens a new
 *  one.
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

  /** Waiters of one fd in queue `q`. Guarded by `lock`. */
  private final class Entry(val q: EventQueue) {
    var reader: Waiter = _
    var writer: Waiter = _
    var registered = false
    var arm = 0 // of the arm the kernel holds; events of other arms are stale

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

    /** Removes `waiter` from both slots; returns whether it was there. */
    def remove(waiter: Waiter): Boolean = {
      val wasReader = reader eq waiter
      val wasWriter = writer eq waiter
      if (wasReader) reader = null
      if (wasWriter) writer = null
      wasReader || wasWriter
    }

    /** Detaches the reader, from both slots if it waits for both. */
    def takeReader(): Waiter = { val w = reader; if (w != null) remove(w); w }
    def takeWriter(): Waiter = { val w = writer; if (w != null) remove(w); w }
  }

  // Not a monitor: a contended monitor parks a virtual thread's carrier.
  private val lock = new ReentrantLock()
  @inline private def locked[T](body: => T): T = {
    lock.lock()
    try body
    finally lock.unlock()
  }
  // Guarded by `lock`.
  private var entries = new Array[Entry](256)
  private var nextArm = 0
  private var queue: EventQueue = _
  private var retired: List[Waiter] = Nil // resolved by `retire`, to unpark

  /** The current queue, or null before the first park; for tests. */
  private[scalanative] def currentQueue: EventQueue = locked(queue)

  /** Whether a waiter is registered on `fd` for all of `events`; for tests. */
  private[scalanative] def hasWaiter(fd: Int, events: Int): Boolean =
    locked {
      val e = entry(fd)
      e != null && (!events.hasAny(Read) || e.reader != null) &&
        (!events.hasAny(Write) || e.writer != null)
    }

  override def park(fd: Long, events: Int, deadlineNanos: Long): Boolean =
    park(fd, events, deadlineNanos, NotCancelled)

  override def park(
      fd: Long,
      events: Int,
      deadlineNanos: Long,
      cancel: IOPoller.Cancellation
  ): Boolean = {
    IOWait.checkArgs(fd, events)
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
      deadline: Long,
      cancel: IOPoller.Cancellation
  ): Boolean = {
    val timed = deadline != IOPoller.NoDeadline
    if (timed && deadline - System.nanoTime() <= 0) false
    else {
      val waiter = new Waiter(vt.asInstanceOf[Thread])
      val enqueued =
        try locked(enqueue(activeQueue(), fd, events, waiter))
        finally unparkRetired()
      // The queue closed under us: a spurious return, the caller retries.
      if (!enqueued) true
      else {
        // Checked after enqueue: a canceller's wakeup(fd) that ran before the
        // enqueue had already set the flag.
        try awaitCompletion(waiter, timed, deadline, cancel)
        // Another waiter's unpark failing is not this park's outcome.
        finally unparkQuietly(locked(dequeue(fd, waiter)))
        waiter.isReady
      }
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

  /** The open queue: started on first use, or anew after the previous one
   *  closed, whose waiters are retired first. Under `lock`.
   */
  private def activeQueue(): EventQueue = {
    val current = queue
    if (current != null && !current.isClosed) current
    else {
      if (current != null) retire(current)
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
        queue = q
        q
      } catch {
        case ex: Throwable =>
          q.close()
          throw ex
      }
    }
  }

  /** Drops the entries of the closed queue `q` and resolves their waiters
   *  ready, so they retry and see the fd's state; [[unparkRetired]] wakes them
   *  after the lock is released. Under `lock`.
   */
  private def retire(q: EventQueue): Unit = {
    if (queue eq q) queue = null
    for (fd <- 0 until entries.length) {
      val e = entries(fd)
      if (e != null && (e.q eq q)) {
        entries(fd) = null
        val reader = resolved(e.takeReader(), ready = true)
        val writer = resolved(e.takeWriter(), ready = true)
        if (reader != null) retired ::= reader
        if (writer != null) retired ::= writer
      }
    }
  }

  /** Unparks what [[retire]] resolved, each on its own. Not under `lock`. */
  private def unparkRetired(): Unit = {
    val ws = locked { val ws = retired; retired = Nil; ws }
    ws.foreach(unparkQuietly)
  }

  /** Unparks `w` for a caller whose own outcome must not change: a failure (a
   *  scheduler rejecting the task) cannot be acted on here.
   */
  private def unparkQuietly(w: Waiter): Unit =
    if (w != null)
      try w.unpark()
      catch { case _: Throwable => () }

  /** Adds `waiter` to the entry of `fd` and arms it; returns false if `q`
   *  closed meanwhile. Under `lock`.
   */
  private def enqueue(
      q: EventQueue,
      fd: Int,
      events: Int,
      waiter: Waiter
  ): Boolean = {
    val e = entryFor(q, fd)
    if (e.isTaken(events)) {
      dropIfEmpty(fd, e)
      throw new IllegalStateException(
        s"another thread is already waiting on fd $fd for the same event"
      )
    }
    e.add(waiter, events)
    try { arm(fd, e); true }
    catch {
      case ex: Throwable =>
        e.remove(waiter)
        dropIfEmpty(fd, e)
        if (q.isClosed) { retire(q); false }
        else throw ex
    }
  }

  /** Removes `waiter` if still queued, re-arms for the other one, and drops the
   *  entry once nobody waits (also when `dispatch` already took the waiter).
   *  Returns the other waiter if re-arming failed, resolved and detached, for
   *  the caller to unpark outside the lock. Under `lock`.
   */
  private def dequeue(fd: Int, waiter: Waiter): Waiter = {
    val e = entry(fd)
    if (e == null) null
    else if (e.remove(waiter) && !e.isEmpty) {
      if (rearm(fd, e)) null
      else {
        // Only one direction is left: `waiter` held the other.
        val other = if (e.reader != null) e.takeReader() else e.takeWriter()
        dropIfEmpty(fd, e)
        resolved(other, ready = true)
      }
    } else {
      dropIfEmpty(fd, e)
      null
    }
  }

  /** Registers or re-arms `e` for its waiters under a new arm number, which
   *  `dispatch` accepts only once the kernel took the change. Under `lock`.
   */
  private def arm(fd: Int, e: Entry): Unit = {
    nextArm += 1
    val next = nextArm
    val token = (next.toLong << 32) | (fd.toLong & 0xffffffffL)
    if (e.registered) e.q.modify(fd, e.interest, OneShot, token)
    else {
      e.q.register(fd, e.interest, OneShot, token)
      e.registered = true
    }
    e.arm = next
  }

  /** Returns false if arming failed (also on a closed queue); the caller then
   *  releases the waiters, which retry and see the error. Under `lock`.
   */
  private def rearm(fd: Int, e: Entry): Boolean =
    try { arm(fd, e); true }
    catch { case _: IOException | _: IllegalStateException => false }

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

  /** Drops `e` once nobody waits; a closed queue has nothing to unregister.
   *  Under `lock`.
   */
  private def dropIfEmpty(fd: Int, e: Entry): Unit =
    if (e.isEmpty) {
      if (e.registered && !e.q.isClosed)
        try e.q.unregister(fd)
        catch { case _: IllegalStateException => () } // closed meanwhile
      if (entry(fd) eq e) entries(fd) = null
    }

  private def entry(fd: Int): Entry =
    if (fd < entries.length) entries(fd) else null

  private def entryFor(q: EventQueue, fd: Int): Entry = {
    if (fd >= entries.length)
      entries = java.util.Arrays.copyOf(entries, grownSize(entries.length, fd))
    val existing = entries(fd)
    if (existing != null) existing
    else {
      val e = new Entry(q)
      entries(fd) = e
      e
    }
  }

  /** Dispatches events until `q` closes, then retires its waiters. Must not
   *  stop earlier: parked threads would hang.
   */
  private def pollLoop(q: EventQueue, events: EventQueue.Events): Unit = {
    while (!q.isClosed) {
      val n =
        try q.poll(events, -1L)
        catch {
          case _: Throwable if q.isClosed => 0
          case _: Throwable               => // e.g. ENOMEM: back off
            try Thread.sleep(1)
            catch { case _: InterruptedException => () }
            0
        }
      for (i <- 0 until n) {
        try dispatch(events.token(i), events.flags(i))
        catch { case _: Throwable => () }
      }
    }
    try locked(retire(q))
    finally unparkRetired()
  }

  /** Resolves the waiters an event is for; unparks outside the lock. */
  private def dispatch(token: Long, flags: Int): Unit = {
    val fd = token.toInt
    val arm = (token >>> 32).toInt
    val failed = flags.hasAny(Error | HangUp)
    var reader: Waiter = null
    var writer: Waiter = null
    lock.lock()
    try {
      val e = entry(fd)
      if (e != null && e.arm == arm) {
        if (failed || flags.hasAny(Readable)) reader = e.takeReader()
        if (failed || flags.hasAny(Writable)) writer = e.takeWriter()
        // One-shot: re-arm for a waiter still pending; if that fails, wake it.
        if (!e.isEmpty && !rearm(fd, e)) {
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
