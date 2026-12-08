package scala.scalanative.runtime.io

import java.io.IOException
import java.util.concurrent.locks.{LockSupport, ReentrantLock}

import scala.annotation.tailrec

import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.runtime.{IOPoller, VirtualThread}

/** The default [[IOPoller]]: one [[EventQueue]] and a daemon thread that
 *  unparks waiters. Each fd has an entry with at most one reader and one
 *  writer, registered with token `(arm << 32) | fd`. Every arm gets a new
 *  number, so events of an earlier arm never wake a later waiter. Created on
 *  the first virtual-thread park. If the queue closes (say, after a failed
 *  kqueue rollback), its waiters are released and the next park opens a new
 *  one.
 *
 *  An entry is one-shot (armed per park, dropped when nobody waits) or, once
 *  its owner parked through [[parkOwned]] on a queue with an edge mode,
 *  persistent: registered for both directions, edge-triggered, until
 *  [[release]]. An edge with no waiter sets that direction's ready flag, which
 *  the next park consumes and returns at once, so readiness that arrives
 *  between `EAGAIN` and the park is not lost. A flag may be stale (the owner
 *  read the data without parking); that only makes a park return early, which
 *  [[IOPoller.park]] allows.
 *
 *  A waiter may also be a [[ReadyCallback]] ([[awaitAsync]], for asynchronous
 *  channels): it takes a slot like a parked thread, but "unparking" it drops
 *  its registration and runs the callback, so no thread waits for it.
 */
private[scalanative] object BuiltinIOPoller extends IOPoller {
  import EventQueue.{EdgeTriggered, Error, HangUp, OneShot, Readable, Writable}
  import IOPoller.{Read, ReadWrite, Write}
  import NativeIO._

  /** A parked thread, or (with `callback`) an [[awaitAsync]] registration of
   *  `fd`, which no thread waits for. On Windows platform threads park here
   *  too.
   */
  private final class Waiter(
      val thread: Thread,
      val callback: ReadyCallback,
      fd: Int
  ) {
    @volatile private var outcome = Waiter.Pending

    def isPending: Boolean = outcome == Waiter.Pending
    def isReady: Boolean = outcome == Waiter.Ready

    /** Sets the outcome; under `lock`, so a timed-out waiter sees it. */
    def resolve(ready: Boolean): Unit =
      outcome = if (ready) Waiter.Ready else Waiter.Cancelled

    /** Wakes the thread, or drops the registration and runs the callback. Not
     *  under `lock`: every resolved waiter ends up here exactly once.
     */
    def unpark(): Unit =
      if (callback == null) LockSupport.unpark(thread)
      else {
        // What a woken thread does in parkThread's finally.
        unparkQuietly(locked(dequeue(fd, this)))
        callback.ready()
      }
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
    var persistent = false // edge-triggered for both directions until release
    // Persistent only: an edge arrived while nobody waited for it.
    var readyRead = false
    var readyWrite = false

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

    /** Clears the ready flags of `events`; returns whether one was set. */
    def takeReady(events: Int): Boolean = {
      val r = events.hasAny(Read) && readyRead
      val w = events.hasAny(Write) && readyWrite
      if (r) readyRead = false
      if (w) readyWrite = false
      r || w
    }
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

  /** The backend the next queue opens with, `null` for the default; tests set
   *  it and close [[currentQueue]] to switch.
   */
  @volatile private[scalanative] var backendForTests: EventQueue.Backend = _

  /** Arms so far (each one a register or modify call); for tests. */
  private[scalanative] def armCount: Int = locked(nextArm)

  /** Whether `fd` has a persistent entry; for tests. */
  private[scalanative] def isPersistent(fd: Int): Boolean =
    locked { val e = entry(fd); e != null && e.persistent }

  /** The ready flags of `fd`'s entry (Read | Write); for tests. */
  private[scalanative] def readyFlags(fd: Int): Int =
    locked {
      val e = entry(fd)
      if (e == null) 0
      else flagIf(e.readyRead, Read) | flagIf(e.readyWrite, Write)
    }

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
  ): Boolean = park(fd, events, deadlineNanos, cancel, owned = false)

  override def parkOwned(
      fd: Long,
      events: Int,
      deadlineNanos: Long,
      cancel: IOPoller.Cancellation
  ): Boolean = park(fd, events, deadlineNanos, cancel, owned = true)

  private def park(
      fd: Long,
      events: Int,
      deadlineNanos: Long,
      cancel: IOPoller.Cancellation,
      owned: Boolean
  ): Boolean = {
    IOWait.checkArgs(fd, events)
    if (cancel.isCancelled) false
    else
      Thread.currentThread() match {
        case vt: VirtualThread if !vt.isPinned =>
          parkThread(vt, fd.toInt, events, deadlineNanos, cancel, owned)
        case t =>
          // Windows has no poll(2) for every handle: every thread parks here.
          if (isWindows)
            parkThread(t, fd.toInt, events, deadlineNanos, cancel, owned)
          else IOWait.blockingWait(fd.toInt, events, deadlineNanos)
      }
  }

  /** Registers `callback` to run once when `fd` may be ready for `events`,
   *  without a waiting thread: the asynchronous counterpart of [[parkOwned]],
   *  for the owner of `fd` after `EAGAIN` (it calls [[release]] before closing
   *  `fd`). At most one registration (or parked thread) per fd and direction.
   *  Returns false when the caller should retry at once instead (readiness is
   *  already known, or the poller restarted); the callback then never runs.
   *  There is no deadline: callers time out on their own and call
   *  [[cancelAsync]].
   */
  private[scalanative] def awaitAsync(
      fd: Int,
      events: Int,
      callback: ReadyCallback
  ): Boolean = {
    IOWait.checkArgs(fd, events)
    if (callback == null) throw new NullPointerException("callback")
    val waiter = new Waiter(null, callback, fd)
    val outcome =
      try locked(enqueue(activeQueue(), fd, events, waiter, owned = true))
      finally unparkRetired()
    outcome == Enqueued
  }

  /** Drops the [[awaitAsync]] registration of `callback` on `fd` for `events`,
   *  if still pending; its callback then never runs.
   */
  private[scalanative] def cancelAsync(
      fd: Int,
      events: Int,
      callback: ReadyCallback
  ): Unit =
    if (fd >= 0) {
      val other = locked {
        val e = entry(fd)
        val w =
          if (e == null) null
          else if (events == Read) e.reader
          else e.writer
        if (w == null || !(w.callback eq callback)) null
        else dequeue(fd, resolved(w, ready = false))
      }
      unparkQuietly(other)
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

  override def release(fd: Long): Unit =
    if (fd >= 0 && fd <= Int.MaxValue) {
      var reader: Waiter = null
      var writer: Waiter = null
      lock.lock()
      try {
        val e = entry(fd.toInt)
        if (e != null) {
          reader = resolved(e.takeReader(), ready = false)
          writer = resolved(e.takeWriter(), ready = false)
          entries(fd.toInt) = null
          if (e.registered && !e.q.isClosed)
            try e.q.unregister(fd)
            catch { case _: IllegalStateException => () } // closed meanwhile
        }
      } finally lock.unlock()
      unparkQuietly(reader)
      unparkQuietly(writer)
    }

  /** Parks `thread` (the current one). A virtual thread's park ends on
   *  interrupt; a platform thread's does not, as a `poll(2)` wait would not.
   */
  private def parkThread(
      thread: Thread,
      fd: Int,
      events: Int,
      deadline: Long,
      cancel: IOPoller.Cancellation,
      owned: Boolean
  ): Boolean = {
    val timed = deadline != IOPoller.NoDeadline
    if (timed && deadline - System.nanoTime() <= 0) false
    else {
      val waiter = new Waiter(thread, null, fd)
      val outcome =
        try locked(enqueue(activeQueue(), fd, events, waiter, owned))
        finally unparkRetired()
      // Already ready, or the queue closed under us (a spurious return, the
      // caller retries).
      if (outcome != Enqueued) true
      else {
        // Checked after enqueue: a canceller's wakeup(fd) that ran before the
        // enqueue had already set the flag.
        try
          awaitCompletion(waiter, timed, deadline, cancel, thread.isVirtual())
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
      cancel: IOPoller.Cancellation,
      interruptible: Boolean
  ): Unit =
    if (waiter.isPending &&
        !(interruptible && waiter.thread.isInterrupted()) &&
        !cancel.isCancelled) {
      if (!timed) {
        LockSupport.park(this)
        awaitCompletion(waiter, timed, deadline, cancel, interruptible)
      } else {
        val remaining = deadline - System.nanoTime()
        if (remaining > 0) {
          LockSupport.parkNanos(this, remaining)
          awaitCompletion(waiter, timed, deadline, cancel, interruptible)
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
      val forced = backendForTests
      val q = if (forced == null) EventQueue.open() else EventQueue.open(forced)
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

  // Outcomes of `enqueue`.
  private final val Enqueued = 0
  private final val AlreadyReady = 1
  private final val QueueClosed = 2

  /** Adds `waiter` to the entry of `fd` and arms it. An owned park on a queue
   *  with an edge mode makes the entry persistent first; a persistent entry
   *  with a ready flag for `events` takes no waiter. Under `lock`.
   */
  private def enqueue(
      q: EventQueue,
      fd: Int,
      events: Int,
      waiter: Waiter,
      owned: Boolean
  ): Int = {
    val e = entryFor(q, fd)
    if (e.isTaken(events)) {
      dropIfEmpty(fd, e)
      throw new IllegalStateException(
        s"another thread is already waiting on fd $fd for the same event"
      )
    }
    try {
      if (e.persistent && !owned) {
        // A raw caller may not have seen EAGAIN: re-arm, which reports the
        // readiness the fd has now as a fresh edge.
        arm(fd, e, ReadWrite, EdgeTriggered)
      } else if (!e.persistent && owned && q.supportsEdgeTriggered) {
        // Reports readiness the fd already has, as a first edge. An fd the
        // queue cannot hold edge-triggered stays one-shot.
        try {
          arm(fd, e, ReadWrite, EdgeTriggered)
          e.persistent = true
        } catch { case _: IOException if !q.isClosed => () }
      }
      if (e.persistent) {
        if (e.takeReady(events)) AlreadyReady
        else { e.add(waiter, events); Enqueued }
      } else {
        e.add(waiter, events)
        arm(fd, e, e.interest, OneShot)
        Enqueued
      }
    } catch {
      case ex: Throwable =>
        e.remove(waiter)
        dropIfEmpty(fd, e)
        if (q.isClosed) { retire(q); QueueClosed }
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
    else if (e.persistent) { e.remove(waiter); null } // stays registered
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

  /** Registers or re-arms `e` under a new arm number, which `dispatch` accepts
   *  only once the kernel took the change. Under `lock`.
   */
  private def arm(fd: Int, e: Entry, interest: Int, mode: Int): Unit = {
    nextArm += 1
    val next = nextArm
    val token = (next.toLong << 32) | (fd.toLong & 0xffffffffL)
    if (e.registered) e.q.modify(fd, interest, mode, token)
    else {
      e.q.register(fd, interest, mode, token)
      e.registered = true
    }
    e.arm = next
  }

  /** Returns false if arming failed (also on a closed queue); the caller then
   *  releases the waiters, which retry and see the error. Under `lock`.
   */
  private def rearm(fd: Int, e: Entry): Boolean =
    try { arm(fd, e, e.interest, OneShot); true }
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

  /** Drops a one-shot `e` once nobody waits; a closed queue has nothing to
   *  unregister. Persistent entries stay until [[release]]. Under `lock`.
   */
  private def dropIfEmpty(fd: Int, e: Entry): Unit =
    if (e.isEmpty && !e.persistent) {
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
      if (e != null && e.arm == arm && e.persistent) {
        // An edge nobody waits for is kept for the next park.
        if (failed || flags.hasAny(Readable)) {
          reader = e.takeReader()
          if (reader == null) e.readyRead = true
        }
        if (failed || flags.hasAny(Writable)) {
          writer = e.takeWriter()
          if (writer == null) e.readyWrite = true
        }
        resolved(reader, ready = true)
        resolved(writer, ready = true)
      } else if (e != null && e.arm == arm) {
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
