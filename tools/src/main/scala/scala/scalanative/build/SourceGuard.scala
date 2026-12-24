package scala.scalanative
package build

import java.util.regex.Pattern

import scala.annotation.tailrec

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
  def isEmpty(source: String, isDefined: String => Option[Boolean]): Boolean =
    significantLines(source).exists { lines =>
      isEmpty(lines, isDefined)
    }

  private def isEmpty(
      lines: IndexedSeq[String],
      isDefined: String => Option[Boolean]
  ): Boolean = {
    @tailrec def loop(index: Int, depth: Int): Boolean =
      if (index == lines.size) depth == 0
      else {
        val line = lines(index)
        if (depth == 0)
          openingCondition(line).exists(
            evaluate(_, isDefined).contains(false)
          ) &&
            loop(index + 1, 1)
        else
          directive(line).map(_._1) match {
            case Some("if" | "ifdef" | "ifndef") => loop(index + 1, depth + 1)
            case Some("endif")                   => loop(index + 1, depth - 1)
            case Some("elif" | "elifdef" | "elifndef" | "else") if depth == 1 =>
              false
            case _ => loop(index + 1, depth)
          }
      }
    lines.nonEmpty && loop(0, 0)
  }

  /** The state of the macros at the first line of a source compiled with
   *  `options`, see [[SourceGuard]], or `None` if the options can add to the
   *  source in ways not followed here, so that no source may be skipped.
   */
  def macroStates(
      options: Seq[String],
      targetsWindows: Boolean
  ): Option[String => Option[Boolean]] = {
    // Options that can define macros or include files in ways not followed
    val opaque = options.exists { option =>
      opaqueOptions(option) || opaqueOptionPrefixes.exists(option.startsWith(_))
    }
    def macroNames(flag: String): Set[String] =
      options
        .zip(options.drop(1) :+ "")
        .collect {
          case (`flag`, next)                         => next
          case (option, _) if option.startsWith(flag) =>
            option.drop(flag.length)
        }
        // The name of `NAME=value` or of a function-like `NAME(args)=value`
        .map(_.dropWhile(_.isWhitespace).takeWhile(isIdentifierPart))
        .toSet
    val defined = macroNames("-D")
    val undefined = macroNames("-U")

    if (opaque) None
    else
      Some { name =>
        if (undefined(name)) None
        else if (defined(name)) Some(true)
        else if (name.startsWith("SCALANATIVE_") ||
            name.startsWith("__SCALANATIVE_")) Some(false)
        else if (!targetsWindows && windowsMacros(name)) Some(false)
        else None
      }
  }

  private val windowsMacros = Set("_WIN32", "_WIN64", "WIN32")

  private val opaqueOptions = Set("-Xclang", "-Xpreprocessor")

  private val opaqueOptionPrefixes = Seq(
    "-include",
    "-imacros",
    "--include",
    "--imacros",
    "--define-macro",
    "--undefine-macro",
    "-Wp,",
    "--config",
    "@"
  )

  /** The lines of `source` without comments, line continuations and blank
   *  lines, trimmed, or `None` if it uses what is not followed here: a raw
   *  string literal, in which comments and continuations are not removed, a
   *  `??/` trigraph, which continues a line, or a directive introduced by `%:`
   *  or `??=`.
   */
  private def significantLines(source: String): Option[IndexedSeq[String]] = {
    // Clang also continues a line whose backslash is followed by blanks
    val text = lineContinuation.matcher(source).replaceAll("")
    var unsupported = source.contains("??/")
    val out = new java.lang.StringBuilder(text.length)
    val n = text.length
    var i = 0
    while (i < n && !unsupported) {
      val c = text.charAt(i)
      if (text.startsWith("/*", i)) {
        val end = text.indexOf("*/", i + 2)
        i = if (end < 0) n else end + 2
        out.append(' ')
      } else if (text.startsWith("//", i)) {
        val end = text.indexOf('\n', i)
        i = if (end < 0) n else end
      } else if (c == '"' && isRawStringPrefix(text, i)) {
        unsupported = true
      } else if (c == '"' || c == '\'') {
        // A literal ends at its closing quote, or at the end of the line in
        // code that is not C, such as an apostrophe in an assembly comment.
        val start = i
        i += 1
        while (i < n && text.charAt(i) != c && text.charAt(i) != '\n')
          i += (if (text.charAt(i) == '\\') 2 else 1)
        if (i < n && text.charAt(i) == c) i += 1
        out.append(text, start, i min n)
      } else {
        out.append(c)
        i += 1
      }
    }
    val lines =
      out.toString.split('\n').toIndexedSeq.map(_.trim).filter(_.nonEmpty)
    def alternateDirective(line: String) =
      line.startsWith("%:") || line.startsWith("??=")
    if (unsupported || lines.exists(alternateDirective)) None else Some(lines)
  }

  /** Whether the quote at `quote` opens a raw string: it follows one of the
   *  prefixes `R`, `LR`, `uR`, `UR` or `u8R`.
   */
  private def isRawStringPrefix(text: String, quote: Int): Boolean = {
    var start = quote
    while (start > 0 && isIdentifierPart(text.charAt(start - 1))) start -= 1
    rawStringPrefixes(text.substring(start, quote))
  }

  private val rawStringPrefixes = Set("R", "LR", "uR", "UR", "u8R")

  private def isIdentifierPart(c: Char): Boolean =
    c.isLetterOrDigit || c == '_'

  private val lineContinuation = Pattern.compile("""\\[ \t\f\x0B]*\r?\n""")

  private val directivePattern =
    Pattern.compile("""#\s*([A-Za-z_][A-Za-z0-9_]*)\s*(.*)""")

  /** The name and arguments of a preprocessor directive line. */
  private def directive(line: String): Option[(String, String)] = {
    val matcher = directivePattern.matcher(line)
    if (matcher.matches()) Some((matcher.group(1), matcher.group(2).trim))
    else None
  }

  /** The tokens of the condition of a line opening a conditional group. */
  private def openingCondition(line: String): Option[IndexedSeq[String]] =
    directive(line).collect {
      case ("if", condition) => tokenize(condition)
      case ("ifdef", name)   => tokenize("defined " + name)
      case ("ifndef", name)  => tokenize("!defined " + name)
    }

  private val tokenPattern =
    Pattern.compile(
      """\s*([A-Za-z_][A-Za-z0-9_]*|[0-9][A-Za-z0-9_]*|&&|\|\||\S)"""
    )

  private def tokenize(condition: String): IndexedSeq[String] = {
    val matcher = tokenPattern.matcher(condition)
    val tokens = IndexedSeq.newBuilder[String]
    while (matcher.lookingAt()) {
      tokens += matcher.group(1)
      matcher.region(matcher.end(), condition.length)
    }
    tokens.result()
  }

  private def isIdentifier(token: String): Boolean =
    token.nonEmpty && (token.head.isLetter || token.head == '_')

  private object Unsupported extends Exception

  /** The value of a condition, or `None` if it is unknown. */
  private def evaluate(
      tokens: IndexedSeq[String],
      isDefined: String => Option[Boolean]
  ): Option[Boolean] = {
    var pos = 0
    def peek: String = if (pos < tokens.size) tokens(pos) else ""
    def next(): String = { val token = peek; pos += 1; token }
    def expect(token: String): Unit = if (next() != token) throw Unsupported

    /* `||` (`dominant = true`) or `&&` (`dominant = false`) in three-valued
     * logic: the dominant value wins over an unknown one.
     */
    def binary(op: String, dominant: Boolean)(
        operand: () => Option[Boolean]
    ): Option[Boolean] = {
      var value = operand()
      while (peek == op) {
        next()
        val rhs = operand()
        value =
          if (value.contains(dominant) || rhs.contains(dominant)) Some(dominant)
          else if (value.isDefined && rhs.isDefined) Some(!dominant)
          else None
      }
      value
    }
    def or(): Option[Boolean] = binary("||", dominant = true)(and)
    def and(): Option[Boolean] = binary("&&", dominant = false)(unary)
    def unary(): Option[Boolean] =
      if (peek == "!") { next(); unary().map(!_) }
      else primary()
    def primary(): Option[Boolean] = next() match {
      case "(" =>
        val value = or()
        expect(")")
        value
      case "defined" =>
        val parenthesized = peek == "("
        if (parenthesized) next()
        val name = next()
        if (!isIdentifier(name)) throw Unsupported
        if (parenthesized) expect(")")
        isDefined(name)
      case number if number.nonEmpty && number.forall(_.isDigit) =>
        Some(number.exists(_ != '0'))
      case name if isIdentifier(name) =>
        /* An undefined macro is 0. Any other may expand to an expression
         * that binds with the tokens around it, as in `0 && A` with `A` being
         * `1 || 1`, so the whole condition is unknown.
         */
        if (peek == "(" || !isDefined(name).contains(false)) throw Unsupported
        Some(false)
      case _ => throw Unsupported
    }

    try {
      val value = or()
      if (pos != tokens.size) None else value
    } catch { case Unsupported => None }
  }
}
