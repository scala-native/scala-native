package scala.scalanative
package build

import java.util.regex.Pattern

/** Finds the native library sources that the C preprocessor reduces to nothing,
 *  so that they need not be compiled.
 *
 *  Native libraries ship the sources of every platform, garbage collector and
 *  optional binding, each wrapped in a guard such as
 *  `#if defined(SCALANATIVE_GC_IMMIX)` or `#if defined(_WIN32)`. A source whose
 *  guard is false still costs a compiler process and adds an empty object to
 *  the link.
 *
 *  A source is skipped only when all of its content is in `#if`, `#ifdef` or
 *  `#ifndef` groups without `#elif` or `#else` whose conditions are false given
 *  only the macros whose state is known before the first line of the source
 *  (skipped groups define none):
 *    - the Scala Native macros, named `SCALANATIVE_*` or `__SCALANATIVE_*`,
 *      which only the command line defines;
 *    - the Windows macros `_WIN32`, `_WIN64` and `WIN32` when the target is not
 *      Windows.
 *  Any other part of a condition, such as another macro or a comparison, is
 *  assumed to be true.
 */
private[build] object SourceGuard {

  /** Whether `source` is empty after preprocessing, given the macros that
   *  `isDefined` knows to be defined (`Some(true)`) or not (`Some(false)`).
   */
  def isEmpty(source: String, isDefined: String => Option[Boolean]): Boolean = {
    val lines = significantLines(source)
    var start = 0
    var empty = lines.nonEmpty
    while (empty && start < lines.size) {
      val skipped = openingCondition(lines(start))
        .exists(evaluate(_, isDefined).contains(false))
      groupEnd(lines, start).filter(_ => skipped) match {
        case Some(end) => start = end + 1
        case None      => empty = false
      }
    }
    empty
  }

  /** The state of the macros at the first line of a source compiled with
   *  `options`, see [[SourceGuard]].
   */
  def macroStates(
      options: Seq[String],
      targetsWindows: Boolean
  ): String => Option[Boolean] = {
    // Options that can define macros in ways not followed here
    val opaque = options.exists { option =>
      opaqueOptionPrefixes.exists(option.startsWith(_)) ||
      option == "-Xpreprocessor" || option == "-Xclang"
    }
    def macroNames(flag: String): Set[String] =
      options
        .zip(options.drop(1) :+ "")
        .collect {
          case (`flag`, next)                         => next
          case (option, _) if option.startsWith(flag) => option.drop(2)
        }
        .map(_.takeWhile(_ != '='))
        .toSet
    val defined = macroNames("-D")
    val undefined = macroNames("-U")

    name =>
      if (opaque || undefined(name)) None
      else if (defined(name)) Some(true)
      else if (name.startsWith("SCALANATIVE_") ||
          name.startsWith("__SCALANATIVE_")) Some(false)
      else if (!targetsWindows && windowsMacros(name)) Some(false)
      else None
  }

  private val windowsMacros = Set("_WIN32", "_WIN64", "WIN32")

  private val opaqueOptionPrefixes = Seq(
    "-include",
    "-imacros",
    "--include",
    "--imacros",
    "--define-macro",
    "--undefine-macro",
    "-Wp,",
    "@"
  )

  /** The lines of `source` without comments, line continuations and blank
   *  lines, trimmed.
   */
  private def significantLines(source: String): Seq[String] = {
    val text = source.replace("\\\r\n", "").replace("\\\n", "")
    val out = new java.lang.StringBuilder(text.length)
    val n = text.length
    var i = 0
    while (i < n) {
      val c = text.charAt(i)
      val next = if (i + 1 < n) text.charAt(i + 1) else '\u0000'
      if (c == '/' && next == '*') {
        val end = text.indexOf("*/", i + 2)
        i = if (end < 0) n else end + 2
        out.append(' ')
      } else if (c == '/' && next == '/') {
        val end = text.indexOf('\n', i)
        i = if (end < 0) n else end
      } else if (c == '"' || c == '\'') {
        // A literal ends at its closing quote, or at the end of the line in
        // code that is not C, such as an apostrophe in an assembly comment.
        out.append(c)
        i += 1
        var closed = false
        while (i < n && !closed && text.charAt(i) != '\n') {
          val d = text.charAt(i)
          if (d == '\\' && i + 1 < n && text.charAt(i + 1) != '\n') {
            out.append(d).append(text.charAt(i + 1))
            i += 2
          } else {
            out.append(d)
            closed = d == c
            i += 1
          }
        }
      } else {
        out.append(c)
        i += 1
      }
    }
    out.toString.split('\n').toSeq.map(_.trim).filter(_.nonEmpty)
  }

  private val directivePattern = Pattern.compile("""#\s*([a-z]+)\s*(.*)""")

  /** The name and arguments of a preprocessor directive line. */
  private def directive(line: String): Option[(String, String)] = {
    val matcher = directivePattern.matcher(line)
    if (matcher.matches()) Some((matcher.group(1), matcher.group(2).trim))
    else None
  }

  /** The tokens of the condition of a line opening a conditional group. */
  private def openingCondition(line: String): Option[Seq[String]] =
    directive(line).collect {
      case ("if", condition) => tokenize(condition)
      case ("ifdef", name)   => Seq("defined", name)
      case ("ifndef", name)  => Seq("!", "defined", name)
    }

  /** The line closing the conditional group opened at `start`, if it has no
   *  `#elif` or `#else` branch.
   */
  private def groupEnd(lines: Seq[String], start: Int): Option[Int] = {
    var depth = 0
    var index = start
    var result: Option[Option[Int]] = None
    while (result.isEmpty && index < lines.size) {
      directive(lines(index)).map(_._1) match {
        case Some("if" | "ifdef" | "ifndef") => depth += 1
        case Some("endif")                   =>
          depth -= 1
          if (depth == 0) result = Some(Some(index))
        case Some("elif" | "elifdef" | "elifndef" | "else") if depth == 1 =>
          result = Some(None)
        case _ => ()
      }
      index += 1
    }
    result.flatten
  }

  private val tokenPattern =
    Pattern.compile(
      """\s*([A-Za-z_][A-Za-z0-9_]*|[0-9][A-Za-z0-9_]*|&&|\|\||\S)"""
    )

  private def tokenize(condition: String): Seq[String] = {
    val matcher = tokenPattern.matcher(condition)
    val tokens = Seq.newBuilder[String]
    while (matcher.lookingAt()) {
      tokens += matcher.group(1)
      matcher.region(matcher.end(), condition.length)
    }
    tokens.result()
  }

  private object Unsupported extends Exception

  /** The value of a condition, or `None` if it is unknown. */
  private def evaluate(
      tokens: Seq[String],
      isDefined: String => Option[Boolean]
  ): Option[Boolean] = {
    var pos = 0
    def peek: String = if (pos < tokens.size) tokens(pos) else ""
    def next(): String = { val token = peek; pos += 1; token }
    def expect(token: String): Unit = if (next() != token) throw Unsupported
    def identifier(): String = {
      val token = next()
      if (token.isEmpty || !(token.head.isLetter || token.head == '_'))
        throw Unsupported
      token
    }

    def or(): Option[Boolean] = {
      var value = and()
      while (peek == "||") {
        next()
        val rhs = and()
        value =
          if (value.contains(true) || rhs.contains(true)) Some(true)
          else if (value.contains(false) && rhs.contains(false)) Some(false)
          else None
      }
      value
    }
    def and(): Option[Boolean] = {
      var value = unary()
      while (peek == "&&") {
        next()
        val rhs = unary()
        value =
          if (value.contains(false) || rhs.contains(false)) Some(false)
          else if (value.contains(true) && rhs.contains(true)) Some(true)
          else None
      }
      value
    }
    def unary(): Option[Boolean] =
      if (peek == "!") { next(); unary().map(!_) }
      else primary()
    def primary(): Option[Boolean] = next() match {
      case "(" =>
        val value = or()
        expect(")")
        value
      case "defined" =>
        if (peek == "(") {
          next()
          val name = identifier()
          expect(")")
          isDefined(name)
        } else isDefined(identifier())
      case number if number.nonEmpty && number.forall(_.isDigit) =>
        Some(number.exists(_ != '0'))
      case name if name.nonEmpty && (name.head.isLetter || name.head == '_') =>
        // An undefined macro is 0, the value of a defined one is not known
        if (peek == "(") throw Unsupported
        if (isDefined(name).contains(false)) Some(false) else None
      case _ => throw Unsupported
    }

    try {
      val value = or()
      if (pos != tokens.size) None else value
    } catch { case Unsupported => None }
  }
}
