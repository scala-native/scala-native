package scala.tools.partest.scalanative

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
    val tests = TestsSelection.testsIn(directory)
    assumeTrue(s"No tests selected in $directory", tests.nonEmpty)

    val group = directory.stripPrefix("tests/")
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
          println(s"Testing $group, ${tests.size} tests")
          try {
            runTests(
              NativeTesting
                .compileFilesInDir(directory, flags, FileFilter.include(tests))
            )
            None
          } catch { case ex: AssertionError => Some(ex.getMessage()) }
        }
      } yield failure
    if (failures.nonEmpty) fail(failures.mkString("\n"))
  }
}

object CompilationTests {
  private object NativeTesting extends NativeParallelTesting

  private given summaryReporting: SummaryReporting = new SummaryReport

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

  @AfterClass def showSummary(): Unit = summaryReporting.echoSummary()
}
