package java.nio.channels.spi

import java.nio.channels._

abstract class AbstractSelectableChannel protected (
    _provider: SelectorProvider
) extends SelectableChannel {

  private val regLock = new Object()
  @volatile private var blocking = true

  final def provider(): SelectorProvider = _provider

  // Selectors are a later change: no channel is ever registered yet.
  final def isRegistered(): Boolean = false

  final def keyFor(sel: Selector): SelectionKey = null

  final def register(sel: Selector, ops: Int, att: Object): SelectionKey = {
    if (!isOpen()) throw new ClosedChannelException()
    if ((ops & ~validOps()) != 0) throw new IllegalArgumentException()
    if (isBlocking()) throw new IllegalBlockingModeException()
    throw new UnsupportedOperationException(
      "Selector is not yet supported by Scala Native"
    )
  }

  protected final def implCloseChannel(): Unit = implCloseSelectableChannel()

  protected def implCloseSelectableChannel(): Unit

  final def isBlocking(): Boolean = blocking

  final def blockingLock(): Object = regLock

  final def configureBlocking(block: Boolean): SelectableChannel =
    regLock.synchronized {
      if (!isOpen()) throw new ClosedChannelException()
      if (blocking != block) {
        if (block && isRegistered()) throw new IllegalBlockingModeException()
        implConfigureBlocking(block)
        blocking = block
      }
      this
    }

  protected def implConfigureBlocking(block: Boolean): Unit
}
