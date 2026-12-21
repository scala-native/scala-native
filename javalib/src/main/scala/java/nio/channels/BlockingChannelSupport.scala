package java.nio.channels

import java.nio.channels.spi.AbstractInterruptibleChannel
import java.util.concurrent.locks.ReentrantLock

/* What every descriptor-backed channel shares: the open check and running a
 * blocking operation between begin() and end().
 */
private[channels] trait BlockingChannelSupport
    extends AbstractInterruptibleChannel {

  protected final def ensureOpen(): Unit =
    if (!isOpen()) throw new ClosedChannelException()

  // Close may take the lock: see QuietLock.
  @inline protected final def locked[T](lock: ReentrantLock)(body: => T): T =
    QuietLock.locked(lock)(body)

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
}
