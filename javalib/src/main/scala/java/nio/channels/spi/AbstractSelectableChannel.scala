package java.nio.channels.spi

import java.nio.channels._
import java.util.concurrent.locks.ReentrantLock

abstract class AbstractSelectableChannel protected (
    _provider: SelectorProvider
) extends SelectableChannel {

  // configureBlocking and register synchronize on it (blockingLock()).
  private val regLock = new Object()
  // Guards `keys`. Never held while calling into a selector's deregistration,
  // which takes the selector's own locks first.
  private val keyLock = new ReentrantLock()
  private val keys = new java.util.ArrayList[SelectionKey](2)
  @volatile private var blocking = true

  // Close takes keyLock: see QuietLock.
  @inline private def withKeys[T](body: => T): T =
    QuietLock.locked(keyLock)(body)

  final def provider(): SelectorProvider = _provider

  final def isRegistered(): Boolean = withKeys(!keys.isEmpty())

  final def keyFor(sel: Selector): SelectionKey = withKeys(findKey(sel))

  // Like the JDK: a key cancelled before the next selection does not count.
  private def hasValidKey(): Boolean = withKeys {
    var i = 0
    while (i < keys.size() && !keys.get(i).isValid()) i += 1
    i < keys.size()
  }

  private def findKey(sel: Selector): SelectionKey = {
    var i = 0
    while (i < keys.size()) {
      val k = keys.get(i)
      if (k.selector() eq sel) return k
      i += 1
    }
    null
  }

  private[spi] final def removeKey(k: SelectionKey): Unit =
    withKeys { keys.remove(k); () }

  /** The keys of this channel, including cancelled ones that are still
   *  registered.
   */
  private[channels] final def keysSnapshot(): Array[SelectionKey] = withKeys {
    keys.toArray(new Array[SelectionKey](0))
  }

  final def register(sel: Selector, ops: Int, att: Object): SelectionKey =
    regLock.synchronized {
      if (!isOpen()) throw new ClosedChannelException()
      if ((ops & ~validOps()) != 0) throw new IllegalArgumentException()
      if (isBlocking()) throw new IllegalBlockingModeException()
      val existing = withKeys(findKey(sel))
      if (existing != null) {
        if (!existing.isValid()) throw new CancelledKeyException()
        existing.interestOps(ops)
        /* Replaced even by null: what JDK 25 does in our shared tests (the
         * javadoc only promises it for a non-null attachment).
         */
        existing.attach(att)
        existing
      } else {
        val as = sel match {
          case as: AbstractSelector => as
          case _                    => throw new IllegalSelectorException()
        }
        /* Under keyLock, so a concurrent close (which cancels the keys it
         * finds under keyLock) cancels this one too.
         */
        withKeys {
          if (!isOpen()) throw new ClosedChannelException()
          val k = as.registerChannel(this, ops, att)
          keys.add(k)
          k
        }
      }
    }

  protected final def implCloseChannel(): Unit = {
    implCloseSelectableChannel()
    // isOpen() is already false: no key can be added after this snapshot.
    val ks = keysSnapshot()
    var i = 0
    while (i < ks.length) {
      ks(i).cancel()
      i += 1
    }
  }

  protected def implCloseSelectableChannel(): Unit

  final def isBlocking(): Boolean = blocking

  final def blockingLock(): Object = regLock

  final def configureBlocking(block: Boolean): SelectableChannel =
    regLock.synchronized {
      if (!isOpen()) throw new ClosedChannelException()
      if (blocking != block) {
        if (block && hasValidKey()) throw new IllegalBlockingModeException()
        implConfigureBlocking(block)
        blocking = block
      }
      this
    }

  protected def implConfigureBlocking(block: Boolean): Unit
}
