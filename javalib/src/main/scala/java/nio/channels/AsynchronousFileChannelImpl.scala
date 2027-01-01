package java.nio.channels

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.attribute.FileAttribute
import java.nio.file.{LinkOption, OpenOption, Path, StandardOpenOption}
import java.util.Objects
import java.util.concurrent.{
  CompletableFuture, ExecutorService, Future, RejectedExecutionException
}

/* An asynchronous view of a FileChannelImpl. Regular files are not pollable,
 * so every operation is a task on the channel's executor, which runs the
 * blocking positional call and then the handler. Locks go through the file
 * channel's FileLockTable entries, so they conflict with FileChannel locks on
 * the same file; acquiredBy() is this channel.
 */
private[channels] final class AsynchronousFileChannelImpl private (
    fc: FileChannelImpl,
    executor: ExecutorService
) extends AsynchronousFileChannel {

  def isOpen(): Boolean = fc.isOpen()

  def close(): Unit = fc.close()

  def size(): Long = fc.size()

  def truncate(size: Long): AsynchronousFileChannel = {
    if (size < 0) throw new IllegalArgumentException("Negative size")
    if (!fc.openForWriting) throw new NonWritableChannelException()
    fc.truncate(size)
    this
  }

  def force(metaData: Boolean): Unit = fc.force(metaData)

  // Reading and writing

  private def checkPosition(position: Long): Unit =
    if (position < 0) throw new IllegalArgumentException("Negative position")

  private def readOp(dst: ByteBuffer, position: Long): FileOp[Integer] = {
    checkPosition(position)
    if (dst.isReadOnly()) throw new IllegalArgumentException("Read-only buffer")
    if (!fc.openForReading) throw new NonReadableChannelException()
    new FileOp[Integer] {
      def body(): Integer = Integer.valueOf(fc.read(dst, position))
    }
  }

  def read[A](
      dst: ByteBuffer,
      position: Long,
      attachment: A,
      handler: CompletionHandler[Integer, _ >: A]
  ): Unit = readOp(dst, position).start(attachment, handler)

  def read(dst: ByteBuffer, position: Long): Future[Integer] =
    readOp(dst, position).startFuture()

  private def writeOp(src: ByteBuffer, position: Long): FileOp[Integer] = {
    Objects.requireNonNull(src, "src")
    checkPosition(position)
    if (!fc.openForWriting) throw new NonWritableChannelException()
    new FileOp[Integer] {
      def body(): Integer = Integer.valueOf(fc.write(src, position))
    }
  }

  def write[A](
      src: ByteBuffer,
      position: Long,
      attachment: A,
      handler: CompletionHandler[Integer, _ >: A]
  ): Unit = writeOp(src, position).start(attachment, handler)

  def write(src: ByteBuffer, position: Long): Future[Integer] =
    writeOp(src, position).startFuture()

  // Locks

  /* The checks and the overlap test run here, so their exceptions are thrown
   * directly; the pool thread only waits for the OS lock.
   */
  private def lockOp(
      position: Long,
      size: Long,
      shared: Boolean
  ): FileOp[FileLock] =
    if (!isOpen()) new FileOp[FileLock] { def body(): FileLock = null }
    else {
      val lock = fc.newLock(position, size, shared, this)
      new FileOp[FileLock] {
        def body(): FileLock = { fc.acquireLock(lock); lock }
        override def abandon(): Unit = FileLockTable.cancel(lock)
        // The caller has no handle to release it; close() releases it too.
        override def onLostResult(lock: FileLock): Unit =
          try lock.release()
          catch { case _: IOException => () }
      }
    }

  def lock[A](
      position: Long,
      size: Long,
      shared: Boolean,
      attachment: A,
      handler: CompletionHandler[FileLock, _ >: A]
  ): Unit = {
    Objects.requireNonNull(handler, "handler") // before the range is reserved
    lockOp(position, size, shared).start(attachment, handler)
  }

  def lock(position: Long, size: Long, shared: Boolean): Future[FileLock] =
    lockOp(position, size, shared).startFuture()

  def tryLock(position: Long, size: Long, shared: Boolean): FileLock =
    fc.tryLockFor(this, position, size, shared)

  /* One operation: initiated open (else it completes with
   * ClosedChannelException), run as an executor task. Future.cancel only
   * stops an operation that has not started: interrupting the pool thread
   * would close the file channel.
   */
  private abstract class FileOp[V <: AnyRef] extends Runnable {
    private var handler: CompletionHandler[V, Any] = null
    private var attachment: Any = null
    private var future: CompletableFuture[V] = null
    private var initiatedOpen = false

    def body(): V

    /** Undoes what initiation did, for a task that never runs. */
    def abandon(): Unit = ()

    /** For a result whose future was cancelled while the task ran. */
    def onLostResult(result: V): Unit = ()

    def start[A](attachment: A, handler: CompletionHandler[V, _ >: A]): Unit = {
      if (handler == null) throw new NullPointerException("handler")
      this.handler = handler.asInstanceOf[CompletionHandler[V, Any]]
      this.attachment = attachment
      submit()
    }

    def startFuture(): Future[V] = {
      val f = new CompletableFuture[V]
      future = f
      submit()
      f
    }

    private def submit(): Unit = {
      initiatedOpen = isOpen()
      try executor.execute(this)
      catch {
        case e: RejectedExecutionException =>
          abandon()
          throw e
      }
    }

    def run(): Unit = {
      val f = future
      if (f != null && f.isDone()) abandon() // cancelled before it started
      else {
        var result: V = null.asInstanceOf[V]
        var exc: Throwable = null
        if (!initiatedOpen) exc = new ClosedChannelException()
        else
          try result = body()
          catch {
            // Closed after the operation was initiated.
            case _: ClosedChannelException =>
              exc = new AsynchronousCloseException()
            case t: Throwable => exc = t
          }
        if (f != null) {
          if (exc != null) f.completeExceptionally(exc)
          else if (!f.complete(result)) onLostResult(result)
        } else
          try
            if (exc == null) handler.completed(result, attachment)
            else handler.failed(exc, attachment)
          catch {
            case t: Throwable =>
              AsynchronousChannelGroupImpl.reportHandlerFailure(t)
          }
      }
    }
  }
}

// Public only so the file system providers outside java.* can reach it.
object AsynchronousFileChannelImpl {
  def open(
      path: Path,
      options: java.util.Set[_ <: OpenOption],
      executor: ExecutorService,
      attrs: Array[FileAttribute[_]]
  ): AsynchronousFileChannel = {
    import StandardOpenOption._
    if (options.contains(APPEND))
      throw new UnsupportedOperationException("APPEND not allowed")
    options.forEach {
      case _: StandardOpenOption | LinkOption.NOFOLLOW_LINKS => ()
      case null => throw new NullPointerException("option")
      case o    => throw new UnsupportedOperationException(s"$o not supported")
    }
    val fc =
      FileChannel.open(path, options, attrs).asInstanceOf[FileChannelImpl]
    val pool =
      if (executor != null) executor
      else DefaultAsynchronousChannelProvider.defaultExecutor
    new AsynchronousFileChannelImpl(fc, pool)
  }
}
