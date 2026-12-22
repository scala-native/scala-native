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

  // Returns the ranges, as [lo, hi] pairs, of the code points matched by
  // \p{name} where |name| is a POSIX or a java.lang.Character class, None if
  // it is neither. Whether it is \p or \P is left to the caller, the
  // POSIX_GROUPS are all positive. The array may be shared, do not mutate it.
  private[regex] def namedClass(
      name: String,
      foldCase: Boolean
  ): Option[Array[Int]] =
    POSIX_GROUPS
      .get(name)
      .map { group =>
        if (foldCase)
          new CharClass().appendFoldedClass(group.cls).cleanClass().toArray()
        else group.cls
      }
      .orElse(Option(JavaClasses.get(name, foldCase)))

  // The classes defined by a java.lang.Character predicate, like
  // \p{javaLowerCase}. They follow the Unicode version of Character instead of
  // the one of UnicodeTables, so each one is computed, the first time a
  // pattern uses it, by testing every code point.
  private object JavaClasses {
    def get(name: String, foldCase: Boolean): Array[Int] = name match {
      case "javaAlphabetic"             => alphabetic
      case "javaDefined"                => defined
      case "javaDigit"                  => digit
      case "javaIdentifierIgnorable"    => identifierIgnorable
      case "javaIdeographic"            => ideographic
      case "javaISOControl"             => isoControl
      case "javaJavaIdentifierPart"     => javaIdentifierPart
      case "javaJavaIdentifierStart"    => javaIdentifierStart
      case "javaLetter"                 => letter
      case "javaLetterOrDigit"          => letterOrDigit
      case "javaLowerCase"              => if (foldCase) anyCase else lowerCase
      case "javaMirrored"               => mirrored
      case "javaSpaceChar"              => spaceChar
      case "javaTitleCase"              => if (foldCase) anyCase else titleCase
      case "javaUnicodeIdentifierPart"  => unicodeIdentifierPart
      case "javaUnicodeIdentifierStart" => unicodeIdentifierStart
      case "javaUpperCase"              => if (foldCase) anyCase else upperCase
      case "javaWhitespace"             => whitespace
      case _                            => null
    }

    private lazy val alphabetic = scan(c => Character.isAlphabetic(c))
    private lazy val defined = scan(c => Character.isDefined(c))
    private lazy val digit = scan(c => Character.isDigit(c))
    private lazy val identifierIgnorable =
      scan(c => Character.isIdentifierIgnorable(c))
    private lazy val ideographic = scan(c => Character.isIdeographic(c))
    private lazy val isoControl = scan(c => Character.isISOControl(c))
    private lazy val javaIdentifierPart =
      scan(c => Character.isJavaIdentifierPart(c))
    private lazy val javaIdentifierStart =
      scan(c => Character.isJavaIdentifierStart(c))
    private lazy val letter = scan(c => Character.isLetter(c))
    private lazy val letterOrDigit = scan(c => Character.isLetterOrDigit(c))
    private lazy val lowerCase = scan(c => Character.isLowerCase(c))
    private lazy val mirrored = scan(c => Character.isMirrored(c))
    private lazy val spaceChar = scan(c => Character.isSpaceChar(c))
    private lazy val titleCase = scan(c => Character.isTitleCase(c))
    private lazy val unicodeIdentifierPart =
      scan(c => Character.isUnicodeIdentifierPart(c))
    private lazy val unicodeIdentifierStart =
      scan(c => Character.isUnicodeIdentifierStart(c))
    private lazy val upperCase = scan(c => Character.isUpperCase(c))
    private lazy val whitespace = scan(c => Character.isWhitespace(c))

    // What the JDK matches for the case classes when ignoring case: any of them.
    private lazy val anyCase = new CharClass()
      .appendClass(lowerCase)
      .appendClass(upperCase)
      .appendClass(titleCase)
      .cleanClass()
      .toArray()

    private def scan(predicate: IntPredicate): Array[Int] = {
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
}
