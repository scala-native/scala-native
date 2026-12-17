package org.scalanative.testsuite.javalib.util.regex

import java.util._
import java.util.regex._

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class MatchResultTestOnJDK20 {

  private final val Date =
    "(?<year>\\d{4})-(?<month>\\d\\d)(-(?<day>\\d\\d))?"

  private def matcher(regex: String, text: String): Matcher =
    Pattern.compile(regex).matcher(text)

  @Test def defaultMethodsAreUnsupported(): Unit = {
    val result = new MatchResult {
      def groupCount(): Int = 0
      def start(): Int = 0
      def end(): Int = 1
      def group(): String = "a"
      def start(group: Int): Int = 0
      def end(group: Int): Int = 1
      def group(group: Int): String = "a"
    }

    assertThrows(classOf[UnsupportedOperationException], result.hasMatch())
    assertThrows(classOf[UnsupportedOperationException], result.namedGroups())
    assertThrows(classOf[UnsupportedOperationException], result.start("x"))
    assertThrows(classOf[UnsupportedOperationException], result.end("x"))
    assertThrows(classOf[UnsupportedOperationException], result.group("x"))
  }

  @Test def defaultNamedAccessorsUseNamedGroups(): Unit = {
    val result = new MatchResult {
      def groupCount(): Int = 1
      def start(): Int = start(0)
      def end(): Int = end(0)
      def group(): String = group(0)
      def start(group: Int): Int = 10 + group
      def end(group: Int): Int = 20 + group
      def group(group: Int): String = s"g$group"
      override def namedGroups(): Map[String, Integer] =
        Collections.singletonMap("one", Integer.valueOf(1))
    }

    assertEquals(11, result.start("one"))
    assertEquals(21, result.end("one"))
    assertEquals("g1", result.group("one"))
    assertThrows(classOf[IllegalArgumentException], result.start("two"))
    assertThrows(classOf[IllegalArgumentException], result.end("two"))
    assertThrows(classOf[IllegalArgumentException], result.group("two"))
    assertThrows(classOf[UnsupportedOperationException], result.hasMatch())
  }

  @Test def snapshotOfMatch(): Unit = {
    val m = matcher(Date, "on 2024-05-17 and 2025-06")
    assertTrue(m.find())
    val first = m.toMatchResult()
    assertTrue(m.find())
    val second = m.toMatchResult()
    assertFalse(m.find())
    m.reset("")

    assertTrue(first.hasMatch())
    assertEquals(3, first.namedGroups().size())
    assertEquals(Integer.valueOf(4), first.namedGroups().get("day"))
    assertEquals("2024", first.group("year"))
    assertEquals(3, first.start("year"))
    assertEquals(7, first.end("year"))
    assertEquals("05", first.group("month"))
    assertEquals("17", first.group("day"))
    assertEquals(11, first.start("day"))
    assertEquals(13, first.end("day"))

    assertTrue(second.hasMatch())
    assertEquals("2025", second.group("year"))
    assertEquals("06", second.group("month"))
    assertNull(second.group("day"))
    assertEquals(-1, second.start("day"))
    assertEquals(-1, second.end("day"))
  }

  @Test def snapshotUnknownGroupName(): Unit = {
    val m = matcher(Date, "2024-05-17")
    assertTrue(m.find())
    val result = m.toMatchResult()

    assertThrows(classOf[IllegalArgumentException], result.group("nosuch"))
    assertThrows(classOf[IllegalArgumentException], result.start("nosuch"))
    assertThrows(classOf[IllegalArgumentException], result.end("nosuch"))
    assertThrows(
      classOf[NullPointerException],
      result.group(null.asInstanceOf[String])
    )
    assertThrows(
      classOf[UnsupportedOperationException],
      result.namedGroups().remove("year")
    )
  }

  @Test def snapshotWithoutMatch(): Unit = {
    val m = matcher(Date, "nothing here")

    val before = m.toMatchResult()
    assertFalse(before.hasMatch())
    assertEquals(3, before.namedGroups().size())
    assertThrows(classOf[IllegalStateException], before.start())
    assertThrows(classOf[IllegalStateException], before.group("year"))
    assertThrows(classOf[IllegalStateException], before.start("year"))
    assertThrows(classOf[IllegalStateException], before.end("year"))
    assertThrows(classOf[IllegalArgumentException], before.group("nosuch"))

    assertFalse(m.find())
    val failed = m.toMatchResult()
    assertFalse(failed.hasMatch())
    assertEquals(Integer.valueOf(1), failed.namedGroups().get("year"))
    assertThrows(classOf[IllegalStateException], failed.group("year"))
  }

  @Test def snapshotKeepsStateOfItsMatch(): Unit = {
    val m = matcher("(?<digit>\\d)", "1 2")
    val none = m.toMatchResult()
    assertTrue(m.find())
    val first = m.toMatchResult()
    assertFalse(none.hasMatch())

    assertTrue(m.find())
    assertFalse(m.find())
    assertTrue(first.hasMatch())
    assertEquals("1", first.group("digit"))

    m.usePattern(Pattern.compile("(?<other>x)"))
    assertTrue(first.namedGroups().containsKey("digit"))
    assertFalse(first.namedGroups().containsKey("other"))
    assertEquals("1", first.group("digit"))
  }

  @Test def resultsHaveNamedGroups(): Unit = {
    val years = new ArrayList[String]()
    matcher(Date, "on 2024-05-17 and 2025-06")
      .results()
      .forEach { r =>
        assertTrue(r.hasMatch())
        years.add(r.group("year") + "/" + r.group("day"))
      }
    assertEquals(Arrays.asList("2024/17", "2025/null"), years)
  }
}
