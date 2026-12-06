package java.nio.channels

import java.nio.channels.spi.AsynchronousChannelProvider
import java.util.Objects
import java.util.concurrent.{
  ExecutorService, Executors, SynchronousQueue, ThreadFactory,
  ThreadPoolExecutor, TimeUnit
}

import scala.scalanative.meta.LinktimeInfo.isWindows

/* The system-wide default provider. Socket channels need the POSIX net core;
 * on Windows they throw before reaching it, as a link-time branch.
 */
private[channels] object DefaultAsynchronousChannelProvider
    extends AsynchronousChannelProvider {

  private def unsupportedOnWindows() =
    new UnsupportedOperationException(
      "Asynchronous socket channels are not yet supported on Windows"
    )

  private def cores: Int = Runtime.getRuntime().availableProcessors()

  def openAsynchronousChannelGroup(
      nThreads: Int,
      threadFactory: ThreadFactory
  ): AsynchronousChannelGroup = {
    if (nThreads <= 0)
      throw new IllegalArgumentException("'nThreads' must be > 0")
    Objects.requireNonNull(threadFactory, "threadFactory")
    if (isWindows) throw unsupportedOnWindows()
    new AsynchronousChannelGroupImpl(
      this,
      Executors.newFixedThreadPool(nThreads, threadFactory),
      nThreads,
      ownsExecutor = true
    )
  }

  def openAsynchronousChannelGroup(
      executor: ExecutorService,
      initialSize: Int
  ): AsynchronousChannelGroup = {
    Objects.requireNonNull(executor, "executor")
    if (isWindows) throw unsupportedOnWindows()
    new AsynchronousChannelGroupImpl(
      this,
      executor,
      drainersFor(initialSize),
      ownsExecutor = true
    )
  }

  /* An executor that creates threads as needed still gets a bounded number
   * of drainers, so a burst of completions does not start a thread each.
   */
  private def drainersFor(initialSize: Int): Int =
    Math.max(initialSize, 2 * cores)

  def openAsynchronousServerSocketChannel(
      group: AsynchronousChannelGroup
  ): AsynchronousServerSocketChannel =
    if (isWindows) throw unsupportedOnWindows()
    else AsynchronousServerSocketChannelImpl.open(this, groupOf(group))

  def openAsynchronousSocketChannel(
      group: AsynchronousChannelGroup
  ): AsynchronousSocketChannel =
    if (isWindows) throw unsupportedOnWindows()
    else AsynchronousSocketChannelImpl.open(this, groupOf(group))

  private def groupOf(
      group: AsynchronousChannelGroup
  ): AsynchronousChannelGroupImpl = group match {
    case null                                                    => defaultGroup
    case g: AsynchronousChannelGroupImpl if g.provider() eq this =>
      if (g.isShutdown()) throw new ShutdownChannelGroupException()
      g
    case _ => throw new IllegalChannelGroupException()
  }

  /* The default thread pool: daemon threads created as needed. The
   * java.nio.channels.DefaultThreadPool.threadFactory property names a class
   * to instantiate reflectively, which Scala Native cannot do; it is ignored.
   */
  lazy val defaultExecutor: ExecutorService =
    new ThreadPoolExecutor(
      0,
      Integer.MAX_VALUE,
      60L,
      TimeUnit.SECONDS,
      new SynchronousQueue[Runnable](),
      AsynchronousChannelGroupImpl.daemonThreads("async-channel-pool")
    )

  private lazy val defaultGroup: AsynchronousChannelGroupImpl = {
    val initialSize = System.getProperty(
      "java.nio.channels.DefaultThreadPool.initialSize"
    ) match {
      case null => -1
      case s    => Integer.parseInt(s.trim()) // unspecified error if invalid
    }
    new AsynchronousChannelGroupImpl(
      this,
      defaultExecutor,
      drainersFor(initialSize),
      ownsExecutor = false
    )
  }
}
