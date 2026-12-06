package java.nio.channels.spi

import java.nio.channels.{
  AsynchronousChannelGroup, AsynchronousServerSocketChannel,
  AsynchronousSocketChannel, DefaultAsynchronousChannelProvider
}
import java.util.concurrent.{ExecutorService, ThreadFactory}

/** @since JDK 1.7 */
abstract class AsynchronousChannelProvider protected () {
  def openAsynchronousChannelGroup(
      nThreads: Int,
      threadFactory: ThreadFactory
  ): AsynchronousChannelGroup

  def openAsynchronousChannelGroup(
      executor: ExecutorService,
      initialSize: Int
  ): AsynchronousChannelGroup

  def openAsynchronousServerSocketChannel(
      group: AsynchronousChannelGroup
  ): AsynchronousServerSocketChannel

  def openAsynchronousSocketChannel(
      group: AsynchronousChannelGroup
  ): AsynchronousSocketChannel
}

object AsynchronousChannelProvider {

  /* The system-wide default. Loading a provider named by the
   * java.nio.channels.spi.AsynchronousChannelProvider property or a service
   * file needs reflection, which Scala Native lacks, so this is always the
   * built-in one.
   */
  def provider(): AsynchronousChannelProvider =
    DefaultAsynchronousChannelProvider
}
