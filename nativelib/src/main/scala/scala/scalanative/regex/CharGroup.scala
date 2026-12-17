package scala.scalanative
package regex

import java.util.function.IntPredicate

class CharGroup(val sign: Int, val cls: Array[Int])

object CharGroup {
  private val code1 = Array(0x30, 0x39) // \d
  private val code2 = Array(0x9, 0xd, 0x20, 0x20) // \s
  private val code3 =
    Array(0x30, 0x39, 0x41, 0x5a, 0x5f, 0x5f, 0x61, 0x7a) // \w
  private val code4 = Array(0x30, 0x39, 0x41, 0x5a, 0x61, 0x7a) // p{Alnum}
  private val code5 = Array(0x41, 0x5a, 0x61, 0x7a) // p{Alpha}
  private val code6 = Array(0x0, 0x7f) // p{ASCII}
  private val code7 = Array(0x9, 0x9, 0x20, 0x20) // p{Blank}
  private val code8 = Array(0x0, 0x1f, 0x7f, 0x7f) // p{Cntrl}
  private val code9 = Array(0x30, 0x39) // p{Digit}
  private val code10 = Array(0x21, 0x7e) // p{Graph}
  private val code11 = Array(0x61, 0x7a) // p{Lower}
  private val code12 = Array(0x20, 0x7e) // p{Print}
  private val code13 =
    Array(0x21, 0x2f, 0x3a, 0x40, 0x5b, 0x60, 0x7b, 0x7e) // p{Punct}
  private val code14 = Array(0x9, 0xd, 0x20, 0x20) // p{Space}
  private val code15 = Array(0x41, 0x5a) // p{Upper}
  private val code16 = Array(0x30, 0x39, 0x41, 0x46, 0x61, 0x66) // p{XDigit}
  private val code17 = Array(
    0x9, 0x9, 0x20, 0x20, 0xa0, 0xa0, 0x1680, 0x1680, 0x180e, 0x180e, 0x2000,
    0x200a, 0x202f, 0x202f, 0x205f, 0x205f, 0x3000, 0x3000
  ) // \h
  private val code18 =
    Array(0xa, 0xd, 0x85, 0x85, 0x2028, 0x2029) // \v

  val PERL_GROUPS = Map(
    "\\d" -> new CharGroup(+1, code1),
    "\\D" -> new CharGroup(-1, code1),
    "\\s" -> new CharGroup(+1, code2),
    "\\S" -> new CharGroup(-1, code2),
    "\\w" -> new CharGroup(+1, code3),
    "\\W" -> new CharGroup(-1, code3),
    "\\h" -> new CharGroup(+1, code17),
    "\\H" -> new CharGroup(-1, code17),
    "\\v" -> new CharGroup(+1, code18),
    "\\V" -> new CharGroup(-1, code18)
  )

  val POSIX_GROUPS = Map(
    "Alnum" -> new CharGroup(+1, code4),
    "Alpha" -> new CharGroup(+1, code5),
    "ASCII" -> new CharGroup(+1, code6),
    "Blank" -> new CharGroup(+1, code7),
    "Cntrl" -> new CharGroup(+1, code8),
    "Digit" -> new CharGroup(+1, code9),
    "Graph" -> new CharGroup(+1, code10),
    "Lower" -> new CharGroup(+1, code11),
    "Print" -> new CharGroup(+1, code12),
    "Punct" -> new CharGroup(+1, code13),
    "Space" -> new CharGroup(+1, code14),
    "Upper" -> new CharGroup(+1, code15),
    "XDigit" -> new CharGroup(+1, code16)
  )

  // A class defined by a java.lang.Character predicate, like
  // \p{javaLowerCase}. It follows the Unicode version of Character instead of
  // the one of UnicodeTables, so its ranges are computed, on first use, by
  // testing every code point.
  private final class JavaGroup(
      predicate: IntPredicate,
      val isCase: Boolean = false
  ) {
    lazy val cls: Array[Int] = {
      val cc = new CharClass()
      var c = 0
      while (c <= Unicode.MAX_RUNE) {
        // appendRange() merges the abutting code points into one range.
        if (predicate.test(c)) cc.appendRange(c, c)
        c += 1
      }
      cc.toArray()
    }
  }

  private val JAVA_GROUPS = Map(
    "javaAlphabetic" -> new JavaGroup(c => Character.isAlphabetic(c)),
    "javaDefined" -> new JavaGroup(c => Character.isDefined(c)),
    "javaDigit" -> new JavaGroup(c => Character.isDigit(c)),
    "javaIdentifierIgnorable" ->
      new JavaGroup(c => Character.isIdentifierIgnorable(c)),
    "javaIdeographic" -> new JavaGroup(c => Character.isIdeographic(c)),
    "javaISOControl" -> new JavaGroup(c => Character.isISOControl(c)),
    "javaJavaIdentifierPart" ->
      new JavaGroup(c => Character.isJavaIdentifierPart(c)),
    "javaJavaIdentifierStart" ->
      new JavaGroup(c => Character.isJavaIdentifierStart(c)),
    "javaLetter" -> new JavaGroup(c => Character.isLetter(c)),
    "javaLetterOrDigit" -> new JavaGroup(c => Character.isLetterOrDigit(c)),
    "javaLowerCase" ->
      new JavaGroup(c => Character.isLowerCase(c), isCase = true),
    "javaMirrored" -> new JavaGroup(c => Character.isMirrored(c)),
    "javaSpaceChar" -> new JavaGroup(c => Character.isSpaceChar(c)),
    "javaTitleCase" ->
      new JavaGroup(c => Character.isTitleCase(c), isCase = true),
    "javaUnicodeIdentifierPart" ->
      new JavaGroup(c => Character.isUnicodeIdentifierPart(c)),
    "javaUnicodeIdentifierStart" ->
      new JavaGroup(c => Character.isUnicodeIdentifierStart(c)),
    "javaUpperCase" ->
      new JavaGroup(c => Character.isUpperCase(c), isCase = true),
    "javaWhitespace" -> new JavaGroup(c => Character.isWhitespace(c))
  )

  // What the JDK matches for the case groups when ignoring case: any of them.
  private lazy val javaAnyCase: Array[Int] = {
    val cc = new CharClass()
    JAVA_GROUPS.valuesIterator.filter(_.isCase).foreach { group =>
      cc.appendClass(group.cls)
    }
    cc.cleanClass().toArray()
  }

  // Returns the ranges, as [lo, hi] pairs, of the code points matched by
  // \p{name} where |name| is a POSIX or a java.lang.Character class, None if
  // it is neither. Whether it is \p or \P is left to the caller, the
  // POSIX_GROUPS are all positive. The array may be shared, do not mutate it.
  private[regex] def namedClass(
      name: String,
      foldCase: Boolean
  ): Option[Array[Int]] =
    POSIX_GROUPS.get(name) match {
      case Some(group) =>
        Some(
          if (foldCase)
            new CharClass().appendFoldedClass(group.cls).cleanClass().toArray()
          else group.cls
        )
      case None =>
        JAVA_GROUPS.get(name).map { group =>
          if (foldCase && group.isCase) javaAnyCase else group.cls
        }
    }
}
