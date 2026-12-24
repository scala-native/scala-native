package org.scalanative.testsuite.javalib.io

import java.io._

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class WriterTest {

  // Implements only the abstract methods, so the String overloads are Writer's
  private class MinimalWriter extends Writer {
    val chars = new java.lang.StringBuilder
    def write(cbuf: Array[Char], off: Int, len: Int): Unit =
      chars.append(cbuf, off, len)
    def flush(): Unit = ()
    def close(): Unit = ()
  }

  @Test def writeString(): Unit = {
    val w = new MinimalWriter
    w.write("abc")
    w.write("é💩")
    assertEquals("abcé💩", w.chars.toString())
  }

  @Test def writeStringRange(): Unit = {
    val w = new MinimalWriter
    w.write("Hello, world!", 7, 5)
    w.write("xyz", 3, 0)
    assertEquals("world", w.chars.toString())
  }

  @Test def writeStringRangeOutOfBounds(): Unit = {
    val w = new MinimalWriter
    assertThrows(classOf[IndexOutOfBoundsException], w.write("abc", 2, 2))
    assertThrows(classOf[IndexOutOfBoundsException], w.write("abc", -1, 1))
    assertThrows(classOf[IndexOutOfBoundsException], w.write("abc", 0, -1))
  }

  @Test def writeNullString(): Unit = {
    val w = new MinimalWriter
    assertThrows(classOf[NullPointerException], w.write(null: String))
  }
}
