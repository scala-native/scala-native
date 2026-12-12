package java.nio.channels

/** @since JDK 1.7 */
trait AsynchronousChannel extends Channel {
  def close(): Unit
}
