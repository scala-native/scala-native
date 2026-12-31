package scala.tools.partest.scalanative

import java.util.concurrent.atomic.AtomicInteger

import dotty.Properties
import dotty.tools.vulpix._

import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.{AfterClass, BeforeClass, Test}

/** Executes the tests of the Scala 3 compiler with Scala Native, based on the
 *  `CompilationTests` and `BootstrappedOnlyCompilationTests` of the compiler.
 *
 *  Skips the tests which only check features independent from the backend, e.g.
 *  rewrites, pickling or initialization checker, the ones using the compiler at
 *  runtime: staging and TASTy inspector, and the legacy encoding of lazy vals,
 *  not supported by Scala Native.
 */
class CompilationTests {
  import CompilationTests.{given, _}
  import NativeTesting.CompilationTest

  @Test def pos(): Unit =
    check("tests/pos", options)(_.checkCompile())

  @Test def posMacros(): Unit =
    check("tests/pos-macros", options.and("-Xcheck-macros"))(_.checkCompile())

  @Test def posDeepSubtype(): Unit =
    check("tests/pos-deep-subtype", allowDeepSubtypes)(_.checkCompile())

  @Test def posCaptures(): Unit =
    check(
      "tests/pos-custom-args/captures",
      options.and(captureCheckingOptions: _*)
    )(_.checkCompile())

  @Test def posExplicitNulls(): Unit =
    check("tests/explicit-nulls/pos", options.and("-Yexplicit-nulls"))(
      _.checkCompile()
    )

  @Test def neg(): Unit =
    check("tests/neg", options)(_.checkExpectedErrors())

  @Test def negMacros(): Unit =
    check("tests/neg-macros", options.and("-Xcheck-macros"))(
      _.checkExpectedErrors()
    )

  @Test def run(): Unit =
    checkRuns("tests/run", options)

  @Test def runDeepSubtype(): Unit =
    checkRuns("tests/run-deep-subtype", allowDeepSubtypes)

  @Test def runCaptures(): Unit =
    checkRuns(
      "tests/run-custom-args/captures",
      allowDeepSubtypes
        .and(captureCheckingOptions: _*)
        .and("-source", "3.8")
    )

  @Test def runExplicitNulls(): Unit =
    checkRuns("tests/explicit-nulls/run", options.and("-Yexplicit-nulls"))

  @Test def runBootstrapped(): Unit =
    checkRuns("tests/run-bootstrapped", options)

  @Test def runMacros(): Unit =
    checkRuns("tests/run-macros", options.and("-Xcheck-macros"))

  private def checkRuns(directory: String, flags: TestFlags): Unit =
    check(directory, flags)(_.checkRuns())

  private def check(directory: String, flags: TestFlags)(
      runTests: CompilationTest => Unit
  ): Unit = {
    val (tests, ignored) = TestsSelection.testsIn(directory)
    assumeTrue(s"No tests selected in $directory", tests.nonEmpty)
    anyTestSelected = true

    val group = directory.stripPrefix("tests/")
    println(s"Testing $group, ${tests.size} tests")
    val start = System.nanoTime()
    val progress = NativeTesting.startGroup(tests.size)
    val failedBefore = summaryReporting.failedCount
    // Outputs of `test.scala` and a directory `test` would be written to the same
    // location, use a different group of outputs for each of them
    val (directories, files) =
      tests.partition(new java.io.File(directory, _).isDirectory())
    val failures =
      for {
        (tests, group) <- List(files -> group, directories -> s"$group-dirs")
        if tests.nonEmpty
        failure <- {
          given TestGroup = TestGroup(group)
          try {
            runTests(
              NativeTesting
                .compileFilesInDir(directory, flags, FileFilter.include(tests))
            )
            None
          } catch { case ex: AssertionError => Some(ex.getMessage()) }
        }
      } yield failure
    val failed = summaryReporting.failedCount - failedBefore
    val skipped = progress.skipped.size()
    val seconds = (System.nanoTime() - start) / 1000000000L
    println(
      s"Finished $group: ${tests.size - failed - skipped} passed, $failed failed, " +
        s"$skipped skipped, ${ignored.size} ignored [${seconds / 60}m ${seconds % 60}s]"
    )
    if (failures.nonEmpty) fail(failures.mkString("\n"))
  }
}

object CompilationTests {
  private object NativeTesting extends NativeParallelTesting

  @volatile private var anyTestSelected = false

  /** Vulpix does not expose the number of failed tests */
  private class CountingReport extends SummaryReporting {
    private val underlying = new SummaryReport
    private val failed = new AtomicInteger()
    def failedCount: Int = failed.get()

    override def addFailedTest(msg: FailedTestInfo): Unit = {
      failed.incrementAndGet()
      underlying.addFailedTest(msg)
    }
    export underlying.{addFailedTest => _, *}
  }

  private given summaryReporting: CountingReport = new CountingReport

  private lazy val options: TestFlags =
    TestConfiguration.defaultOptions
      .withClasspath(
        PartestOptions.nativeClasspath.mkString(java.io.File.pathSeparator)
      )
      .and(s"-Xplugin:${PartestOptions.compilerPlugin}")

  private lazy val allowDeepSubtypes = options.without("-Yno-deep-subtypes")

  private lazy val captureCheckingOptions: Seq[String] =
    Seq(
      "-language:experimental.captureChecking",
      "-language:experimental.separationChecking"
    )

  @BeforeClass def showOptions(): Unit = println(PartestOptions.show)

  @AfterClass def showSummary(): Unit = {
    summaryReporting.echoSummary()
    // Groups without matching tests are skipped, don't let a mistyped filter pass
    val filters = Properties.testsFilter
    if (filters.nonEmpty && !anyTestSelected)
      fail(s"No tests match the filter: ${filters.mkString(", ")}")
  }
}
