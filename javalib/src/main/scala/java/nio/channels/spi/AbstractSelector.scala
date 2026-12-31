package java.nio.channels.spi

import java.lang.impl.Interruptible
import java.nio.channels.{SelectionKey, Selector}
import java.util.concurrent.atomic.AtomicBoolean

abstract class AbstractSelector protected (selectorProvider: SelectorProvider)
    extends Selector
    with Interruptible {

  private val closed = new AtomicBoolean(false)
  private val cancelled = new java.util.HashSet[SelectionKey]()

  final def close(): Unit =
    if (closed.compareAndSet(false, true)) implCloseSelector()

  protected def implCloseSelector(): Unit

  final def isOpen(): Boolean = !closed.get()

  final def provider(): SelectorProvider = selectorProvider

  /* Used only while synchronized on it, as the javadoc says. */
  protected final def cancelledKeys(): java.util.Set[SelectionKey] = cancelled

  protected def register(
      ch: AbstractSelectableChannel,
      ops: Int,
      att: Object
  ): SelectionKey

  protected final def deregister(key: AbstractSelectionKey): Unit = {
    key.invalidate()
    key.channel() match {
      case ch: AbstractSelectableChannel => ch.removeKey(key)
      case _                             => ()
    }
  }

  // Until end(), Thread.interrupt() wakes this selector up.
  protected final def begin(): Unit = beginInterruptible()

  protected final def end(): Unit = endInterruptible()

  private[java] final def onInterrupt(thread: Thread): Unit = wakeup()

  // Package access for the channel and key classes of this package.

  private[spi] final def registerChannel(
      ch: AbstractSelectableChannel,
      ops: Int,
      att: Object
  ): SelectionKey = register(ch, ops, att)

  private[spi] final def addCancelled(key: SelectionKey): Unit =
    cancelled.synchronized { cancelled.add(key); () }
}
