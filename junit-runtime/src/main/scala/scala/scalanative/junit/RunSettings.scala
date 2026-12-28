package scala.scalanative
package junit

// Ported from Scala.js

import sbt.testing._

import java.util.regex.Pattern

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

  private lazy val compiledTestFilters: List[Pattern] =
    testFilter.map(Pattern.compile)

  def decodeName(name: String): String = {
    if (decodeScalaNames)
      Try(scala.reflect.NameTransformer.decode(name)).getOrElse(name)
    else name
  }

  def matchesGlob(className: String, methodName: String): Boolean = {
    if (compiledGlobs.isEmpty) true
    else {
      val plainName = s"${decodeName(className)}.${decodeName(methodName)}"
      compiledGlobs.exists(_.matcher(plainName).matches())
    }
  }

  def hasMethodFilter(selectors: Array[Selector]): Boolean =
    compiledTestFilters.nonEmpty || hasMethodSelectors(selectors)

  def matchesMethodFilter(
      className: String,
      methodName: String,
      selectors: Array[Selector]
  ): Boolean = {
    val decodedMethod = decodeName(methodName)
    val passesCliTests =
      if (compiledTestFilters.isEmpty) true
      else {
        compiledTestFilters.exists { p =>
          p.matcher(methodName).matches() ||
          (decodedMethod != methodName && p.matcher(decodedMethod).matches())
        }
      }
    val passesSelectors =
      if (!hasMethodSelectors(selectors)) true
      else {
        val decodedClass = decodeName(className)
        selectors.exists {
          case sel: TestSelector =>
            val target = sel.testName()
            target == methodName ||
              target == decodedMethod ||
              target == s"$className.$methodName" ||
              target == s"$decodedClass.$decodedMethod"
          case sel: NestedTestSelector =>
            val target = sel.testName()
            (sel.suiteId() == className || sel.suiteId() == decodedClass) &&
              (target == methodName || target == decodedMethod)
          case sel: TestWildcardSelector =>
            val w = sel.testWildcard()
            methodName.contains(w) ||
              decodedMethod.contains(w) ||
              s"$decodedClass.$decodedMethod".contains(w)
          case _: SuiteSelector | _: NestedSuiteSelector =>
            true
          case null | _ =>
            false
        }
      }
    passesCliTests && passesSelectors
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

  private def hasMethodSelectors(selectors: Array[Selector]): Boolean = {
    selectors != null &&
    selectors.nonEmpty &&
    !selectors.exists {
      case _: SuiteSelector | _: NestedSuiteSelector => true
      case null | _                                  => false
    }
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
