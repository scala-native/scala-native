package scala.scalanative.build

import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

import scala.concurrent.ExecutionContext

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

  object Implicits {
    implicit def global: ExecutionContext = executionContext
  }
}
