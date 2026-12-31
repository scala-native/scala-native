package scala.scalanative
package build

import java.io.File
import java.nio.file.{Files, Path, Paths}
import java.util.concurrent.ExecutionException

import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.buildinfo.ScalaNativeBuildInfo
import scala.scalanative.util.Scope

/** Errors that a `Future` does not capture have to fail the build instead of
 *  leaving it pending.
 */
class BuildFatalErrorsTest {
  import BuildFatalErrorsTest._

  // Logged by the body of a future
  @Test def failsInTask(): Unit = assertFails("Linking (")

  // Logged by a callback of a future
  @Test def failsInCallback(): Unit = assertFails("Discovered ")

  @Test def failsWhenReportingFails(): Unit = {
    val error = new FatalError("reported") {
      override def toString(): String = throw new FatalError("while reporting")
    }
    val result = BuildThreads.failOnFatalErrors(ExecutionContext.global) {
      implicit ec => Future[Unit](throw error)
    }
    assertSame(error, failureOf(result).getCause())
  }

  private def failureOf(result: Future[_]): Throwable =
    Await.ready(result, 1.minute).value.get.failed.get

  private def assertFails(message: String): Unit = withClassPath { classPath =>
    for {
      (contextName, ec) <- Seq(
        "global" -> ExecutionContext.global,
        "build threads" -> BuildThreads.executionContext
      )
      (buildName, build) <- Seq[(String, Build)](
        "build" -> (Build.build(_)(_, _)),
        "buildCached" -> (Build.buildCached(_)(_, _)),
        "buildCachedAwait" -> { (config, scope, ec) =>
          Future(Build.buildCachedAwait(config)(scope))(ec)
        }
      )
    } {
      val clue = s"$buildName on $contextName"
      val error = new FatalError(clue)
      val config = Config.empty
        .withBaseDir(classPath.last.resolveSibling(clue))
        .withModuleName("fatal-errors")
        .withClassPath(classPath)
        .withMainClass(Some("A"))
        .withCompilerConfig(
          _.withClang(Discover.clang())
            .withClangPP(Discover.clangpp())
        )
        .withLogger(
          Logger(
            traceFn = _ => (),
            debugFn = _ => (),
            infoFn = msg => if (msg.startsWith(message)) throw error,
            warnFn = _ => (),
            errorFn = _ => ()
          )
        )
      Scope(scope => failureOf(build(config, scope, ec))) match {
        case failure: ExecutionException =>
          assertSame(clue, error, failure.getCause())
          assertTrue(
            failure.getMessage(),
            failure.getMessage().contains(error.toString())
          )
        case failure => throw new AssertionError(clue, failure)
      }
    }
  }

  private def withClassPath(body: Seq[Path] => Unit): Unit = {
    val outDir = Files.createTempDirectory("native-test-out")
    try {
      val classesDir = Files.createDirectory(outDir.resolve("classes"))
      NIRCompiler
        .getCompiler(classesDir)
        .compile("object A { def main(args: Array[String]): Unit = () }")
      val libraries = ScalaNativeBuildInfo.nativeRuntimeClasspath
        .split(File.pathSeparator)
        .map(Paths.get(_))
      body(libraries.toSeq :+ classesDir)
    } finally IO.deleteRecursive(outDir)
  }
}

object BuildFatalErrorsTest {
  private type Build = (Config, Scope, ExecutionContext) => Future[Path]

  private class FatalError(message: String) extends VirtualMachineError(message)
}
