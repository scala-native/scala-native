package java.nio.channels

import java.io.Closeable
import java.nio.channels.spi.SelectorProvider
import java.util.function.Consumer

abstract class Selector protected () extends Closeable {
  def isOpen(): Boolean
  def provider(): SelectorProvider
  def keys(): java.util.Set[SelectionKey]
  def selectedKeys(): java.util.Set[SelectionKey]
  def selectNow(): Int
  def select(timeout: Long): Int
  def select(): Int

  /** @since JDK 11 */
  def select(action: Consumer[SelectionKey], timeout: Long): Int = {
    if (timeout < 0) throw new IllegalArgumentException("Negative timeout")
    selectWith(action, timeout)
  }

  /** @since JDK 11 */
  def select(action: Consumer[SelectionKey]): Int = select(action, 0L)

  /** @since JDK 11 */
  def selectNow(action: Consumer[SelectionKey]): Int = selectWith(action, -1L)

  /* The default consumer selection, as the javadoc describes it: clear the
   * selected-key set, select, then hand each selected key to `action`.
   * `timeout` -1 means selectNow().
   */
  private def selectWith(action: Consumer[SelectionKey], timeout: Long): Int = {
    java.util.Objects.requireNonNull(action)
    synchronized {
      val selected = selectedKeys()
      selected.synchronized {
        selected.clear()
        if (timeout < 0) selectNow() else select(timeout)
        val ks = selected.toArray(new Array[SelectionKey](0))
        selected.clear()
        var i = 0
        while (i < ks.length) {
          action.accept(ks(i))
          if (!isOpen()) throw new ClosedSelectorException()
          i += 1
        }
        ks.length
      }
    }
  }

  def wakeup(): Selector
  def close(): Unit
}

object Selector {
  def open(): Selector = SelectorProvider.provider().openSelector()
}
