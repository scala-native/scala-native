package java.nio.channels

/* A lock of a FileChannelImpl. It is in FileLockTable from its overlap check
 * until its OS lock is gone; `state` changes only under that table's lock.
 * `owner` is the channel acquiredBy() reports: `impl` itself, or the
 * AsynchronousFileChannel that wraps it.
 */
private[java] final class FileLockImpl(
    private[channels] val impl: FileChannelImpl,
    owner: Channel,
    position: Long,
    size: Long,
    shared: Boolean,
    private[channels] val key: FileLockTable.Key,
    // The thread waiting in lock(), woken by close(); null for tryLock and
    // until an asynchronous lock's task starts waiting.
    @volatile private[channels] var waiter: Thread
) extends FileLock(owner, position, size, shared) {
  @volatile private[channels] var state: Int = FileLockImpl.Pending
  // Pending and inside an OS attempt; under the table's lock.
  private[channels] var attempting = false

  // Still valid while a release is in progress: it may fail.
  override def isValid(): Boolean = {
    val s = state
    (s == FileLockImpl.Held || s == FileLockImpl.Releasing) && impl.isOpen()
  }

  // Serialized, so a second call waits for the first one's unlock.
  override def release(): Unit = synchronized {
    if (!impl.isOpen()) throw new ClosedChannelException()
    if (FileLockTable.startRelease(this)) impl.unlock(this)
  }
}

private[channels] object FileLockImpl {
  final val Pending = 0
  final val Held = 1
  final val Releasing = 2
  final val Released = 3
}
