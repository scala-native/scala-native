package java.nio.channels.spi

import java.nio.channels.SelectionKey
import java.util.concurrent.atomic.AtomicBoolean

abstract class AbstractSelectionKey protected () extends SelectionKey {
  private val valid = new AtomicBoolean(true)

  final def isValid(): Boolean = valid.get()

  /* Queued once for deregistration by the next selection. */
  final def cancel(): Unit =
    if (valid.compareAndSet(true, false)) selector() match {
      case sel: AbstractSelector => sel.addCancelled(this)
      case _                     => ()
    }

  /** Invalidates the key without queuing it: its selector is closing. */
  private[channels] final def invalidate(): Unit = valid.set(false)
}
