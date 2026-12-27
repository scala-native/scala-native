package scala.tools.partest.scalanative

import java.io.File

import dotty.Properties
import scala.io.Source
import scala.util.Using

import PartestOptions.Selection

/** Selects the tests of the Scala 3 compiler to be executed.
 *
 *  Tests are identified by their path in the `tests` directory of the compiler
 *  repository, e.g. `run/hello.scala` or `run/directory`.
 */
object TestsSelection {
  private val resourcesDir =
    s"/scala/tools/partest/scalanative/${PartestOptions.scalaVersion}"

  /** Tests which cannot succeed, `DenylistedTests.txt` of the tested version */
  val denylisted: Set[String] = {
    val path = s"$resourcesDir/DenylistedTests.txt"
    val content = readResource(path).getOrElse(
      throw new IllegalStateException(s"Missing resource $path")
    )
    val tests = content.linesIterator
      .map(_.takeWhile(_ != '#').trim)
      .filter(_.nonEmpty)
      .toList

    val duplicated = tests.diff(tests.distinct)
    val unknown = tests.filterNot(new File("tests", _).exists())
    if (duplicated.nonEmpty || unknown.nonEmpty)
      throw new IllegalStateException(
        s"""|Invalid denylist $path
            |Duplicated tests: ${duplicated.mkString(", ")}
            |Not existing tests: ${unknown.mkString(", ")}
            |""".stripMargin
      )
    tests.toSet
  }

  /** Expected output of a test on Scala Native, if different than on the JVM
   *
   *  @param name
   *    Name of the test without an extension, e.g. `run/hello`
   */
  def overriddenCheckFile(name: String): Option[String] =
    readResource(s"$resourcesDir/$name.check")

  /** Names of the files and directories defining the tests matching the filter:
   *  the ones to be executed and the ignored ones, e.g. denylisted
   *
   *  @param directory
   *    Directory of the tests, e.g. `tests/run`
   */
  def testsIn(directory: String): (List[String], List[String]) = {
    val kind = directory.stripPrefix("tests/")
    val filters = Properties.testsFilter

    val files = new File(directory).listFiles()
    if (files == null)
      throw new IllegalArgumentException(s"Not a directory: $directory")

    files.toList
      .filter { file =>
        file.isDirectory() ||
        file.getName().endsWith(".scala") || file.getName().endsWith(".java")
      }
      .map(_.getName())
      .filter { name =>
        filters.isEmpty || filters.exists(s"$directory/$name".contains(_))
      }
      .sorted
      .partition { name =>
        def isDenylisted = denylisted.contains(s"$kind/$name")
        PartestOptions.selection match {
          case Selection.Allowlisted => !isDenylisted
          case Selection.Denylisted  => isDenylisted
          case Selection.All         => true
        }
      }
  }

  private def readResource(path: String): Option[String] =
    Option(getClass().getResourceAsStream(path))
      .map(Using.resource(_)(Source.fromInputStream(_, "UTF-8").mkString))
}
