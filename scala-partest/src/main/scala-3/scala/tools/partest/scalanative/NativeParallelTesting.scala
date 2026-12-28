package scala.tools.partest.scalanative

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import java.util.Set as JSet
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

import dotty.Properties
import dotty.tools.vulpix.{FileDiff, ParallelTesting, Status, SummaryReporting}
import dotty.tools.{ToolArgs, ToolName, platformAndToolArgsFor}
import scala.concurrent.duration.FiniteDuration
import scala.util.Properties.{isJavaAtLeast, javaSpecVersion}

import NativeRunner.Execution

/** Integrates Scala Native with Vulpix, the tests framework of the Scala 3
 *  compiler. Tests are compiled using the Scala Native compiler plugin and
 *  linked to a native program instead of being executed on the JVM.
 *
 *  Vulpix is compiled from the sources matching the tested Scala version.
 */
trait NativeParallelTesting extends ParallelTesting {
  import NativeParallelTesting._

  // Groups of tests are executed one after another
  @volatile private var group = new Group(0)

  /** Tracks the progress of the next tests, until the next group is started */
  def startGroup(size: Int): Group = {
    group = new Group(size)
    group
  }

  /** Vulpix does not report the tests it skips */
  override protected def shouldSkipTestSource(
      testSource: TestSource
  ): Boolean = {
    val skip =
      super.shouldSkipTestSource(testSource) || requiresOtherJvm(testSource)
    if (skip) group.skipped.add(testSource.title)
    skip
  }

  // `// test: -jvm 21+`, checked by Vulpix too late to be noticed here
  private def requiresOtherJvm(testSource: TestSource): Boolean = {
    val files = testSource.sourceFiles.toList.map(_.toPath())
    val (_, toolArgs) = platformAndToolArgsFor(files)
    toolArgs.get(ToolName.Test).exists {
      case List("-jvm", s"$version+") => !isJavaAtLeast(version)
      case List("-jvm", version)      => javaSpecVersion != version
      case _                          => false // rejected by Vulpix
    }
  }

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

    val Execution(result, times) = NativeRunner.run(classesDir)
    def report(failure: Option[String]) =
      printLine(group.testResult(testName(name), failure, times))

    def failure(reason: String, output: String) = {
      report(Some(reason))
      logFailure(name, reason, output)
      Status.Failure(s"$reason\n$output")
    }

    result match {
      case NativeRunner.Result.Failure(reason, output) =>
        failure(reason, output)
      case NativeRunner.Result.Timeout(output) =>
        report(Some("timeout"))
        logFailure(name, "timeout", output)
        Status.Timeout
      case NativeRunner.Result.Success(output) =>
        TestsSelection.overriddenCheckFile(name) match {
          case None =>
            // Failed by Vulpix, which shows the differences
            val isExpected =
              upstreamCheckFile(name).forall(sameLines(output, _))
            report(Option.unless(isExpected)("output differs"))
            Status.Success(output)
          case Some(expected) =>
            if (sameLines(output, expected)) {
              report(None)
              // Vulpix would compare the output with the original check file
              Status.Success(
                upstreamCheckFile(name).getOrElse(output)
              )
            } else
              failure(
                "output different than in the Scala Native check file",
                s"Expected:\n$expected\nActual:\n$output"
              )
        }
    }
  }

  private def sameLines(actual: String, expected: String): Boolean =
    FileDiff.matches(actual.linesIterator.toList, expected.linesIterator.toList)

  /** Name used by the denylist and the filters, e.g. `run/hello.scala` */
  private def testName(name: String): String =
    if (name.contains("-dirs/")) name.replace("-dirs/", "/")
    else
      Seq("scala", "java")
        .map(ext => s"$name.$ext")
        .find(file => Files.exists(Paths.get("tests", file)))
        .getOrElse(name)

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

  /** Progress of the tests from a single directory */
  class Group(size: Int) {
    val skipped: JSet[String] = ConcurrentHashMap.newKeySet[String]()
    private val executed = new AtomicInteger()

    /** Describes the result of a linked and executed test */
    def testResult(
        name: String,
        failure: Option[String],
        times: Option[(FiniteDuration, FiniteDuration)]
    ): String = {
      val status = if (failure.isEmpty) "ok" else "!!"
      val progress = s"${executed.incrementAndGet()}/${size - skipped.size()}"
      val details = failure.toList ++ times.toList.flatMap { (link, run) =>
        List(s"link ${seconds(link)}", s"run ${seconds(run)}")
      }
      s"$status $progress - $name [${details.mkString(", ")}]"
    }
  }

  // Outside of the CI Vulpix shows a progress bar in the current line
  private def printLine(line: String): Unit =
    println(if (Properties.isRunByCI) line else s"\r${line.padTo(80, ' ')}")

  private def seconds(duration: FiniteDuration): String =
    f"${duration.toMillis / 1000.0}%.1fs"
}
