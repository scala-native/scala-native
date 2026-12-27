package scala.scalanative.runtime.io

import java.io.IOException
import java.util.Arrays
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.{LockSupport, ReentrantLock}

import scala.annotation.tailrec

import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.runtime.{IOPoller, VirtualThread}

/** An [[IOPoller]] over one [[EventQueue]], made by `openQueue`, and a daemon
 *  thread that unparks waiters. Each fd has an entry with at most one reader
 *  and one writer, registered with token `(arm << 32) | fd`. Every arm gets a
 *  new number, so events of an earlier arm never wake a later waiter. The queue
 *  is opened on the first park. If the queue closes (say, after a failed kqueue
 *  rollback), its waiters are released and the next park opens a new one.
 *
 *  An entry is one-shot (armed per park, dropped when nobody waits) or, once
 *  its owner parked through [[parkOwned]] on a queue with an edge mode,
 *  persistent: registered edge-triggered until [[release]], for each direction
 *  the owner has parked for. A direction joins at its first park, not before:
 *  most fds never wait to write, and a write filter would report an edge for
 *  every acknowledgement that frees send buffer. An edge with no waiter sets
 *  that direction's ready flag, which the next park consumes and returns at
 *  once, so readiness that arrives between `EAGAIN` and the park is not lost. A
 *  flag may be stale (the owner read the data without parking); that only makes
 *  a park return early, which [[IOPoller.park]] allows.
 *
 *  A waiter may also be a [[ReadyCallback]] ([[awaitAsync]], for asynchronous
 *  channels): it takes a slot like a parked thread, but "unparking" it leaves
 *  the entry and runs the callback, so no thread waits for it.
 */
private[scalanative] class QueuePoller(openQueue: () => EventQueue)
    extends IOPoller {
  import EventQueue.{EdgeTriggered, Error, HangUp, OneShot, Readable, Writable}
  import IOPoller.Interest
  import IOPoller.Interest.{Read, ReadWrite, Write}
  import QueuePoller.ParkOutcome._
  import QueuePoller._

  // Not a monitor: a contended monitor parks a virtual thread's carrier.
  private val lock = new ReentrantLock()

  // Written under `lock`; read without it by the lock-free paths, which fall
  // back to the lock when they miss an entry.
  @volatile private var entries = new Array[Entry](256)

  private var nextArm = 0 // guarded by `lock`
  @volatile private var queue: EventQueue = _ // written under `lock`

  // Resolved by `retire`, to unpark. Written under `lock`; volatile for the
  // lock-free emptiness check in `unparkRetired`.
  @volatile private var retired: List[Waiter] = Nil

  /** Takes `lock`; true if the thread was interrupted meanwhile (its status is
   *  then clear). `lock.lock()` would re-assert such an interrupt with
   *  `Thread.interrupt` while holding `lock`, which runs the thread's
   *  `Interruptible`: a channel closing on interrupt, whose close wakes its
   *  waiters through this poller and so needs `lock` too. The thread that
   *  interrupted holds the channel's close lock meanwhile, so both would wait
   *  on each other. [[unlock]] re-asserts the interrupt after releasing.
   */
  private def acquire(): Boolean = {
    var interrupted = false
    var held = false
    while (!held)
      try {
        lock.lockInterruptibly()
        held = true
      } catch { case _: InterruptedException => interrupted = true }
    interrupted
  }

  private def unlock(interrupted: Boolean): Unit = {
    lock.unlock()
    if (interrupted) Thread.currentThread().interrupt()
  }

  @inline private def locked[T](body: => T): T = {
    val interrupted = acquire()
    try body
    finally unlock(interrupted)
  }

  /** Closes the queue and its thread, for an owner that is done with this
   *  poller. Waiting threads return as if ready and retry; a later park opens a
   *  new queue.
   */
  private[scalanative] def close(): Unit = {
    val q = queue
    if (q != null) q.close()
  }

  /** The current queue, or null before the first park; for tests. */
  private[scalanative] def currentQueue: EventQueue = locked(queue)

  /** Arms so far (each one a register or modify call); for tests. */
  private[scalanative] def armCount: Int = locked(nextArm)

  /** Whether `fd` has a persistent entry; for tests. */
  private[scalanative] def isPersistent(fd: Int): Boolean =
    locked {
      val e = entry(fd)
      e != null && e.persistent
    }

  /** The ready flags of `fd`'s entry (Read | Write); for tests. */
  private[scalanative] def readyFlags(fd: Int): Interest =
    locked {
      val e = entry(fd)
      if (e == null) 0
      else flagIf(e.readyRead, Read) | flagIf(e.readyWrite, Write)
    }

  /** Whether a waiter is registered on `fd` for all of `events`; for tests. */
  private[scalanative] def hasWaiter(fd: Int, events: Interest): Boolean =
    locked {
      val e = entry(fd)
      e != null &&
        (!events.hasAny(Read) || e.reader != null) &&
        (!events.hasAny(Write) || e.writer != null)
    }

  override def park(fd: Long, events: Interest, deadlineNanos: Long): Boolean =
    park(fd, events, deadlineNanos, NotCancelled)

  override def park(
      fd: Long,
      events: Interest,
      deadlineNanos: Long,
      cancel: IOPoller.Cancellation
  ): Boolean = park(fd, events, deadlineNanos, cancel, owned = false)

  override def parkOwned(
      fd: Long,
      events: Interest,
      deadlineNanos: Long,
      cancel: IOPoller.Cancellation
  ): Boolean = park(fd, events, deadlineNanos, cancel, owned = true)

  private def park(
      fd: Long,
      events: Interest,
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

  /** Registers `callback` to run once when `fd` may be ready for `events`, so
   *  that no thread has to wait. Only the owner of `fd` may call it, after its
   *  operation returned `EAGAIN`, and it must call [[release]] before closing
   *  `fd`.
   *
   *  Returns true when registered. Returns false when the caller should retry
   *  its operation at once (readiness is already known, or the poller
   *  restarted); the callback then never runs.
   *
   *  Each fd takes one registration or parked thread per direction. There is no
   *  deadline: callers time out on their own and call [[cancelAsync]].
   */
  private[scalanative] def awaitAsync(
      fd: Int,
      events: Interest,
      callback: ReadyCallback
  ): Boolean = {
    IOWait.checkArgs(fd, events)
    if (callback == null) throw new NullPointerException("callback")
    val waiter = new Waiter(this, null, callback, fd)
    val fast =
      if (events == Read || events == Write) parkPersistent(fd, events, waiter)
      else NotPersistent
    val outcome =
      if (fast != NotPersistent) fast
      else
        try locked(enqueue(activeQueue(), fd, events, waiter, owned = true))
        finally unparkRetired()
    outcome == Enqueued
  }

  /** Drops the [[awaitAsync]] registration of `callback` on `fd` for `events`,
   *  if still pending; its callback then never runs.
   */
  private[scalanative] def cancelAsync(
      fd: Int,
      events: Interest,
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
        else if (w.entry != null) {
          // Persistent: an edge that detached it first runs the callback.
          w.entry.remove(w)
          null
        }
        // One-shot: dispatch takes waiters under `lock` too.
        else dequeue(fd, resolved(w, ready = false))
      }

      unparkQuietly(other)
    }

  override def wakeup(fd: Long): Unit =
    if (fd >= 0 && fd <= Int.MaxValue) {
      var reader: Waiter = null
      var writer: Waiter = null
      val interrupted = acquire()
      try {
        val e = entry(fd.toInt)
        if (e != null) {
          reader = resolved(e.takeReader(), ready = false)
          writer = resolved(e.takeWriter(), ready = false)
        }
      } finally unlock(interrupted)
      unparkAll(reader, writer)
    }

  override def release(fd: Long): Unit =
    if (fd >= 0 && fd <= Int.MaxValue) {
      var reader: Waiter = null
      var writer: Waiter = null
      val interrupted = acquire()
      try {
        val e = entry(fd.toInt)
        if (e != null) {
          reader = resolved(e.takeReader(), ready = false)
          writer = resolved(e.takeWriter(), ready = false)
          entries(fd.toInt) = null
          // An fd already closed (or replaced by dup2) has no kernel
          // registration left: unregister ignores that. A stale one still in
          // the kernel reports an old arm, which dispatch drops.
          if (e.registered && !e.q.isClosed)
            try e.q.unregister(fd)
            catch { case _: IllegalStateException => () } // closed meanwhile
        }
      } finally {
        unlock(interrupted)
        unparkQuietly(reader)
        unparkQuietly(writer)
      }
    }

  /** Parks `thread` (the current one). A virtual thread's park ends on
   *  interrupt; a platform thread's does not, as a `poll(2)` wait would not.
   */
  private def parkThread(
      thread: Thread,
      fd: Int,
      events: Interest,
      deadline: Long,
      cancel: IOPoller.Cancellation,
      owned: Boolean
  ): Boolean = {
    val timed = deadline != IOPoller.NoDeadline
    if (timed && deadline - System.nanoTime() <= 0) false
    else {
      val waiter = new Waiter(this, thread, null, fd)
      val fast =
        if (owned && (events == Read || events == Write))
          parkPersistent(fd, events, waiter)
        else NotPersistent
      val outcome =
        if (fast != NotPersistent) fast
        else
          try locked(enqueue(activeQueue(), fd, events, waiter, owned))
          finally unparkRetired()
      // Already ready, or the queue closed under us (a spurious return, the
      // caller retries).
      if (outcome != Enqueued) true
      else {
        var detachedElsewhere = false
        var interrupted = false
        // Checked after enqueue: a canceller's wakeup(fd) that ran before the
        // enqueue had already set the flag.
        try
          interrupted =
            awaitCompletion(waiter, timed, deadline, cancel, thread.isVirtual())
        finally {
          val e = waiter.entry
          if (e == null)
            leave(fd, waiter)
          else if (waiter.isPending && !e.remove(waiter))
            // Detached by an edge (or a wakeup) about to resolve it: the edge
            // is this waiter's, so report it rather than lose it.
            detachedElsewhere = true
        }

        if (interrupted) thread.interrupt()
        waiter.isReady || detachedElsewhere
      }
    }
  }

  /** An owned park for one direction on a persistent entry of the open queue,
   *  without `lock`; [[NotPersistent]] if there is no such entry.
   */
  private def parkPersistent(
      fd: Int,
      events: Interest,
      waiter: Waiter
  ): ParkOutcome = {
    val e = entry(fd)
    val q = queue
    if (e == null || !e.persistent || (e.edges & events) != events ||
        (e.q ne q) || q.isClosed)
      NotPersistent
    else {
      waiter.entry = e
      val r = e.offer(events == Read, waiter)
      if (r != Enqueued) r
      // Dropped meanwhile (release, or the queue closed and was retired):
      // nobody would wake the waiter. Return spuriously instead.
      else if ((entry(fd) ne e) || q.isClosed) {
        if (e.remove(waiter)) AlreadyReady else Enqueued
      } else Enqueued
    }
  }

  /** Installs `waiter` on persistent `e` for `events`, or consumes a recorded
   *  edge of one of them.
   */
  private def offerAll(
      e: Entry,
      events: Interest,
      waiter: Waiter
  ): ParkOutcome =
    if (events != ReadWrite) e.offer(events == Read, waiter)
    else if (e.takeReady(ReadWrite)) AlreadyReady
    else if (e.offer(read = true, waiter) == AlreadyReady) AlreadyReady
    else if (e.offer(read = false, waiter) == Enqueued) {
      // A read edge may have detached the waiter before the write slot was set.
      if (e.reader ne waiter) e.remove(waiter)
      Enqueued
    }
    // A write edge arrived: leave the read slot, unless an edge already
    // detached the waiter there to resolve it.
    else if (e.remove(waiter)) AlreadyReady
    else Enqueued

  /** Parks until `waiter` is resolved or its wait ends. Unless `interruptible`,
   *  interrupts are cleared, as `park` would not block with one pending;
   *  returns whether one was, for the caller to re-assert.
   */
  private def awaitCompletion(
      waiter: Waiter,
      timed: Boolean,
      deadline: Long,
      cancel: IOPoller.Cancellation,
      interruptible: Boolean
  ): Boolean = {
    @tailrec def loop(interrupted: Boolean): Boolean = {
      val done = !waiter.isPending || cancel.isCancelled ||
        (interruptible && waiter.thread.isInterrupted())
      val remaining = if (done || !timed) 0L else deadline - System.nanoTime()
      if (done || (timed && remaining <= 0)) interrupted
      else {
        if (timed) LockSupport.parkNanos(this, remaining)
        else LockSupport.park(this)
        loop((!interruptible && Thread.interrupted()) || interrupted)
      }
    }

    loop(interrupted = false)
  }

  /** The open queue: started on first use, or anew after the previous one
   *  closed, whose waiters are retired first. Under `lock`.
   */
  private def activeQueue(): EventQueue = {
    val current = queue
    if (current != null && !current.isClosed) current
    else {
      if (current != null) retire(current)
      val q = openQueue()
      try {
        // Allocated here: a failure closes `q` and a later park retries.
        val batch = new Batch(256)
        // No inherited thread locals: the first parking thread is arbitrary.
        val t = new Thread(
          null,
          () => pollLoop(q, batch),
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
        retireWaiters(e)
      }
    }
  }

  /** Detaches the waiters of `e` and resolves them ready, for
   *  [[unparkRetired]]. Under `lock`.
   */
  private def retireWaiters(e: Entry): Unit = {
    val reader = resolved(e.takeReader(), ready = true)
    val writer = resolved(e.takeWriter(), ready = true)
    if (reader != null) retired ::= reader
    if (writer != null) retired ::= writer
  }

  /** Unparks what [[retireWaiters]] resolved, each on its own. Not under
   *  `lock`.
   */
  private def unparkRetired(): Unit =
    if (retired.nonEmpty) {
      val waiters = locked {
        val ws = retired
        retired = Nil
        ws
      }

      waiters.foreach(unparkQuietly)
    }

  /** Takes `waiter` out of the one-shot entry of `fd`. Not under `lock`. */
  private def leave(fd: Int, waiter: Waiter): Unit =
    // Another waiter's unpark failing is not this one's outcome.
    unparkQuietly(locked(dequeue(fd, waiter)))

  /** Unparks `w` for a caller whose own outcome must not change: a failure (a
   *  scheduler rejecting the task) cannot be acted on here.
   */
  private def unparkQuietly(w: Waiter): Unit =
    if (w != null)
      try w.unpark()
      catch { case _: Throwable => () }

  /** Adds `waiter` to the entry of `fd` and arms it. An owned park on a queue
   *  with an edge mode makes the entry persistent first; a persistent entry
   *  with a ready flag for `events` takes no waiter. Under `lock`.
   */
  private def enqueue(
      q: EventQueue,
      fd: Int,
      events: Interest,
      waiter: Waiter,
      owned: Boolean
  ): ParkOutcome = {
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
        val want = e.edges | events
        arm(fd, e, want, EdgeTriggered)
        e.edges = want
      } else if (owned && q.supportsEdgeTriggered &&
          (!e.persistent || (e.edges & events) != events)) {
        // Adds the direction; arming reports readiness the fd already has, as
        // a first edge. An fd the queue cannot hold edge-triggered stays
        // one-shot (and keeps any raw waiter's interest).
        val want = events | (if (e.persistent) e.edges else e.interest)
        try {
          arm(fd, e, want, EdgeTriggered)
          e.edges = want
          e.persistent = true
        } catch { case _: IOException if !q.isClosed && !e.persistent => () }
      }

      if (e.persistent) {
        waiter.entry = e
        val r = offerAll(e, events, waiter)
        if (r != Enqueued) waiter.entry = null
        r
      } else {
        e.add(waiter, events)
        arm(fd, e, e.interest, OneShot)
        Enqueued
      }
    } catch {
      case ex: Throwable =>
        e.remove(waiter)
        // The failed arm may have cost the other waiter its registration.
        if (!e.persistent) retireWaiters(e)
        dropIfEmpty(fd, e)
        if (!q.isClosed) throw ex
        retire(q)
        QueueClosed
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
    else if (e.persistent) {
      e.remove(waiter) // the fd stays registered
      null
    } else if (e.remove(waiter) && !e.isEmpty) {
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
  private def arm(fd: Int, e: Entry, interest: Interest, mode: Int): Unit = {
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
    try {
      arm(fd, e, e.interest, OneShot)
      true
    } catch { case _: IOException | _: IllegalStateException => false }

  /** Ends the wait of `w` (if any) and returns `w`. Under `lock`. */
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
      try {
        w.unpark()
        prior
      } catch {
        case t: Throwable =>
          if (prior == null) t
          else {
            prior.addSuppressed(t)
            prior
          }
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
      entries = Arrays.copyOf(entries, grownSize(entries.length, fd))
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
  private def pollLoop(q: EventQueue, batch: Batch): Unit = {
    while (!q.isClosed) {
      val n =
        try q.poll(batch.events, -1L)
        catch {
          case _: Throwable if q.isClosed => 0
          case _: Throwable               => // e.g. ENOMEM: back off
            try Thread.sleep(1)
            catch { case _: InterruptedException => () }
            0
        }
      if (n > 0) dispatchBatch(batch, n)
    }

    try locked(retire(q))
    finally unparkRetired()
  }

  /** Buffers of one poller thread. Not shared: the thread of a closed queue may
   *  still be dispatching when its replacement starts.
   */
  private final class Batch(capacity: Int) {
    val events = new EventQueue.Events(capacity)
    // Waiters to unpark once `lock` is released; up to two per event.
    val woken = new Array[Waiter](2 * capacity)
    val locking = new Array[Int](capacity) // events that need `lock`
  }

  /** Resolves the waiters of `n` events, then unparks them in event order, each
   *  on its own. Events of persistent entries need no lock; the others are
   *  resolved under one acquisition of `lock`.
   */
  private def dispatchBatch(batch: Batch, n: Int): Unit = {
    val events = batch.events
    val woken = batch.woken
    val locking = batch.locking
    var count = 0 // of waiters in `woken`
    var nLocking = 0

    var i = 0
    while (i < n) {
      val token = events.token(i)
      val e = entry(token.toInt)
      if (e != null && e.persistent && e.arm == (token >>> 32).toInt)
        count = edgeEvent(e, events.flags(i), woken, count)
      else {
        locking(nLocking) = i
        nLocking += 1
      }
      i += 1
    }

    if (nLocking > 0) {
      val interrupted = acquire()
      try {
        var k = 0
        while (k < nLocking) {
          val j = locking(k)
          try
            count = resolveEvent(events.token(j), events.flags(j), woken, count)
          catch { case _: Throwable => () }
          k += 1
        }
      } finally unlock(interrupted)
    }

    i = 0
    while (i < count) {
      unparkQuietly(woken(i))
      woken(i) = null
      i += 1
    }
  }

  /** The edges of an event on persistent `e`: detaches and resolves the waiters
   *  into `woken` from `count`; returns the new count. A waiter resolved
   *  already is skipped: `offerAll` may put one detached from the read slot
   *  into the write slot.
   */
  private def edgeEvent(
      e: Entry,
      flags: Int,
      woken: Array[Waiter],
      count: Int
  ): Int = {
    val failed = flags.hasAny(Error | HangUp)
    val reader =
      if (failed || flags.hasAny(Readable)) e.edge(read = true) else null
    val afterReader = addPending(reader, woken, count)
    val writer =
      if (failed || flags.hasAny(Writable)) e.edge(read = false) else null
    addPending(writer, woken, afterReader)
  }

  private def addPending(w: Waiter, woken: Array[Waiter], count: Int): Int =
    if (w != null && w.isPending) addWoken(w, woken, count) else count

  /** Resolves `w` as ready and puts it at `count`; returns the new count. */
  private def addWoken(w: Waiter, woken: Array[Waiter], count: Int): Int = {
    woken(count) = resolved(w, ready = true)
    count + 1
  }

  /** Detaches and resolves the waiters an event is for, appends them to `woken`
   *  from `count`, and returns the new count. Under `lock`.
   */
  private def resolveEvent(
      token: Long,
      flags: Int,
      woken: Array[Waiter],
      count: Int
  ): Int = {
    val fd = token.toInt
    val arm = (token >>> 32).toInt
    val e = entry(fd)
    if (e == null || e.arm != arm) count // stale
    // Became persistent after the lock-free pass looked.
    else if (e.persistent) edgeEvent(e, flags, woken, count)
    else {
      val failed = flags.hasAny(Error | HangUp)
      var reader: Waiter = null
      var writer: Waiter = null
      if (failed || flags.hasAny(Readable)) reader = e.takeReader()
      if (failed || flags.hasAny(Writable)) writer = e.takeWriter()

      // One-shot: re-arm for a waiter still pending; if that fails, wake it.
      if (!e.isEmpty && !rearm(fd, e)) {
        if (reader == null) reader = e.takeReader()
        if (writer == null) writer = e.takeWriter()
      }

      var c = count
      if (reader != null) c = addWoken(reader, woken, c)
      if (writer != null && (writer ne reader)) c = addWoken(writer, woken, c)
      c
    }
  }
}

private object QueuePoller {
  import IOPoller.Interest
  import IOPoller.Interest.{Read, Write}
  import ParkOutcome._

  /** Where a [[Waiter]]'s wait stands; it leaves `Pending` once. */
  private type WaitState = Int
  private object WaitState {

    /** Still waiting. */
    final val Pending = 0

    /** The fd may be ready, or the queue closed: the caller retries. */
    final val Ready = 1

    /** Ended by `wakeup`, `release` or `cancelAsync`, without readiness. */
    final val Cancelled = 2
  }

  /** How an attempt to install a [[Waiter]] ended. */
  private type ParkOutcome = Int
  private object ParkOutcome {

    /** Installed: the caller waits until it is resolved. */
    final val Enqueued = 0

    /** A recorded edge was consumed: the caller retries at once. */
    final val AlreadyReady = 1

    /** The queue closed meanwhile: the caller retries at once. */
    final val QueueClosed = 2

    /** No persistent entry to use without `lock`: take the locked path. */
    final val NotPersistent = 3
  }

  /** A parked thread, or (with `callback`) an [[awaitAsync]] registration of
   *  `fd`, which no thread waits for. On Windows platform threads park here
   *  too.
   */
  private final class Waiter(
      poller: QueuePoller,
      val thread: Thread,
      val callback: ReadyCallback,
      fd: Int
  ) {
    @volatile private var state: WaitState = WaitState.Pending

    // The persistent entry this waiter was installed in, if any; set before
    // it is installed, read by the parked thread. Such a waiter leaves its
    // slot by compare-and-set, never under `lock`.
    var entry: Entry = null

    def isPending: Boolean = state == WaitState.Pending
    def isReady: Boolean = state == WaitState.Ready

    /** Ends the wait; under `lock`, so a timed-out waiter sees it. */
    def resolve(ready: Boolean): Unit =
      state = if (ready) WaitState.Ready else WaitState.Cancelled

    /** Wakes the thread, or leaves the entry and runs the callback. Not under
     *  `lock`: every resolved waiter ends up here exactly once.
     */
    def unpark(): Unit =
      if (callback == null) LockSupport.unpark(thread)
      else {
        // What a woken thread does when its park ends (parkThread).
        val e = entry
        if (e == null) poller.leave(fd, this)
        else e.remove(this)
        callback.ready()
      }
  }

  /** Waiters of one fd in queue `q`. Each direction has a slot holding nothing,
   *  a [[Waiter]], or (persistent entries only) [[Ready]]: an edge that arrived
   *  while nobody waited. Slots change by compare-and-set, so an owned park on
   *  a persistent entry and the dispatch of its events need no lock (the design
   *  of Go's netpoller, whose per-fd semaphores hold "ready", "waiting" or a
   *  goroutine). The other fields are written under `lock`.
   */
  private final class Entry(val q: EventQueue) {
    private val readSlot = new AtomicReference[AnyRef]()
    private val writeSlot = new AtomicReference[AnyRef]()

    var registered = false

    // Of the arm the kernel holds; events of other arms are stale.
    @volatile var arm = 0

    // Edge-triggered until release, for the directions in `edges`.
    @volatile var persistent = false
    @volatile var edges: Interest = 0

    private def slot(read: Boolean): AtomicReference[AnyRef] =
      if (read) readSlot else writeSlot

    private def waiterIn(read: Boolean): Waiter = slot(read).get() match {
      case w: Waiter => w
      case _         => null
    }

    def reader: Waiter = waiterIn(read = true)
    def writer: Waiter = waiterIn(read = false)

    def readyRead: Boolean = readSlot.get() eq Ready
    def readyWrite: Boolean = writeSlot.get() eq Ready

    def isEmpty: Boolean = reader == null && writer == null

    def interest: Interest =
      flagIf(reader != null, Read) | flagIf(writer != null, Write)

    def isTaken(events: Interest): Boolean =
      (events.hasAny(Read) && reader != null) ||
        (events.hasAny(Write) && writer != null)

    /** Under `lock`, on slots without a waiter. */
    def add(waiter: Waiter, events: Interest): Unit = {
      if (events.hasAny(Read)) readSlot.set(waiter)
      if (events.hasAny(Write)) writeSlot.set(waiter)
    }

    /** Removes `waiter` from both slots; returns whether it was there. */
    def remove(waiter: Waiter): Boolean = {
      val wasReader = readSlot.compareAndSet(waiter, null)
      val wasWriter = writeSlot.compareAndSet(waiter, null)
      wasReader || wasWriter
    }

    /** Detaches the reader, from both slots if it waits for both; null if
     *  another thread detached it first.
     */
    def takeReader(): Waiter = take(read = true)
    def takeWriter(): Waiter = take(read = false)

    @tailrec private def take(read: Boolean): Waiter = {
      val w = waiterIn(read)
      if (w == null) null
      else if (slot(read).compareAndSet(w, null)) {
        slot(!read).compareAndSet(w, null)
        w
      } else take(read)
    }

    /** Clears the ready flags of `events`; returns whether one was set. */
    def takeReady(events: Interest): Boolean = {
      val r = events.hasAny(Read) && readSlot.compareAndSet(Ready, null)
      val w = events.hasAny(Write) && writeSlot.compareAndSet(Ready, null)
      r || w
    }

    /** An edge for one direction of a persistent entry: detaches the waiter, or
     *  records the edge for the next park. Returns the detached waiter.
     */
    @tailrec def edge(read: Boolean): Waiter = {
      val s = slot(read)
      s.get() match {
        case w: Waiter =>
          if (s.compareAndSet(w, null)) {
            slot(!read).compareAndSet(w, null)
            w
          } else edge(read)
        case null =>
          if (s.compareAndSet(null, Ready)) null else edge(read)
        case _ => null // already Ready
      }
    }

    /** An owned park for one direction of a persistent entry: consumes a
     *  recorded edge, or installs `waiter`.
     */
    @tailrec def offer(read: Boolean, waiter: Waiter): ParkOutcome = {
      val s = slot(read)
      s.get() match {
        case null =>
          if (s.compareAndSet(null, waiter)) Enqueued else offer(read, waiter)
        case _: Waiter =>
          throw new IllegalStateException(
            "another thread is already waiting on this fd for the same event"
          )
        case _ =>
          if (s.compareAndSet(Ready, null)) AlreadyReady
          else offer(read, waiter)
      }
    }
  }

  /** Slot value: an edge arrived while nobody waited. */
  private object Ready

  private object NotCancelled extends IOPoller.Cancellation {
    def isCancelled: Boolean = false
  }
}
