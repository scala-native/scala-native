package java.nio.channels

import java.io.IOException
import java.nio.channels.spi.{
  AbstractSelectableChannel, AbstractSelectionKey, AbstractSelector,
  SelectorProvider
}
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import java.util.function.{BooleanSupplier, Consumer}

import scala.scalanative.nio.SelectorWait
import scala.scalanative.runtime.io.EventQueue

/** The default selector: one level-triggered [[EventQueue]] (K9).
 *
 *  Locks, outermost first:
 *    - the selector monitor, then the selected-key set's monitor: held for a
 *      whole selection and by close(), as the `Selector` javadoc specifies. A
 *      virtual thread may hold them while it is parked: monitor ownership
 *      follows the virtual thread, not its carrier;
 *    - `regLock`: registration state (`byFd`, the update queue, each key's
 *      queue state). Held only briefly and never while calling into a channel,
 *      so `register`, `interestOps` and channel close never wait for a
 *      selection in progress (K5).
 *  A channel's key lock may be held when `register` takes `regLock`, so this
 *  class never takes a channel's key lock (through `deregister`) while holding
 *  `regLock`.
 *
 *  Interest changes are queued and applied to the queue at the start of the
 *  next selection, so a selection uses the interest sets current when it began.
 *  A key's descriptor is removed from the queue when its channel closes (before
 *  the descriptor is released, see [[channelClosing]]), or when a cancelled key
 *  is deregistered.
 *
 *  Waiting (K3, K9) is [[SelectorWait]]: virtual threads unmount while they
 *  wait. `wakeup()` signals the queue; an interrupt calls `wakeup()`.
 */
private[channels] final class SelectorImpl(selProvider: SelectorProvider)
    extends AbstractSelector(selProvider) {
  import SelectorImpl._

  private val queue = EventQueue.open()

  private val keySet = java.util.Collections.newSetFromMap(
    new ConcurrentHashMap[SelectionKey, java.lang.Boolean]()
  )
  private val publicKeys = java.util.Collections.unmodifiableSet(keySet)
  private val selected = new java.util.HashSet[SelectionKey]()
  private val publicSelected = new UngrowableSet(selected)

  private val regLock = new ReentrantLock()
  // A channel's close takes regLock: see QuietLock.
  @inline private def registration[T](body: => T): T =
    QuietLock.locked(regLock)(body)
  // Guarded by regLock.
  private var byFd = new Array[SelectionKeyImpl](64)
  private val updates = new java.util.ArrayDeque[SelectionKeyImpl]()
  private var nextSeq = 0

  private val wakeupPending = new AtomicBoolean(false)
  // A selection is in progress (set before it applies the queued updates).
  @volatile private var selecting = false

  // Owned by the selecting thread (under the selector monitor).
  private var events = new EventQueue.Events(InitialEvents)
  private val readyKeys = new java.util.ArrayList[SelectionKeyImpl]()
  private var selections = 0L

  private val stopWaiting = new BooleanSupplier {
    def getAsBoolean(): Boolean = wakeupPending.get() || !isOpen()
  }

  private def ensureOpen(): Unit =
    if (!isOpen()) throw new ClosedSelectorException()

  // Key sets

  def keys(): java.util.Set[SelectionKey] = {
    ensureOpen()
    publicKeys
  }

  def selectedKeys(): java.util.Set[SelectionKey] = {
    ensureOpen()
    publicSelected
  }

  // Registration

  protected def register(
      ch: AbstractSelectableChannel,
      ops: Int,
      att: Object
  ): SelectionKey = ch match {
    case c: SelChImpl if ch.provider() eq provider() =>
      registration {
        // Checked under regLock: close() deregisters what it finds under it.
        ensureOpen()
        val fd = c.selectorFd
        if (fd >= byFd.length) {
          var n = byFd.length
          while (n <= fd) n *= 2
          byFd = java.util.Arrays.copyOf(byFd, n)
        }
        val key = new SelectionKeyImpl(c, this, fd, nextSeq)
        nextSeq += 1
        key.initInterest(ops)
        key.attach(att) // before a selection can see the key
        byFd(fd) = key
        key.updatePending = true
        updates.add(key)
        keySet.add(key)
        key
      }
    case _ => throw new IllegalSelectorException()
  }

  /** Queues `key`'s new interest set for the next selection. */
  private[channels] def interestChanged(key: SelectionKeyImpl): Unit =
    registration {
      if (!key.updatePending && !key.detached) {
        key.updatePending = true
        updates.add(key)
      }
    }

  /** The channel's readiness mapping changed (a connect started): re-applies
   *  `key`'s interest set, waking a selection in progress so it re-arms.
   */
  private[channels] def refreshInterest(key: SelectionKeyImpl): Unit =
    if (key.isValid()) {
      interestChanged(key)
      // A selection that has not applied its updates yet sees this one; an
      // action of the current selection leaves it to the next.
      if (selecting && !Thread.holdsLock(this)) wakeup()
    }

  /** The channel of `key` is closing: removes its descriptor from the queue
   *  before the descriptor is released and its number reused. The key itself
   *  stays in the key set until the next selection deregisters it.
   */
  private[channels] def channelClosing(key: SelectionKeyImpl): Unit =
    registration(detach(key))

  /** Under regLock. */
  private def detach(key: SelectionKeyImpl): Unit =
    if (!key.detached) {
      key.detached = true
      if (key.armed >= 0) {
        key.armed = -1
        if (!queue.isClosed)
          try queue.unregister(key.fd.toLong)
          catch { case _: IllegalStateException => () } // closed meanwhile
      }
      if (byFd(key.fd) eq key) byFd(key.fd) = null
    }

  // Selection

  def selectNow(): Int = doSelect(null, 0L)

  def select(timeout: Long): Int = {
    if (timeout < 0) throw new IllegalArgumentException("Negative timeout")
    doSelect(null, if (timeout == 0) -1L else millisToNanos(timeout))
  }

  def select(): Int = doSelect(null, -1L)

  override def select(action: Consumer[SelectionKey], timeout: Long): Int = {
    if (timeout < 0) throw new IllegalArgumentException("Negative timeout")
    doSelect(
      java.util.Objects.requireNonNull(action),
      if (timeout == 0) -1L else millisToNanos(timeout)
    )
  }

  override def select(action: Consumer[SelectionKey]): Int =
    select(action, 0L)

  override def selectNow(action: Consumer[SelectionKey]): Int =
    doSelect(java.util.Objects.requireNonNull(action), 0L)

  /** One selection; `timeoutNanos` is -1 (no limit), 0 (now) or positive. */
  private def doSelect(
      action: Consumer[SelectionKey],
      timeoutNanos: Long
  ): Int = synchronized {
    ensureOpen()
    // Only an action of this selection can get here while it is in progress.
    if (selecting)
      throw new IllegalStateException("A selection is already in progress")
    publicSelected.synchronized {
      processCancelled()
      selecting = true
      try {
        applyUpdates()
        val n = waitForEvents(timeoutNanos)
        val count = if (n > 0) processEvents(n, action) else 0
        processCancelled()
        count
      } finally selecting = false
    }
  }

  /** Step (1) and (3): deregisters the cancelled keys. */
  private def processCancelled(): Unit = {
    val cks = cancelledKeys()
    val batch = cks.synchronized {
      if (cks.isEmpty()) null
      else {
        val arr = cks.toArray(new Array[SelectionKey](0))
        cks.clear()
        arr
      }
    }
    if (batch != null) {
      var i = 0
      while (i < batch.length) {
        batch(i) match {
          case k: SelectionKeyImpl =>
            registration(detach(k))
            keySet.remove(k)
            selected.remove(k)
            deregister(k) // takes the channel's key lock: not under regLock
          case _ => ()
        }
        i += 1
      }
    }
  }

  /** Applies the queued interest changes to the queue. */
  private def applyUpdates(): Unit = registration {
    var k = updates.poll()
    while (k != null) {
      k.updatePending = false
      if (k.isValid() && !k.detached) {
        val ops = k.currentInterest
        k.selectInterest = ops
        val wanted = k.chan.eventInterest(ops)
        try {
          if (k.armed < 0) {
            queue.register(
              k.fd.toLong,
              wanted,
              EventQueue.Mode.LevelTriggered,
              k.token
            )
            k.armed = wanted
          } else if (wanted != k.armed) {
            queue.modify(
              k.fd.toLong,
              wanted,
              EventQueue.Mode.LevelTriggered,
              k.token
            )
            k.armed = wanted
          }
        } catch {
          case t: Throwable =>
            // Kept for the next selection, which retries it.
            k.updatePending = true
            updates.addFirst(k)
            throw t
        }
      }
      k = updates.poll()
    }
    val needed = Math.min(MaxEvents, keySet.size())
    if (needed > events.capacity)
      events = new EventQueue.Events(Math.max(needed, events.capacity * 2))
  }

  private def waitForEvents(timeoutNanos: Long): Int =
    if (timeoutNanos == 0L) {
      // selectNow clears a pending wakeup.
      wakeupPending.set(false)
      queue.poll(events, 0L)
    } else if (wakeupPending.getAndSet(false)) queue.poll(events, 0L)
    else {
      begin() // an interrupt calls wakeup()
      try {
        if (stopWaiting.getAsBoolean() ||
            Thread.currentThread().isInterrupted())
          queue.poll(events, 0L)
        else SelectorWait.await(queue, events, timeoutNanos, stopWaiting)
      } finally {
        end()
        // This selection consumed any wakeup that arrived meanwhile.
        wakeupPending.set(false)
      }
    }

  /** Step (2): updates the keys of `n` events; returns the count to report.
   */
  private def processEvents(n: Int, action: Consumer[SelectionKey]): Int = {
    selections += 1
    val stamp = selections
    // Merge the events of each key (kqueue reports directions separately).
    registration {
      var i = 0
      while (i < n) {
        val fd = events.handle(i).toInt
        val k = if (fd < byFd.length) byFd(fd) else null
        if (k != null && k.token == events.token(i)) {
          if (k.lastSelection != stamp) {
            k.lastSelection = stamp
            k.pendingFlags = 0
            readyKeys.add(k)
          }
          k.pendingFlags |= events.flags(i)
        }
        i += 1
      }
    }
    var count = 0
    try {
      var i = 0
      while (i < readyKeys.size()) {
        val k = readyKeys.get(i)
        val interest = k.selectInterest
        val ops = k.chan.readyOps(k.pendingFlags) & interest
        if (ops != 0 && k.isValid()) {
          if (action != null) {
            k.ready = ops
            count += 1
            action.accept(k)
            ensureOpen() // the action may close this selector
          } else if (selected.contains(k)) {
            val old = k.ready
            if ((ops & ~old) != 0) {
              k.ready = old | ops
              count += 1
            }
          } else {
            selected.add(k)
            k.ready = ops
            count += 1
          }
        }
        i += 1
      }
    } finally readyKeys.clear()
    count
  }

  // Wakeup and close

  def wakeup(): Selector = {
    if (isOpen() && !wakeupPending.getAndSet(true)) queue.wakeup()
    this
  }

  protected def implCloseSelector(): Unit = {
    // isOpen() is false already, so the wait loop stops once woken.
    wakeupPending.set(true)
    queue.wakeup()
    synchronized {
      publicSelected.synchronized {
        val all = registration {
          val ks = keySet.toArray(new Array[SelectionKey](0))
          var i = 0
          while (i < ks.length) {
            ks(i) match {
              case k: SelectionKeyImpl => detach(k)
              case _                   => ()
            }
            i += 1
          }
          updates.clear()
          ks
        }
        var i = 0
        while (i < all.length) {
          all(i) match {
            case k: AbstractSelectionKey =>
              k.invalidate()
              deregister(k)
            case _ => ()
          }
          i += 1
        }
        keySet.clear()
        selected.clear()
        val cks = cancelledKeys()
        cks.synchronized(cks.clear())
        queue.close()
      }
    }
  }
}

private[channels] object SelectorImpl {

  /** Called by a [[SelChImpl]] channel whose readiness mapping changed. */
  def refreshInterest(ch: AbstractSelectableChannel): Unit = {
    val ks = ch.keysSnapshot()
    var i = 0
    while (i < ks.length) {
      ks(i) match {
        case k: SelectionKeyImpl => k.sel.refreshInterest(k)
        case _                   => ()
      }
      i += 1
    }
  }

  /** Called by a closing [[SelChImpl]] channel before it releases its
   *  descriptor: removes the descriptor from every selector's queue.
   */
  def channelClosing(ch: AbstractSelectableChannel): Unit = {
    val ks = ch.keysSnapshot()
    var i = 0
    while (i < ks.length) {
      ks(i) match {
        case k: SelectionKeyImpl => k.sel.channelClosing(k)
        case _                   => ()
      }
      i += 1
    }
  }

  final val InitialEvents = 64
  final val MaxEvents = 4096

  def millisToNanos(ms: Long): Long =
    if (ms >= Long.MaxValue / 1000000L) Long.MaxValue / 2 else ms * 1000000L

  /** The selected-key set as users see it: removal only. */
  final class UngrowableSet(underlying: java.util.Set[SelectionKey])
      extends java.util.AbstractSet[SelectionKey] {
    def iterator(): java.util.Iterator[SelectionKey] = underlying.iterator()
    def size(): Int = underlying.size()
    override def contains(o: Any): Boolean = underlying.contains(o)
    override def remove(o: Any): Boolean = underlying.remove(o)
    override def clear(): Unit = underlying.clear()
    override def add(e: SelectionKey): Boolean =
      throw new UnsupportedOperationException()
  }
}
