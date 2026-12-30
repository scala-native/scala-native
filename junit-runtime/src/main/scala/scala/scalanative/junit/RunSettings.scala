package scala.scalanative
package junit

// Ported from Scala.js

import sbt.testing._

import java.util.regex.{Pattern, PatternSyntaxException}

import scala.util.Try

import RunSettings._

private[junit] final class RunSettings(
    val color: Boolean,
    decodeScalaNames: Boolean,
    val verbosity: Verbosity,
    val logAssert: Boolean,
    val logExceptionClass: Boolean,
    val globPatterns: List[String],
    val testFilter: List[String]
) {
  def this(
      color: Boolean,
      decodeScalaNames: Boolean,
      verbosity: Verbosity,
      logAssert: Boolean,
      logExceptionClass: Boolean
  ) = this(
    color = color,
    decodeScalaNames = decodeScalaNames,
    verbosity = verbosity,
    logAssert = logAssert,
    logExceptionClass = logExceptionClass,
    globPatterns = Nil,
    testFilter = Nil
  )

  private lazy val compiledGlobs: List[Pattern] =
    globPatterns.map(compileGlobPattern)

  // Not lazy, so that an invalid regex is rejected when the runner is created
  private val compiledTestFilters: List[Pattern] =
    testFilter.map(compileTestFilter)

  def decodeName(name: String): String =
    if (decodeScalaNames) decode(name) else name

  def matchesGlob(className: String): Boolean =
    matchesGlobs(decodeName(className))

  def matchesGlob(className: String, methodName: String): Boolean =
    matchesGlobs(s"${decodeName(className)}.${decodeName(methodName)}")

  private def matchesGlobs(plainName: String): Boolean =
    compiledGlobs.isEmpty ||
      compiledGlobs.exists(_.matcher(plainName).matches())

  /* None if no test is filtered out. Like on JVM, a test is selected if it
   * matches either --tests= or one of the selectors.
   */
  def methodFilter(
      className: String,
      methodNames: List[String],
      selectors: Array[Selector]
  ): Option[String => Boolean] = {
    val hasSelectors = hasMethodSelectors(className, selectors)
    if (!hasSelectors && compiledTestFilters.isEmpty) None
    else if (!hasSelectors) Some(matchesTestFilters(_))
    else {
      val matchesSelectors =
        selectorFilter(className, methodNames, selectors.toList)
      Some(name => matchesTestFilters(name) || matchesSelectors(name))
    }
  }

  private def matchesTestFilters(methodName: String): Boolean = {
    val names = List(methodName, decodeName(methodName)).distinct
    compiledTestFilters.exists(p => names.exists(p.matcher(_).matches()))
  }
}

object RunSettings {
  sealed abstract class Verbosity(val ordinal: Int)
  object Verbosity {
    case object Terse extends Verbosity(0)
    case object RunFinished extends Verbosity(1)
    case object Started extends Verbosity(2)
    case object TestFinished extends Verbosity(3)

    def ofOrdinal(v: Int): Verbosity = v match {
      case 0 => Terse
      case 1 => RunFinished
      case 2 => Started
      case 3 => TestFinished
      case n => throw new IllegalArgumentException(s"--verbosity=$n")
    }
  }

  private def decode(name: String): String =
    Try(scala.reflect.NameTransformer.decode(name)).getOrElse(name)

  private def encodedAndDecoded(name: String): List[String] =
    List(name, decode(name)).distinct

  private def qualifiedNames(
      suites: List[String],
      methodName: String
  ): List[String] =
    for {
      suite <- suites
      method <- encodedAndDecoded(methodName)
    } yield s"$suite.$method"

  private def hasMethodSelectors(
      className: String,
      selectors: Array[Selector]
  ): Boolean = {
    selectors != null &&
    selectors.nonEmpty &&
    !selectors.exists {
      case _: SuiteSelector | _: NestedSuiteSelector => true
      // Reporter names class level failures, like in @BeforeClass, this way
      case sel: TestSelector =>
        encodedAndDecoded(className).contains(sel.testName())
      case _ => false
    }
  }

  /* Accept each name encoded and decoded, whether -s is set or not. With -s
   * Reporter puts the encoded class name before the decoded method name, and a
   * rerun can have other options than the run that reported the name. The name
   * in the selector itself is not decoded, because op$plus and op$u002B are two
   * methods, but both decode to op+.
   */
  private def selectorFilter(
      className: String,
      methodNames: List[String],
      selectors: List[Selector]
  ): String => Boolean = {
    val suites = encodedAndDecoded(className)
    val testNames = selectors.collect { case s: TestSelector => s.testName() }
    // The dots in a reported name, like pkg.Sample.alpha, are no wildcards
    val reportedNames = methodNames.flatMap(qualifiedNames(suites, _)).toSet
    val regexes = compileSelectorRegexes(testNames.filterNot(reportedNames))
    val exactNames = testNames.toSet ++ selectors.collect {
      case s: NestedTestSelector if suites.contains(s.suiteId()) => s.testName()
    }
    val wildcards = selectors.collect {
      case s: TestWildcardSelector => s.testWildcard()
    }

    methodName =>
      encodedAndDecoded(methodName).exists(exactNames) ||
        qualifiedNames(suites, methodName).exists(exactNames) ||
        regexes.exists(_.matcher(methodName).matches()) ||
        wildcards.exists(includedInTestName(suites, methodName, _))
  }

  /* The wildcard can start in the class name, like in Sample.al, but it has to
   * reach the method name. Otherwise it would select each test of the class.
   */
  private def includedInTestName(
      suites: List[String],
      methodName: String,
      wildcard: String
  ): Boolean =
    suites.exists { suite =>
      val methodStart = suite.length + 1
      qualifiedNames(List(suite), methodName).exists { name =>
        val start = name.lastIndexOf(wildcard)
        start >= 0 && start + wildcard.length > methodStart
      }
    }

  /* JUnit on JVM takes the name in a TestSelector as a regex for the encoded
   * method name. Names like op+* are no valid regex and only match literally.
   */
  private def compileSelectorRegexes(names: List[String]): List[Pattern] =
    names.flatMap { name =>
      try List(Pattern.compile(name))
      catch { case _: PatternSyntaxException => Nil }
    }

  private def compileTestFilter(regex: String): Pattern =
    try Pattern.compile(regex)
    catch {
      case e: PatternSyntaxException =>
        throw new IllegalArgumentException(
          s"--tests=$regex: ${e.getMessage}",
          e
        )
    }

  private def compileGlobPattern(glob: String): Pattern = {
    val parts = glob.split("\\*", -1)
    val sb = new java.lang.StringBuilder()
    var i = 0
    while (i < parts.length) {
      if (i != 0) sb.append(".*")
      if (parts(i).nonEmpty) {
        sb.append(Pattern.quote(parts(i).replaceAll("\n", "\\\\n")))
      }
      i += 1
    }
    Pattern.compile(sb.toString())
  }
}
