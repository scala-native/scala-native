package java.nio.channels

import java.nio.channels.spi.{
  AbstractSelectableChannel, AbstractSelector, SelectorProvider
}
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import java.util.concurrent.{ConcurrentHashMap, TimeUnit}
import java.util.function.{BooleanSupplier, Consumer}

import scala.scalanative.nio.SelectorWait
import scala.scalanative.runtime.io.{EventQueue, FdTable}

/** The default selector: one level-triggered [[EventQueue]].
 *
 *  Locks, outermost first:
 *    - the selector monitor, then the selected-key set's monitor: held for a
 *      whole selection and by close(), as the `Selector` javadoc specifies. A
 *      virtual thread may hold them while it is parked: monitor ownership
 *      follows the virtual thread, not its carrier;
 *    - `regLock`: registration state (`byFd`, the update queue, each key's
 *      queue state). Held only briefly and never while calling into a channel,
 *      so `register`, `interestOps` and channel close never wait for a
 *      selection in progress.
 *  A channel's key lock may be held when `register` takes `regLock`, so this
 *  class never takes a channel's key lock (through `deregister`) while holding
 *  `regLock`.
 *
 *  Interest changes are queued and applied at the start of the next selection,
 *  so a selection uses the interest sets current when it began.
 */
private[channels] final class SelectorImpl(selProvider: SelectorProvider)
    extends AbstractSelector(selProvider) {
  import SelectorImpl._

  private val queue = EventQueue.open()

  private val keySet = ConcurrentHashMap.newKeySet[SelectionKeyImpl]
  private val publicKeys =
    java.util.Collections.unmodifiableSet[SelectionKey](keySet)
  private val selected = new java.util.HashSet[SelectionKey]()
  private val publicSelected = new UngrowableSet(selected)

  private val regLock = new ReentrantLock()
  // A channel's close takes regLock: see QuietLock.
  @inline private def registration[T](body: => T): T =
    QuietLock.locked(regLock)(body)
  // Guarded by regLock.
  private val byFd = new FdTable[SelectionKeyImpl]
  private val updates = new java.util.ArrayDeque[SelectionKeyImpl]()
  private var nextToken = 0L

  private val wakeupPending = new AtomicBoolean(false)
  // A selection is in progress (set before it applies the queued updates).
  @volatile private var selecting = false

  // Owned by the selecting thread (under the selector monitor).
  private var events = new EventQueue.Events(InitialEvents)
  private val readyKeys = new java.util.ArrayList[SelectionKeyImpl]()
  private var selections = 0L

  private val stopWaiting: BooleanSupplier =
    () => wakeupPending.get() || !isOpen()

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
        val key = new SelectionKeyImpl(c, this, fd, nextToken, ops)
        nextToken += 1
        key.attach(att) // before a selection can see the key
        byFd(fd) = key
        interestChanged(key)
        keySet.add(key)
        key
      }
    case _ => throw new IllegalSelectorException()
  }

  /** Queues `key`'s new interest set for the next selection. */
  private[channels] def interestChanged(key: SelectionKeyImpl): Unit =
    registration {
      if (!key.updatePending && attached(key)) {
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

  /** `key`'s descriptor now names another socket, which the queue does not
   *  watch: arms it again, also for a selection in progress.
   */
  private[channels] def descriptorReplaced(key: SelectionKeyImpl): Unit = {
    registration {
      if (attached(key) && key.armed >= 0 && !queue.isClosed) {
        try queue.unregister(key.fd.toLong)
        catch { case _: IllegalStateException => () } // closed meanwhile
        key.armed = -1
      }
    }
    refreshInterest(key)
  }

  /** The channel of `key` is closing: removes its descriptor from the queue
   *  before the descriptor is released and its number reused. The key itself
   *  stays in the key set until the next selection deregisters it.
   */
  private[channels] def channelClosing(key: SelectionKeyImpl): Unit =
    registration(detach(key))

  /** Whether the descriptor is still `key`'s: its channel is open and the key
   *  is not deregistered. Under regLock.
   */
  private def attached(key: SelectionKeyImpl): Boolean = byFd(key.fd) eq key

  /** Under regLock. */
  private def detach(key: SelectionKeyImpl): Unit =
    if (attached(key)) {
      byFd(key.fd) = null
      if (key.armed >= 0 && !queue.isClosed)
        try queue.unregister(key.fd.toLong)
        catch { case _: IllegalStateException => () } // closed meanwhile
    }

  // Selection

  def selectNow(): Int = doSelect(null, 0L)

  def select(timeout: Long): Int = doSelect(null, timeoutNanos(timeout))

  def select(): Int = doSelect(null, -1L)

  override def select(action: Consumer[SelectionKey], timeout: Long): Int = {
    val nanos = timeoutNanos(timeout)
    doSelect(java.util.Objects.requireNonNull(action), nanos)
  }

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
          case k: SelectionKeyImpl => dispose(k)
          case _                   => ()
        }
        i += 1
      }
    }
  }

  private def dispose(key: SelectionKeyImpl): Unit = {
    registration(detach(key))
    keySet.remove(key)
    selected.remove(key)
    deregister(key) // takes the channel's key lock: not under regLock
  }

  /** Applies the queued interest changes to the queue. */
  private def applyUpdates(): Unit = registration {
    var k = updates.poll()
    while (k != null) {
      k.updatePending = false
      if (k.isValid() && attached(k)) {
        val ops = k.currentInterest
        k.selectInterest = ops
        val wanted = k.chan.eventInterest(ops)
        try {
          val fd = k.fd.toLong
          val mode = EventQueue.Mode.LevelTriggered
          if (k.armed < 0) queue.register(fd, wanted, mode, k.token)
          else if (wanted != k.armed) queue.modify(fd, wanted, mode, k.token)
          k.armed = wanted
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
    // Every selection consumes a pending wakeup, selectNow included.
    if (wakeupPending.getAndSet(false) || timeoutNanos == 0L)
      queue.poll(events, 0L)
    else {
      begin() // an interrupt calls wakeup()
      try SelectorWait.await(queue, events, timeoutNanos, stopWaiting)
      finally {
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
        val k = byFd(events.handle(i).toInt)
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
        val ops = k.chan.readyOps(k.pendingFlags) & k.selectInterest
        if (ops != 0 && k.isValid()) {
          if (action != null) {
            k.ready = ops
            count += 1
            action.accept(k)
            ensureOpen() // the action may close this selector
          } else if (selected.add(k)) {
            k.ready = ops
            count += 1
          } else {
            val old = k.ready
            if ((ops & ~old) != 0) {
              k.ready = old | ops
              count += 1
            }
          }
        }
        i += 1
      }
    } finally readyKeys.clear()
    count
  }

  // Wakeup and close

  def wakeup(): Selector = {
    // Without a selection in progress the flag is enough: a selection sets
    // `selecting` before it reads the flag.
    if (isOpen() && !wakeupPending.getAndSet(true) && selecting) queue.wakeup()
    this
  }

  protected def implCloseSelector(): Unit = {
    // isOpen() is false already, so the wait loop stops once woken.
    wakeupPending.set(true)
    queue.wakeup()
    synchronized {
      publicSelected.synchronized {
        // First, so the keys need not be removed from it one by one.
        queue.close()
        // Under regLock, so it includes a registration in progress.
        val all = registration {
          updates.clear()
          keySet.toArray(new Array[SelectionKeyImpl](0))
        }
        var i = 0
        while (i < all.length) {
          dispose(all(i))
          i += 1
        }
        val cks = cancelledKeys()
        cks.synchronized(cks.clear())
      }
    }
  }
}

private[channels] object SelectorImpl {

  /** Called by a [[SelChImpl]] channel whose readiness mapping changed. */
  def refreshInterest(ch: AbstractSelectableChannel): Unit =
    foreachKey(ch)(k => k.sel.refreshInterest(k))

  /** Called by a [[SelChImpl]] channel after it put another socket behind its
   *  descriptor.
   */
  def descriptorReplaced(ch: AbstractSelectableChannel): Unit =
    foreachKey(ch)(k => k.sel.descriptorReplaced(k))

  /** Called by a closing [[SelChImpl]] channel before it releases its
   *  descriptor: removes the descriptor from every selector's queue.
   */
  def channelClosing(ch: AbstractSelectableChannel): Unit =
    foreachKey(ch)(k => k.sel.channelClosing(k))

  private def foreachKey(
      ch: AbstractSelectableChannel
  )(f: SelectionKeyImpl => Unit): Unit = {
    val ks = ch.keysSnapshot()
    var i = 0
    while (i < ks.length) {
      ks(i) match {
        case k: SelectionKeyImpl => f(k)
        case _                   => ()
      }
      i += 1
    }
  }

  final val InitialEvents = 64
  final val MaxEvents = 4096

  /** The `doSelect` timeout for a `select` timeout, where 0 means no limit. */
  private def timeoutNanos(millis: Long): Long =
    if (millis < 0) throw new IllegalArgumentException("Negative timeout")
    else if (millis == 0) -1L
    else TimeUnit.MILLISECONDS.toNanos(millis)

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
