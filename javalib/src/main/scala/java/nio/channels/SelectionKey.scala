package java.nio.channels

import java.util.concurrent.atomic.AtomicReference

abstract class SelectionKey protected () {
  private val attached = new AtomicReference[Object]()

  def channel(): SelectableChannel
  def selector(): Selector
  def isValid(): Boolean
  def cancel(): Unit
  def interestOps(): Int
  def interestOps(ops: Int): SelectionKey

  /** @since JDK 11 */
  def interestOpsOr(ops: Int): Int = synchronized {
    val old = interestOps()
    interestOps(old | ops)
    old
  }

  /** @since JDK 11 */
  def interestOpsAnd(ops: Int): Int = synchronized {
    val old = interestOps()
    interestOps(old & ops)
    old
  }

  def readyOps(): Int

  final def isReadable(): Boolean = (readyOps() & SelectionKey.OP_READ) != 0
  final def isWritable(): Boolean = (readyOps() & SelectionKey.OP_WRITE) != 0
  final def isConnectable(): Boolean =
    (readyOps() & SelectionKey.OP_CONNECT) != 0
  final def isAcceptable(): Boolean =
    (readyOps() & SelectionKey.OP_ACCEPT) != 0

  final def attach(ob: Object): Object = attached.getAndSet(ob)
  final def attachment(): Object = attached.get()
}

object SelectionKey {
  final val OP_READ = 1 << 0
  final val OP_WRITE = 1 << 2
  final val OP_CONNECT = 1 << 3
  final val OP_ACCEPT = 1 << 4
}
