package java.nio.channels

import java.nio.ByteBuffer
import java.util.concurrent.Future

/** @since JDK 1.7 */
trait AsynchronousByteChannel extends AsynchronousChannel {
  def read[A](
      dst: ByteBuffer,
      attachment: A,
      handler: CompletionHandler[Integer, _ >: A]
  ): Unit

  def read(dst: ByteBuffer): Future[Integer]

  def write[A](
      src: ByteBuffer,
      attachment: A,
      handler: CompletionHandler[Integer, _ >: A]
  ): Unit

  def write(src: ByteBuffer): Future[Integer]
}
