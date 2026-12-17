package org.scalanative.testsuite.javalib.util.regex

import java.util._
import java.util.regex._

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class MatcherTestOnJDK20 {

  private final val Date =
    "(?<year>\\d{4})-(?<month>\\d\\d)(-(?<day>\\d\\d))?"

  private def matcher(regex: String, text: String): Matcher =
    Pattern.compile(regex).matcher(text)

  private def dateGroups(): Map[String, Integer] = {
    val expected = new HashMap[String, Integer]()
    expected.put("year", 1)
    expected.put("month", 2)
    expected.put("day", 4)
    expected
  }

  @Test def hasMatchFollowsFind(): Unit = {
    val m = matcher("\\d", "1 2")
    assertFalse(m.hasMatch())

    assertTrue(m.find())
    assertTrue(m.hasMatch())
    assertTrue(m.find())
    assertTrue(m.hasMatch())

    assertFalse(m.find())
    assertFalse(m.hasMatch())
    assertThrows(classOf[IllegalStateException], m.start())

    assertTrue(m.find(0))
    assertTrue(m.hasMatch())
  }

  @Test def hasMatchFollowsMatchesAndLookingAt(): Unit = {
    val m = matcher("a+", "aab")
    assertFalse(m.matches())
    assertFalse(m.hasMatch())

    assertTrue(m.lookingAt())
    assertTrue(m.hasMatch())

    assertFalse(m.matches())
    assertFalse(m.hasMatch())

    m.reset("aaa")
    assertFalse(m.hasMatch())
    assertTrue(m.matches())
    assertTrue(m.hasMatch())
  }

  @Test def hasMatchClearedByResetAndRegion(): Unit = {
    val m = matcher("a+", "aab")
    assertTrue(m.find())
    assertTrue(m.hasMatch())
    m.reset()
    assertFalse(m.hasMatch())

    assertTrue(m.find())
    m.region(0, 1)
    assertFalse(m.hasMatch())

    assertTrue(m.find())
    m.reset("b")
    assertFalse(m.hasMatch())
    assertFalse(m.find())
    assertFalse(m.hasMatch())
  }

  @Test def hasMatchWithEmptyMatch(): Unit = {
    val m = matcher("x*", "")
    assertTrue(m.find())
    assertTrue(m.hasMatch())
    assertEquals(0, m.end())
  }

  @Test def namedGroupsIndependentOfMatchState(): Unit = {
    val m = matcher(Date, "on 2024-05-17 and 2025-06")
    assertEquals(dateGroups(), m.namedGroups())
    assertEquals(m.pattern().namedGroups(), m.namedGroups())

    assertTrue(m.find())
    assertEquals(dateGroups(), m.namedGroups())
    assertEquals(m.start("year"), m.start(m.namedGroups().get("year")))
    assertEquals("17", m.group(m.namedGroups().get("day")))

    assertTrue(m.find())
    assertNull(m.group(m.namedGroups().get("day")))

    assertFalse(m.find())
    assertEquals(dateGroups(), m.namedGroups())
  }

  @Test def namedGroupsIsUnmodifiable(): Unit = {
    val groups = matcher(Date, "").namedGroups()
    assertThrows(classOf[UnsupportedOperationException], groups.remove("year"))
    assertThrows(
      classOf[UnsupportedOperationException],
      groups.put("x", Integer.valueOf(1))
    )
  }

  @Test def namedGroupsWithoutNamedGroups(): Unit = {
    assertTrue(matcher("(a)(b)", "ab").namedGroups().isEmpty())
  }

  @Test def namedGroupsFollowsUsePattern(): Unit = {
    val m = matcher(Date, "2024-05-17 x")
    assertTrue(m.find())
    m.usePattern(Pattern.compile("(?<letter>[a-z])"))

    assertEquals(1, m.namedGroups().size())
    assertEquals(Integer.valueOf(1), m.namedGroups().get("letter"))
    assertTrue(m.find())
    assertEquals("x", m.group("letter"))
  }
}
