package scala.scalanative.build

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.{ExecutionException, Executors}

import scala.concurrent.{ExecutionContext, Future, Promise}

/** Threads of the build. The optimizer recurses as deep as the call graph of
 *  the program, deeper than the default stack of a JVM thread allows.
 */
private[scalanative] object BuildThreads {
  final val StackSize = 32L * 1024 * 1024

  private val count = new AtomicInteger()

  def newThread(task: Runnable): Thread =
    new Thread(
      null,
      task,
      "scala-native-build-" + count.incrementAndGet(),
      StackSize
    )

  /** For callers without a context of their own, e.g. the tests */
  lazy val executionContext: ExecutionContext =
    ExecutionContext.fromExecutorService(
      Executors.newFixedThreadPool(
        Runtime.getRuntime().availableProcessors(),
        (task: Runnable) => {
          val thread = newThread(task)
          thread.setDaemon(true)
          thread
        }
      )
    )

  /** Fails the result of `body` also on errors that futures do not capture but
   *  leave pending, e.g. `OutOfMemoryError`. They are still thrown to `ec`.
   *  Tasks running meanwhile are not awaited, those not yet started are
   *  skipped.
   */
  def failOnFatalErrors[T](
      ec: ExecutionContext
  )(body: ExecutionContext => Future[T]): Future[T] = {
    val promise = Promise[T]()
    @volatile var fatal: Throwable = null

    def report(): Unit =
      try
        promise.tryFailure(
          // Not an error itself, the promise would hide it in another exception
          new ExecutionException(s"Build failed with $fatal", fatal)
        )
      // E.g. out of memory again
      catch { case _: Throwable => promise.tryFailure(fatal) }

    val guarded = new ExecutionContext {
      override def execute(task: Runnable): Unit = ec.execute { () =>
        try if (fatal == null) task.run()
        catch {
          case ex: Throwable =>
            if (fatal == null) fatal = ex
            throw ex
        } finally if (fatal != null && !promise.isCompleted) report()
      }
      override def reportFailure(cause: Throwable): Unit =
        ec.reportFailure(cause)
    }
    promise.completeWith(body(guarded)).future
  }

  object Implicits {
    implicit def global: ExecutionContext = executionContext
  }
}
