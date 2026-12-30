package scala.scalanative
package junit

// Ported from Scala.js

import sbt.testing._

import scala.collection.mutable.ListBuffer

final class JUnitFramework extends Framework {

  override def name(): String = "Scala Native JUnit test framework"

  private object JUnitFingerprint extends AnnotatedFingerprint {
    override def annotationName(): String = "org.junit.Test"

    override def isModule(): Boolean = false
  }

  def fingerprints(): Array[Fingerprint] = {
    Array(JUnitFingerprint)
  }

  def runner(
      args: Array[String],
      remoteArgs: Array[String],
      testClassLoader: ClassLoader
  ): Runner = {
    new JUnitRunner(args, remoteArgs, parseRunSettings(args))
  }

  def slaveRunner(
      args: Array[String],
      remoteArgs: Array[String],
      testClassLoader: ClassLoader,
      send: String => Unit
  ): Runner = {
    new JUnitRunner(args, remoteArgs, parseRunSettings(args))
  }

  private def parseRunSettings(args: Array[String]): RunSettings = {
    var noColor = false
    var decodeScalaNames = false
    var logAssert = true
    var logExceptionClass = true
    var verbosity: RunSettings.Verbosity = RunSettings.Verbosity.Terse
    val globPatterns = ListBuffer.empty[String]
    var testFilter = ""

    def unsupported(name: String) =
      throw new UnsupportedOperationException(name)

    for (str <- args) {
      str match {
        case "-v" => verbosity = RunSettings.Verbosity.Started
        case "+v" => verbosity = RunSettings.Verbosity.Terse
        case s if s.startsWith("--verbosity=") =>
          val n = s.stripPrefix("--verbosity=").toInt
          verbosity = RunSettings.Verbosity.ofOrdinal(n)
        case "-n" => noColor = true
        case "-s" => decodeScalaNames = true
        case "-a" => logAssert = true
        case "-c" => logExceptionClass = false
        case "-q" => unsupported("-q")

        case s if s.startsWith("--summary=") =>
          unsupported("--summary=")
        case s if s.startsWith("--tests=") =>
          testFilter = s.stripPrefix("--tests=")
        case s if s.startsWith("--ignore-runners=") =>
          unsupported("--ignore-runners")
        case s if s.startsWith("--run-listener=") =>
          unsupported("--run-listener")
        case s if s.startsWith("--include-categories=") =>
          unsupported("--include-categories")
        case s if s.startsWith("--exclude-categories=") =>
          unsupported("--exclude-categories")
        case s if s.startsWith("-D") && s.contains("=") =>
          unsupported("-Dkey=value")
        case s if !s.startsWith("-") && !s.startsWith("+") =>
          globPatterns += s
        case _ => ()
      }
    }
    for (s <- args) {
      s match {
        case "+q" => unsupported("+q")
        case "+n" => noColor = false
        case "+s" => decodeScalaNames = false
        case "+a" => logAssert = false
        case "+c" => logExceptionClass = true
        case _    => ()
      }
    }
    // Keep empty patterns: "," selects no test, but no pattern at all is no filter
    val parsedTestFilter =
      if (testFilter.isEmpty) Nil else testFilter.split(",", -1).toList
    new RunSettings(
      color = !noColor,
      decodeScalaNames = decodeScalaNames,
      verbosity = verbosity,
      logAssert = logAssert,
      logExceptionClass = logExceptionClass,
      globPatterns = globPatterns.toList,
      testFilter = parsedTestFilter
    )
  }
}
