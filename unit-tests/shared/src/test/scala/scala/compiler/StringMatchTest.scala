package scala.compiler

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class StringMatchTest {
  // "Aa" and "BB" share hashCode 2112, so do all 4-letter concatenations
  // of them; "" has hashCode 0.
  @noinline def collisions(s: String): Int = s match {
    case "Aa"   => 1
    case "BB"   => 2
    case "AaAa" => 3
    case "BBBB" => 4
    case "AaBB" => 5
    case "BBAa" => 6
    case ""     => 7
    case _      => 0
  }

  @Test def hashCollisions(): Unit = {
    assertEquals("Aa".hashCode, "BB".hashCode)
    assertEquals("AaAa".hashCode, "BBBB".hashCode)
    assertEquals("AaBB".hashCode, "BBAa".hashCode)
    assertEquals(1, collisions("Aa"))
    assertEquals(2, collisions("BB"))
    assertEquals(3, collisions("AaAa"))
    assertEquals(4, collisions("BBBB"))
    assertEquals(5, collisions("AaBB"))
    assertEquals(6, collisions("BBAa"))
    assertEquals(7, collisions(""))
    assertEquals(0, collisions("AaAaAa"))
    assertEquals(0, collisions("C#"))
    assertEquals(0, collisions("aa"))
    // Equal content, different instance.
    assertEquals(2, collisions(new String(Array('B', 'B'))))
  }

  @Test def nullScrutineeGoesToDefault(): Unit = {
    assertEquals(0, collisions(null))
  }

  @noinline def nullCase(s: String): Int = s match {
    case "Aa"        => 1
    case null | "BB" => 2
    case ""          => 3
    case _           => 4
  }

  @Test def nullLiteralCase(): Unit = {
    assertEquals(1, nullCase("Aa"))
    assertEquals(2, nullCase("BB"))
    assertEquals(2, nullCase(null))
    assertEquals(3, nullCase(""))
    assertEquals(4, nullCase("null"))
  }

  @noinline def noDefault(s: String): Int = s match {
    case "Aa" => 1
    case "BB" => 2
    case ""   => 3
  }

  @Test def noDefaultCaseThrowsMatchError(): Unit = {
    assertEquals(1, noDefault("Aa"))
    assertEquals(2, noDefault("BB"))
    assertEquals(3, noDefault(""))
    assertThrows(classOf[MatchError], noDefault("C#"))
    assertThrows(classOf[MatchError], noDefault(null))
  }

  @noinline def alternatives(s: String): String = s match {
    case "Aa" | "c" | "" => "first"
    case "BB" | "d"      => "second"
    case "e"             => "third"
    case _               => "default"
  }

  @Test def alternativePatterns(): Unit = {
    assertEquals("first", alternatives("Aa"))
    assertEquals("first", alternatives("c"))
    assertEquals("first", alternatives(""))
    assertEquals("second", alternatives("BB"))
    assertEquals("second", alternatives("d"))
    assertEquals("third", alternatives("e"))
    assertEquals("default", alternatives("f"))
    assertEquals("default", alternatives(null))
  }

  @noinline def guarded(s: String, cond: Boolean): Int = s match {
    case "Aa" if cond => 1
    case "BB"         => 2
    case "Aa"         => 3
    case "c" if !cond => 4
    case _ if cond    => 5
    case _            => 6
  }

  @Test def guards(): Unit = {
    assertEquals(1, guarded("Aa", cond = true))
    assertEquals(3, guarded("Aa", cond = false))
    assertEquals(2, guarded("BB", cond = true))
    assertEquals(2, guarded("BB", cond = false))
    assertEquals(5, guarded("c", cond = true))
    assertEquals(4, guarded("c", cond = false))
    assertEquals(5, guarded("x", cond = true))
    assertEquals(6, guarded("x", cond = false))
    assertEquals(5, guarded(null, cond = true))
    assertEquals(6, guarded(null, cond = false))
  }

  @Test def unitResult(): Unit = {
    val sb = new java.lang.StringBuilder
    def append(s: String): Unit = s match {
      case "Aa" => sb.append('1')
      case "BB" => sb.append('2')
      case "c"  => sb.append('3')
      case _    => sb.append('_')
    }
    Seq("BB", "c", null, "Aa", "x").foreach(append)
    assertEquals("23_1_", sb.toString)
  }

  @Test def scrutineeEvaluatedOnce(): Unit = {
    var calls = 0
    def next(): String = { calls += 1; "BB" }
    val res = next() match {
      case "Aa" => 1
      case "BB" => 2
      case "c"  => 3
      case _    => 0
    }
    assertEquals(2, res)
    assertEquals(1, calls)
  }

  @noinline def nonAscii(s: String): Int = s match {
    case "zażółć" => 1
    case "日本語"    => 2
    case "\u0000" => 3
    case "\uffff" => 4
    case _        => 0
  }

  @Test def nonAsciiLiterals(): Unit = {
    assertEquals(1, nonAscii("zażółć"))
    assertEquals(2, nonAscii("日本語"))
    assertEquals(3, nonAscii("\u0000"))
    assertEquals(4, nonAscii("\uffff"))
    assertEquals(0, nonAscii("zazolc"))
  }

  @noinline def manyCases(name: String): Int = name match {
    case "javaAlphabetic"             => 1
    case "javaDefined"                => 2
    case "javaDigit"                  => 3
    case "javaIdentifierIgnorable"    => 4
    case "javaIdeographic"            => 5
    case "javaISOControl"             => 6
    case "javaJavaIdentifierPart"     => 7
    case "javaJavaIdentifierStart"    => 8
    case "javaLetter"                 => 9
    case "javaLetterOrDigit"          => 10
    case "javaLowerCase"              => 11
    case "javaMirrored"               => 12
    case "javaSpaceChar"              => 13
    case "javaTitleCase"              => 14
    case "javaUnicodeIdentifierPart"  => 15
    case "javaUnicodeIdentifierStart" => 16
    case "javaUpperCase"              => 17
    case "javaWhitespace"             => 18
    case _                            => 0
  }

  @Test def manyCasesMatch(): Unit = {
    val names = Seq(
      "javaAlphabetic",
      "javaDefined",
      "javaDigit",
      "javaIdentifierIgnorable",
      "javaIdeographic",
      "javaISOControl",
      "javaJavaIdentifierPart",
      "javaJavaIdentifierStart",
      "javaLetter",
      "javaLetterOrDigit",
      "javaLowerCase",
      "javaMirrored",
      "javaSpaceChar",
      "javaTitleCase",
      "javaUnicodeIdentifierPart",
      "javaUnicodeIdentifierStart",
      "javaUpperCase",
      "javaWhitespace"
    )
    names.zipWithIndex.foreach {
      case (name, idx) =>
        assertEquals(name, idx + 1, manyCases(name))
        assertEquals(name, idx + 1, manyCases(new String(name.toCharArray)))
    }
    assertEquals(0, manyCases("javaNothing"))
    assertEquals(0, manyCases("JavaDigit"))
    assertEquals(0, manyCases(null))
  }

  @Test def scrutineeOfTypeAny(): Unit = {
    def anyMatch(x: Any): Int = x match {
      case "Aa" => 1
      case "BB" => 2
      case _    => 0
    }
    assertEquals(1, anyMatch("Aa"))
    assertEquals(2, anyMatch("BB"))
    assertEquals(0, anyMatch(2112))
    assertEquals(0, anyMatch(null))
  }
}
