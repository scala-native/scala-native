package scala.tools.partest.scalanative

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}

import dotty.tools.ToolArgs
import dotty.tools.vulpix.{FileDiff, ParallelTesting, Status, SummaryReporting}

/** Integrates Scala Native with Vulpix, the tests framework of the Scala 3
 *  compiler. Tests are compiled using the Scala Native compiler plugin and
 *  linked to a native program instead of being executed on the JVM.
 *
 *  Vulpix is compiled from the sources matching the tested Scala version.
 */
trait NativeParallelTesting extends ParallelTesting {
  override def runMain(classPath: String, toolArgs: ToolArgs)(implicit
      summaryReport: SummaryReporting
  ): Status = {
    // Output directory of the test comes first, it's followed by the JVM libraries
    val classesDir = Paths.get(classPath.takeWhile(_ != File.pathSeparatorChar))
    // out/<group>/<directory>/<test>, group might contain multiple directories,
    // e.g. out/explicit-nulls/run/run/flow
    val name = {
      val output = Paths
        .get("out")
        .toAbsolutePath()
        .relativize(classesDir.toAbsolutePath())
      s"${output.getParent().getParent()}/${output.getFileName()}"
        .replace(File.separatorChar, '/')
    }

    Files.deleteIfExists(failureLog(name)) // left by the previous execution

    def failure(reason: String, output: String) = {
      logFailure(name, reason, output)
      Status.Failure(s"$reason\n$output")
    }

    NativeRunner.run(classesDir) match {
      case NativeRunner.Result.Failure(reason, output) =>
        failure(reason, output)
      case NativeRunner.Result.Timeout(output) =>
        logFailure(name, "timeout", output)
        Status.Timeout
      case NativeRunner.Result.Success(output) =>
        TestsSelection.overriddenCheckFile(name) match {
          case None           => Status.Success(output)
          case Some(expected) =>
            if (FileDiff.matches(
                  output.linesIterator.toList,
                  expected.linesIterator.toList
                ))
              // Vulpix would compare the output with the original check file
              Status.Success(
                upstreamCheckFile(name).getOrElse(output)
              )
            else
              failure(
                "output different than in the Scala Native check file",
                s"Expected:\n$expected\nActual:\n$output"
              )
        }
    }
  }

  private def upstreamCheckFile(name: String): Option[String] =
    Seq("jvm.check", "check")
      // `run-dirs/test` are the outputs of a directory `tests/run/test`
      .map(ext => Paths.get("tests", s"${name.replace("-dirs/", "/")}.$ext"))
      .find(Files.exists(_))
      .map(Files.readString(_))

  private def failureLog(name: String): Path =
    NativeParallelTesting.failuresDir.resolve(s"$name.log")

  /** Vulpix writes everything to a single file, keep the failures separately */
  private def logFailure(name: String, reason: String, output: String): Unit = {
    val file = failureLog(name)
    Files.createDirectories(file.getParent())
    Files.write(file, s"$reason\n$output".getBytes(StandardCharsets.UTF_8))
  }
}

object NativeParallelTesting {
  val failuresDir: Path = PartestOptions.workDir.resolve("failures")
}
