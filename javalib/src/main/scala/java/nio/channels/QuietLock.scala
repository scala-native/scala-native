package java.nio.channels

import java.util.concurrent.locks.ReentrantLock

/* Takes a lock that a channel's close also takes. `lock.lock()` re-asserts an
 * interrupt that came while waiting with the lock held, which runs the
 * thread's close hook: that waits for the interrupting thread, itself closing
 * the channel and waiting for the lock. Here the interrupt is re-asserted
 * before taking the lock, so the hook has closed the channel by then.
 */
private[channels] object QuietLock {

  def lock(lock: ReentrantLock): Unit =
    try lock.lockInterruptibly()
    catch {
      case _: InterruptedException =>
        Thread.currentThread().interrupt()
        lock.lock()
    }

  @inline def locked[T](lock: ReentrantLock)(body: => T): T = {
    QuietLock.lock(lock)
    try body
    finally lock.unlock()
  }
}
