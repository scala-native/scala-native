// Copyright 2010 Google Inc. All Rights Reserved.

package scala.scalanative
package regex

import java.util.ArrayList
import java.util.regex.PatternSyntaxException

// A compiled representation of an RE2 regular expression, mimicking the
// {@code java.util.regex.Pattern} API.
//
// <p>The matching functions take {@code String} arguments instead of
// the more general Java {@code CharSequence} since the latter doesn't
// provide UTF-16 decoding.
//
// <p>See the <a href='package.html'>package-level
// documentation</a> for an overview of how to use this API.</p>
//
// @author rsc@google.com (Russ Cox)
final class Pattern(val pattern: String, val flags: Int, val re2: RE2) {
  if (pattern == null) {
    throw new NullPointerException("pattern is null")
  }
  if (re2 == null) {
    throw new NullPointerException("re2 is null")
  }

  // Releases memory used by internal caches associated with this pattern. Does
  // not change the observable behaviour. Useful for tests that detect memory
  // leaks via allocation tracking.
  def reset(): Unit = re2.reset()

  def matches(input: String): Boolean =
    matcher(input).matches()

  // Creates a new {@code Matcher} matching the pattern against the input.
  //
  // @param input the input string
  def matcher(input: CharSequence): Matcher =
    new Matcher(this, input)

  // Splits input around instances of the regular expression.
  // It returns an array giving the strings that occur before, between, and after instances
  // of the regular expression.  Empty strings that would occur at the end
  // of the array are omitted.
  //
  // @param input the input string to be split
  // @return the split strings
  def split(input: String): Array[String] =
    split(input, 0)

  def split(input: CharSequence): Array[String] =
    split(input, 0)

  // Splits input around instances of the regular expression.
  // It returns an array giving the strings that occur before, between, and after instances
  // of the regular expression.
  //
  // <p>If {@code limit <= 0}, there is no limit on the size of the returned array.
  // If {@code limit == 0}, empty strings that would occur at the end of the array are omitted.
  // If {@code limit > 0}, at most limit strings are returned.  The final string contains
  // the remainder of the input, possibly including additional matches of the pattern.
  //
  // @param input the input string to be split
  // @param limit the limit
  // @return the split strings
  def split(input: CharSequence, limit: Int): Array[String] =
    split(matcher(input), limit, withDelimiters = false)

  // Splits input as {@code split} does and keeps the delimiters: each string
  // but the last is followed by the match that ends it. A positive
  // {@code limit} bounds the number of matches used to {@code limit - 1}.
  def splitWithDelimiters(input: CharSequence, limit: Int): Array[String] =
    split(matcher(input), limit, withDelimiters = true)

  // Helper: run split on m's input.
  private def split(
      m: Matcher,
      limit: Int,
      withDelimiters: Boolean
  ): Array[String] = {
    val result = new ArrayList[String]()
    var last = 0
    var applied = 0
    while ((limit <= 0 || applied < limit - 1) && m.find()) {
      // A zero-width match at the beginning gives no empty string, no
      // delimiter and is not counted.
      if (m.end() != 0) {
        result.add(m.substring(last, m.start()))
        if (withDelimiters) result.add(m.substring(m.start(), m.end()))
        last = m.end()
        applied += 1
      }
    }
    // Without a delimiter the result is the input.
    if (result.isEmpty()) return Array(m.substring(0, m.inputLength()))

    result.add(m.substring(last, m.inputLength()))
    if (limit == 0) {
      // Trailing empty strings are dropped.
      var n = result.size()
      while (n > 0 && result.get(n - 1).isEmpty()) {
        n -= 1
        result.remove(n)
      }
    }
    result.toArray(new Array[String](result.size()))
  }

  override def toString = pattern

  // Returns the number of capturing groups in this matcher's pattern.
  // Group zero denotes the entire pattern and is excluded from this count.
  //
  // @return the number of capturing groups in this pattern
  def groupCount(): Int =
    re2.numberOfCapturingGroups()
}

object Pattern {

  // Flag: case insensitive matching.
  final val CASE_INSENSITIVE = 1

  // Flag: dot ({@code .}) matches all characters, including newline.
  final val DOTALL = 2

  // Flag: multiline matching: {@code ^} and {@code $} match at
  // beginning and end of line, not just beginning and end of input.
  final val MULTILINE = 4

  // Flag: Unicode groups (e.g. {@code \p\{Greek\}}) will be syntax errors.
  final val DISABLE_UNICODE_GROUPS = 8

  // Flag: only {@code \n} is a line terminator.
  final val UNIX_LINES = 16

  // Creates and returns a new {@code Pattern} corresponding to
  // compiling {@code regex} with the default flags (0).
  //
  // @param regex the regular expression
  // @throws PatternSyntaxException if the pattern is malformed
  def compile(regex: String): Pattern =
    compile(regex, regex, 0)

  // Creates and returns a new {@code Pattern} corresponding to
  // compiling {@code regex} with the default flags (0).
  //
  // @param regex the regular expression
  // @param flags bitwise OR of the flag constants {@code CASE_INSENSITIVE},
  //    {@code DOTALL}, and {@code MULTILINE}
  // @throws PatternSyntaxException if the regular expression is malformed
  // @throws IllegalArgumentException if an unknown flag is given
  def compile(regex: String, flags: Int): Pattern = {
    var flregex = regex
    if ((flags & CASE_INSENSITIVE) != 0) {
      flregex = "(?i)" + flregex
    }
    if ((flags & DOTALL) != 0) {
      flregex = "(?s)" + flregex
    }
    if ((flags & MULTILINE) != 0) {
      flregex = "(?m)" + flregex
    }
    if ((flags & UNIX_LINES) != 0) {
      flregex = "(?d)" + flregex
    }
    if ((flags & ~(MULTILINE | DOTALL | CASE_INSENSITIVE | DISABLE_UNICODE_GROUPS | UNIX_LINES)) != 0) {
      throw new IllegalArgumentException(
        "Flags should only be a combination of MULTILINE, DOTALL, " +
          "CASE_INSENSITIVE, DISABLE_UNICODE_GROUPS, UNIX_LINES"
      )
    }
    compile(flregex, regex, flags)
  }

  // Helper: create new Pattern with given regex and flags.
  // Flregex is the regex with flags applied.
  private def compile(flregex: String, regex: String, flags: Int): Pattern = {
    var re2Flags = RE2.PERL | RE2.JAVA_LINES
    if ((flags & DISABLE_UNICODE_GROUPS) != 0) {
      re2Flags &= ~RE2.UNICODE_GROUPS
    }
    val re2 =
      try RE2.compileImpl(flregex, re2Flags, /*longest=*/ false)
      catch {
        case e: PatternSyntaxException
            if (flregex ne regex) && e.getPattern == flregex =>
          val prefix = flregex.length - regex.length
          val index = if (e.getIndex < 0) e.getIndex else e.getIndex - prefix
          throw new PatternSyntaxException(
            e.getDescription,
            regex,
            math.max(index, -1)
          )
      }
    new Pattern(regex, flags, re2)
  }

  // Matches a string against a regular expression.
  //
  // @param regex the regular expression
  // @param input the input
  // @return true if the regular expression matches the entire input
  // @throws PatternSyntaxException if the regular expression is malformed
  def matches(regex: String, input: CharSequence): Boolean =
    compile(regex).matcher(input).matches()

  // Returns a literal pattern string for the specified
  // string.
  //
  // <p>This method produces a string that can be used to
  // create a <code>Pattern</code> that would match the string
  // <code>s</code> as if it were a literal pattern.</p> Metacharacters
  // or escape sequences in the input sequence will be given no special
  // meaning.
  //
  // @param s The string to be literalized
  // @return A literal string replacement
  def quote(s: String): String =
    RE2.quoteMeta(s)
}
