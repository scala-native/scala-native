package java.nio.channels

import java.net.SocketOption
import java.nio.channels.spi.AbstractInterruptibleChannel
import java.util.concurrent.locks.ReentrantLock

import scala.scalanative.nio.net.{NetFd, NetOptions}

/* What SocketChannelImpl and ServerSocketChannelImpl share: the open check,
 * socket options, and running a blocking operation between begin() and end().
 */
private[channels] trait NetChannelSupport extends AbstractInterruptibleChannel {
  protected def nfd: NetFd
  protected def ipv6: Boolean
  protected def options: java.util.Set[SocketOption[_]]

  protected final def ensureOpen(): Unit =
    if (!isOpen()) throw new ClosedChannelException()

  @inline protected final def locked[T](lock: ReentrantLock)(body: => T): T = {
    lock.lock()
    try body
    finally lock.unlock()
  }

  /* Runs `body` under `lock`, between begin() and end(). begin() comes first,
   * so an interrupt also releases a thread still waiting for the lock: it
   * closes the channel, which wakes the lock holder.
   */
  @inline protected final def blockingOp[T](lock: ReentrantLock)(
      body: => T
  ): T = {
    var completed = false
    begin()
    try {
      val r = locked(lock)(body)
      completed = true
      r
    } finally end(completed)
  }

  protected final def setOptionImpl[T](
      name: SocketOption[T],
      value: T
  ): Unit = {
    NetOptions.checkSupported(name, options)
    ensureOpen()
    NetOptions.set(nfd, ipv6, name, value)
  }

  def getOption[T](name: SocketOption[T]): T = {
    NetOptions.checkSupported(name, options)
    ensureOpen()
    NetOptions.get(nfd, ipv6, name).asInstanceOf[T]
  }

  def supportedOptions(): java.util.Set[SocketOption[_]] = options
}
