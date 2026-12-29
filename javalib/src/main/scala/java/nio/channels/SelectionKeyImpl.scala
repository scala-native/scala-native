package java.nio.channels

import java.nio.channels.spi.AbstractSelectionKey
import java.util.concurrent.atomic.AtomicInteger

import scala.scalanative.nio.SelectorWait
import scala.scalanative.runtime.io.EventQueue

/** A channel that the default [[SelectorImpl]] can register: it owns a socket
 *  descriptor and maps between selection operations and readiness.
 */
private[channels] trait SelChImpl { self: SelectableChannel =>

  private[channels] final def asSelectable: SelectableChannel = self

  /** The descriptor; stays valid until [[SelectorImpl.channelClosing]] has been
   *  called for every key of the channel.
   */
  private[channels] def selectorFd: Int

  /** The `EventQueue` interest set for the selection operations `ops`. */
  private[channels] def eventInterest(ops: Int): SelectorWait.Interest

  /** The ready operations for `EventQueue` event `flags`; the caller masks them
   *  with the key's interest set.
   */
  private[channels] def readyOps(flags: EventQueue.Readiness): Int
}

/** The key of a [[SelChImpl]] channel with a [[SelectorImpl]]. */
private[channels] final class SelectionKeyImpl(
    val chan: SelChImpl,
    val sel: SelectorImpl,
    val fd: Int,
    val seq: Int
) extends AbstractSelectionKey {

  private val interest = new AtomicInteger(0)
  @volatile private[channels] var ready = 0

  // Guarded by the selector's registration lock.
  /** The interest set armed in the queue, or -1 when not in it. */
  private[channels] var armed: SelectorWait.Interest = -1

  /** The descriptor is no longer this key's: closed or deregistered. */
  private[channels] var detached = false
  private[channels] var updatePending = false

  /** The interest set the next selection uses. */
  private[channels] var selectInterest = 0

  // Owned by the selecting thread.
  private[channels] var pendingFlags: EventQueue.Readiness = 0
  private[channels] var lastSelection = 0L

  /** `EventQueue` token: the key's sequence number and its descriptor. */
  def token: Long = (seq.toLong << 32) | (fd.toLong & 0xffffffffL)

  def channel(): SelectableChannel = chan.asSelectable
  def selector(): Selector = sel

  private def ensureValid(): Unit =
    if (!isValid()) throw new CancelledKeyException()

  private def checkOps(ops: Int): Unit =
    if ((ops & ~chan.asSelectable.validOps()) != 0)
      throw new IllegalArgumentException()

  def interestOps(): Int = {
    ensureValid()
    interest.get()
  }

  /** Sets the initial interest set; the selector queues the update. */
  private[channels] def initInterest(ops: Int): Unit = interest.set(ops)

  /** The interest set without the validity check, for the selector. */
  private[channels] def currentInterest: Int = interest.get()

  def interestOps(ops: Int): SelectionKey = {
    ensureValid()
    checkOps(ops)
    interest.set(ops)
    sel.interestChanged(this)
    this
  }

  override def interestOpsOr(ops: Int): Int = {
    ensureValid()
    checkOps(ops)
    var old = interest.get()
    while (!interest.compareAndSet(old, old | ops)) old = interest.get()
    if ((old | ops) != old) sel.interestChanged(this)
    old
  }

  override def interestOpsAnd(ops: Int): Int = {
    ensureValid()
    var old = interest.get()
    while (!interest.compareAndSet(old, old & ops)) old = interest.get()
    if ((old & ops) != old) sel.interestChanged(this)
    old
  }

  def readyOps(): Int = {
    ensureValid()
    ready
  }
}
