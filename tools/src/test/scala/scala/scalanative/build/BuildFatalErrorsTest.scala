package scala.scalanative
package build

import java.nio.file.Path
import java.util.concurrent.ExecutionException

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.duration._
import scala.concurrent.{Await, Future}

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.util.Scope

/** Errors that a `Future` does not capture have to fail the build instead of
 *  leaving it pending.
 */
class BuildFatalErrorsTest extends LinkerSpec {
  import BuildFatalErrorsTest._

  // Logged by the body of a future
  @Test def failsInTask(): Unit = assertFails("Linking (")

  // Logged by a callback of a future
  @Test def failsInCallback(): Unit = assertFails("Discovered ")

  @Test def failsWhenReportingFails(): Unit = {
    val error = new FatalError("reported") {
      override def toString(): String = throw new FatalError("while reporting")
    }
    val result =
      BuildThreads.failOnFatalErrors(global)(Future[Unit](throw error)(_))
    assertSame(error, failureOf(result).getCause())
  }

  private def failureOf(result: Future[_]): Throwable =
    Await.ready(result, 1.minute).value.get.failed.get

  private def assertFails(message: String): Unit =
    link("A", "object A { def main(args: Array[String]): Unit = () }") {
      (linkedConfig, _) =>
        val builds = Seq[(String, (Config, Scope) => Future[Path])](
          "build" -> (Build.build(_)(_, global)),
          "buildCached" -> (Build.buildCached(_)(_, global)),
          "buildCachedAwait" -> { (config, scope) =>
            Future(Build.buildCachedAwait(config)(scope))
          }
        )
        for ((name, build) <- builds) {
          val error = new FatalError(name)
          val config = linkedConfig
            .withModuleName(name)
            .withLogger(
              Logger(
                traceFn = _ => (),
                debugFn = _ => (),
                infoFn = msg => if (msg.startsWith(message)) throw error,
                warnFn = _ => (),
                errorFn = _ => ()
              )
            )
          Scope(scope => failureOf(build(config, scope))) match {
            case failure: ExecutionException =>
              assertSame(name, error, failure.getCause())
              assertTrue(
                failure.getMessage(),
                failure.getMessage().contains(error.toString())
              )
            case failure => throw new AssertionError(name, failure)
          }
        }
    }
}

object BuildFatalErrorsTest {
  private class FatalError(message: String) extends VirtualMachineError(message)
}
