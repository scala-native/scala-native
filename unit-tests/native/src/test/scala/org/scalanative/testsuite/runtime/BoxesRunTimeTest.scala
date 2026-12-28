package org.scalanative.testsuite.runtime

import scala.runtime.BoxesRunTime

import org.junit.Assert._
import org.junit.Test

class BoxesRunTimeTest {
  // Throws NullPointerException on the JVM before Scala 3.10
  @Test def compareNulls(): Unit = {
    val num: java.lang.Number = null
    val char: java.lang.Character = null

    assertTrue(BoxesRunTime.equalsNumChar(num, char))
    assertFalse(BoxesRunTime.equalsNumChar(num, 'a'))
    assertFalse(BoxesRunTime.equalsNumChar(97.5, char))

    assertTrue(BoxesRunTime.equalsNumObject(num, null))
    assertFalse(BoxesRunTime.equalsNumObject(num, Char.box('a')))
    assertFalse(BoxesRunTime.equalsNumObject(num, "a"))

    assertTrue(BoxesRunTime.equalsCharObject(char, null))
    assertFalse(BoxesRunTime.equalsCharObject(char, Char.box('a')))
    assertFalse(BoxesRunTime.equalsCharObject(char, Int.box(97)))
    assertFalse(BoxesRunTime.equalsCharObject(char, "a"))
  }
}
