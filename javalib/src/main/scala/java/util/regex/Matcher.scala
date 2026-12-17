package java.util
package regex

import java.util.function.{Consumer, Function}
import java.util.stream.{Stream, StreamSupport}
import java.{lang => jl}

import scalanative.regex.{Matcher => rMatcher}

// Inspired & informed by:
// https://github.com/google/re2j/blob/master/java/com/google/re2j/Matcher.java

object Matcher {

  def quoteReplacement(s: String): String = rMatcher.quoteReplacement(s)

  private final class MatchResultCopy(
      matchStart: Int,
      matchEnd: Int,
      starts: Array[Int],
      ends: Array[Int],
      groups: Array[String],
      names: Map[String, Integer]
  ) extends MatchResult {
    private def checkMatch(): Unit =
      if (matchStart < 0) throw new IllegalStateException("No match available")

    private def checkGroup(group: Int): Unit = {
      checkMatch()
      if (group < 0 || group >= groups.length)
        throw new IndexOutOfBoundsException(s"No group $group")
    }

    def groupCount(): Int = groups.length - 1

    def start(): Int = { checkMatch(); matchStart }
    def end(): Int = { checkMatch(); matchEnd }
    def group(): String = group(0)

    def start(group: Int): Int = { checkGroup(group); starts(group) }
    def end(group: Int): Int = { checkGroup(group); ends(group) }
    def group(group: Int): String = { checkGroup(group); groups(group) }

    override def namedGroups(): Map[String, Integer] = names
    override def hasMatch(): Boolean = matchStart >= 0
  }
}

final class Matcher private[regex] (
    var _pattern: Pattern,
    var _inputSequence: CharSequence
) extends MatchResult
    with Cloneable {

  private val underlying = new rMatcher(_pattern.compiled, _inputSequence)

  private var anchoringBoundsInUse = true

  // Counts the calls that can change the match state, so that results() and
  // the replace methods taking a function notice a change made under them.
  private var modCount = 0

  private def mutating(): rMatcher = {
    modCount += 1
    underlying
  }

  private def noLookAhead(methodName: String): Nothing =
    throw new UnsupportedOperationException(
      s"$methodName is not supported due to unsupported lookaheads."
    )

// Public interface

  def appendReplacement(sb: StringBuffer, replacement: String): Matcher = {
    mutating().appendReplacement(sb, replacement)
    this
  }

  // Since: Java 9
  def appendReplacement(sb: jl.StringBuilder, replacement: String): Matcher = {
    mutating().appendReplacement(sb, replacement)
    this
  }

  def appendTail(sb: StringBuffer): StringBuffer = underlying.appendTail(sb)

  // Since: Java 9
  def appendTail(sb: jl.StringBuilder): jl.StringBuilder =
    underlying.appendTail(sb)

  def end(): Int = underlying.end()

  def end(group: Int): Int = underlying.end(group)

  override def end(name: String): Int = underlying.end(name)

  def find(): Boolean = mutating().find()

  def find(start: Int): Boolean = mutating().find(start)

  def group(): String = group(0)

  def group(group: Int): String = underlying.group(group)

  override def group(name: String): String = underlying.group(name)

  def groupCount(): Int = underlying.groupCount()

  def hasAnchoringBounds(): Boolean = anchoringBoundsInUse

  // Since: Java 20
  override def hasMatch(): Boolean = underlying.hasMatch()

  def hasTransparentBounds(): Boolean = noLookAhead("hasTransparentBounds")

  def hitEnd(): Boolean = {
    throw new UnsupportedOperationException("hitEnd is not supported.")
  }

  def lookingAt(): Boolean = mutating().lookingAt()

  def matches(): Boolean = mutating().matches()

  // Since: Java 20
  override def namedGroups(): Map[String, Integer] =
    underlying.pattern().re2.namedGroups.asInstanceOf[Map[String, Integer]]

  def pattern(): Pattern = this._pattern

  def region(start: Int, end: Int): Matcher = {
    mutating().region(start, end)
    this
  }

  def regionEnd(): Int = underlying.regionEnd()

  def regionStart(): Int = underlying.regionStart()

  def replaceAll(replacement: String): String = {
    mutating().replaceAll(replacement)
  }

  // Since: Java 9
  def replaceAll(replacer: Function[MatchResult, String]): String =
    replace(replacer, all = true)

  def replaceFirst(replacement: String): String = {
    mutating().replaceFirst(replacement)
  }

  // Since: Java 9
  def replaceFirst(replacer: Function[MatchResult, String]): String =
    replace(replacer, all = false)

  private def replace(
      replacer: Function[MatchResult, String],
      all: Boolean
  ): String = {
    Objects.requireNonNull(replacer)
    reset()
    val sb = new jl.StringBuilder()
    var found = find()
    while (found) {
      // The replacer sees this matcher and must not change its state.
      val expectedModCount = modCount
      val replacement = replacer.apply(this)
      if (modCount != expectedModCount)
        throw new ConcurrentModificationException()
      appendReplacement(sb, replacement)
      found = all && find()
    }
    appendTail(sb)
    sb.toString()
  }

  def requireEnd(): Boolean = {
    throw new UnsupportedOperationException("requireEnd is not supported.")
  }

  def reset(): Matcher = {
    mutating().reset()
    this
  }

  def reset(input: CharSequence): Matcher = {
    mutating().reset(input)
    _inputSequence = input
    this
  }

  // Since: Java 9
  def results(): Stream[MatchResult] = {
    // Matching starts with the terminal operation and continues from the
    // current state of the matcher, which is not reset.
    val matches = new Spliterators.AbstractSpliterator[MatchResult](
      Long.MaxValue,
      Spliterator.ORDERED | Spliterator.NONNULL
    ) {
      private var started = false
      private var exhausted = false
      private var expectedModCount = 0

      def tryAdvance(action: Consumer[_ >: MatchResult]): Boolean = {
        Objects.requireNonNull(action)
        if (exhausted) false
        else {
          if (started && modCount != expectedModCount)
            throw new ConcurrentModificationException()
          val found = find()
          started = true
          expectedModCount = modCount
          if (found) action.accept(toMatchResult())
          else exhausted = true
          found
        }
      }
    }

    StreamSupport.stream(matches, false)
  }

  def start(): Int = underlying.start()

  def start(group: Int): Int = underlying.start(group)

  override def start(name: String): Int = underlying.start(name)

  // A copy of the current match, unchanged by later operations on the matcher.
  def toMatchResult(): MatchResult = {
    val n = groupCount()
    val starts = new Array[Int](n + 1)
    val ends = new Array[Int](n + 1)
    val groups = new Array[String](n + 1)
    // start() and end() differ from start(0) and end(0) after usePattern().
    var matchStart = -1
    var matchEnd = -1
    if (hasMatch()) {
      matchStart = start()
      matchEnd = end()
      var g = 0
      while (g <= n) {
        val s = start(g)
        val e = end(g)
        starts(g) = s
        ends(g) = e
        if (s >= 0) groups(g) = underlying.substring(s, e)
        g += 1
      }
    }
    new Matcher.MatchResultCopy(
      matchStart,
      matchEnd,
      starts,
      ends,
      groups,
      namedGroups()
    )
  }

  override def toString = {

    val regStart = regionStart()
    val regEnd = regionEnd()

    val last =
      try {
        group()
      } catch {
        case e: IllegalStateException => ""
      }

    // Provide the same result as if running next line on the JVM.
    //   Pattern.compile("needle").matcher("haystack").toString
    // result:  java.util.regex.Matcher[pattern=needle region=0,8 lastmatch=]

    s"java.util.regex.Matcher[pattern=${_pattern}" +
      s" region=${regStart},${regEnd}" +
      s" lastmatch=${last}]"
  }

  def useAnchoringBounds(b: Boolean): Matcher =
    throw new UnsupportedOperationException(
      "useAnchoringBounds is not supported."
    )

  def usePattern(newPattern: Pattern): Matcher = {

    if ((newPattern == null) || (newPattern.compiled == null)) {
      throw new IllegalArgumentException(s"Pattern cannot be null")
    }

    mutating().usePattern(newPattern.compiled)
    _pattern = newPattern

    this
  }

  def useTransparentBounds(b: Boolean): Matcher =
    noLookAhead("useTransparentBounds")
}
