package org.scalanative.testsuite.javalib.util.regex

import java.util._
import java.util.regex._

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class PatternTestOnJDK20 {

  private def assertNamedGroups(
      regex: String,
      expected: (String, Int)*
  ): Unit = {
    val groups = Pattern.compile(regex).namedGroups()
    assertEquals(regex, expected.length, groups.size())
    expected.foreach {
      case (name, number) =>
        assertEquals(
          s"$regex: $name",
          Integer.valueOf(number),
          groups.get(name)
        )
    }
  }

  @Test def namedGroupsMapsNamesToNumbers(): Unit = {
    assertNamedGroups(
      "(?<year>\\d{4})-(?<month>\\d\\d)(-(?<day>\\d\\d))?",
      "year" -> 1,
      "month" -> 2,
      "day" -> 4
    )
    assertNamedGroups(
      "(a)(?<second>b)(c)(?<fourth>d)",
      "second" -> 2,
      "fourth" -> 4
    )
    assertNamedGroups("(?<a>x)|(?<b>y)", "a" -> 1, "b" -> 2)
    assertNamedGroups("(?<outer>a(?<inner>b))", "outer" -> 1, "inner" -> 2)
  }

  @Test def namedGroupsInRepetitions(): Unit = {
    assertNamedGroups("(?<n>a){2}", "n" -> 1)
    assertNamedGroups("(?<n>a){2,3}b", "n" -> 1)
    assertNamedGroups("(?<n>a)+|(?<m>b){0}", "n" -> 1, "m" -> 2)
    assertNamedGroups("(?:(?<n>a)*)?", "n" -> 1)
  }

  @Test def namedGroupsWithoutNamedGroups(): Unit = {
    assertTrue(Pattern.compile("").namedGroups().isEmpty())
    assertTrue(Pattern.compile("abc").namedGroups().isEmpty())
    assertTrue(Pattern.compile("(a)(b)(?:c)").namedGroups().isEmpty())
    assertTrue(
      Pattern.compile("(?<a>b)", Pattern.LITERAL).namedGroups().isEmpty()
    )
    assertNull(Pattern.compile("(a)").namedGroups().get("a"))
  }

  @Test def namedGroupsIsUnmodifiable(): Unit = {
    val named = Pattern.compile("(?<a>x)(?<b>y)")
    val groups = named.namedGroups()
    assertThrows(
      classOf[UnsupportedOperationException],
      groups.put("c", Integer.valueOf(3))
    )
    assertThrows(classOf[UnsupportedOperationException], groups.remove("a"))
    assertThrows(classOf[UnsupportedOperationException], groups.clear())
    assertThrows(
      classOf[UnsupportedOperationException],
      groups.keySet().remove("a")
    )
    assertThrows(
      classOf[UnsupportedOperationException],
      groups.values().clear()
    )
    val entries = groups.entrySet().iterator()
    val entry = entries.next()
    assertThrows(
      classOf[UnsupportedOperationException],
      entry.setValue(Integer.valueOf(3))
    )
    assertThrows(classOf[UnsupportedOperationException], entries.remove())

    // The groups still resolve as compiled.
    val m = named.matcher("xy")
    assertTrue(m.find())
    assertEquals("x", m.group("a"))
    assertEquals("y", m.group("b"))
    assertEquals(2, named.namedGroups().size())

    val unnamed = Pattern.compile("(x)").namedGroups()
    assertThrows(
      classOf[UnsupportedOperationException],
      unnamed.put("c", Integer.valueOf(1))
    )
  }
}
