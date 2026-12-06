package java.nio.channels

import java.nio.ByteBuffer
import java.nio.file.attribute.FileAttribute
import java.nio.file.{OpenOption, Path}
import java.util.concurrent.{ExecutorService, Future}

/** @since JDK 1.7 */
abstract class AsynchronousFileChannel protected ()
    extends AsynchronousChannel {

  def size(): Long

  def truncate(size: Long): AsynchronousFileChannel

  def force(metaData: Boolean): Unit

  def lock[A](
      position: Long,
      size: Long,
      shared: Boolean,
      attachment: A,
      handler: CompletionHandler[FileLock, _ >: A]
  ): Unit

  final def lock[A](
      attachment: A,
      handler: CompletionHandler[FileLock, _ >: A]
  ): Unit = lock(0L, java.lang.Long.MAX_VALUE, false, attachment, handler)

  def lock(position: Long, size: Long, shared: Boolean): Future[FileLock]

  final def lock(): Future[FileLock] =
    lock(0L, java.lang.Long.MAX_VALUE, false)

  def tryLock(position: Long, size: Long, shared: Boolean): FileLock

  final def tryLock(): FileLock = tryLock(0L, java.lang.Long.MAX_VALUE, false)

  def read[A](
      dst: ByteBuffer,
      position: Long,
      attachment: A,
      handler: CompletionHandler[Integer, _ >: A]
  ): Unit

  def read(dst: ByteBuffer, position: Long): Future[Integer]

  def write[A](
      src: ByteBuffer,
      position: Long,
      attachment: A,
      handler: CompletionHandler[Integer, _ >: A]
  ): Unit

  def write(src: ByteBuffer, position: Long): Future[Integer]
}

object AsynchronousFileChannel {
  def open(
      file: Path,
      options: java.util.Set[_ <: OpenOption],
      executor: ExecutorService,
      attrs: Array[FileAttribute[_]]
  ): AsynchronousFileChannel =
    file
      .getFileSystem()
      .provider()
      .newAsynchronousFileChannel(file, options, executor, attrs)

  def open(file: Path, options: Array[OpenOption]): AsynchronousFileChannel = {
    val set = new java.util.HashSet[OpenOption]()
    var i = 0
    while (i < options.length) {
      set.add(options(i))
      i += 1
    }
    open(file, set, null, new Array[FileAttribute[_]](0))
  }
}
