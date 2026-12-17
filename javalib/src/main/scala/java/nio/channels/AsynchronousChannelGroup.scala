package java.nio.channels

import java.nio.channels.spi.AsynchronousChannelProvider
import java.util.concurrent.{ExecutorService, ThreadFactory, TimeUnit}

/** @since JDK 1.7 */
abstract class AsynchronousChannelGroup protected (
    _provider: AsynchronousChannelProvider
) {
  final def provider(): AsynchronousChannelProvider = _provider

  def isShutdown(): Boolean

  def isTerminated(): Boolean

  def shutdown(): Unit

  def shutdownNow(): Unit

  def awaitTermination(timeout: Long, unit: TimeUnit): Boolean
}

object AsynchronousChannelGroup {
  def withFixedThreadPool(
      nThreads: Int,
      threadFactory: ThreadFactory
  ): AsynchronousChannelGroup =
    AsynchronousChannelProvider
      .provider()
      .openAsynchronousChannelGroup(nThreads, threadFactory)

  def withCachedThreadPool(
      executor: ExecutorService,
      initialSize: Int
  ): AsynchronousChannelGroup =
    AsynchronousChannelProvider
      .provider()
      .openAsynchronousChannelGroup(executor, initialSize)

  def withThreadPool(executor: ExecutorService): AsynchronousChannelGroup =
    AsynchronousChannelProvider
      .provider()
      .openAsynchronousChannelGroup(executor, 0)
}
