package org.scalanative.testsuite.javalib.io

import java.io._
import java.nio.charset._

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class OutputStreamWriterTest {
  class MockOutputStream extends OutputStream {
    override def write(b: Int): Unit = ()
  }

  @Test def shouldThrowNpeIfNullPassedToConstructor(): Unit = {
    assertThrows(classOf[NullPointerException], new OutputStreamWriter(null))
    assertThrows(
      classOf[NullPointerException],
      new OutputStreamWriter(new MockOutputStream, null: Charset)
    )
    assertThrows(
      classOf[NullPointerException],
      new OutputStreamWriter(new MockOutputStream, null: CharsetEncoder)
    )
    assertThrows(
      classOf[NullPointerException],
      new OutputStreamWriter(new MockOutputStream, null: String)
    )
  }

  @Test def outputStreamWriterOutputStreamStringWithUnsupportedEnc(): Unit = {
    assertThrows(
      classOf[java.io.UnsupportedEncodingException],
      new OutputStreamWriter(new MockOutputStream, "unsupported encoding")
    )
  }

  // Spans several internal chunks, with surrogate pairs on chunk boundaries
  private val mixedText: String = {
    val sb = new java.lang.StringBuilder
    var i = 0
    while (sb.length() < 5000) {
      if (i % 7 == 0) sb.append('\u00e9')
      else if (i % 11 == 0) sb.append("\ud83d\udca9")
      else if (i % 13 == 0) sb.append('\u0416')
      else sb.append(('a' + i % 26).toChar)
      i += 1
    }
    sb.toString()
  }

  private def encodeWith(charset: Charset)(
      body: OutputStreamWriter => Unit
  ): Array[Byte] = {
    val out = new ByteArrayOutputStream
    val writer = new OutputStreamWriter(out, charset)
    body(writer)
    writer.close()
    out.toByteArray()
  }

  @Test def writeLongString(): Unit = {
    for (cs <- Seq(StandardCharsets.UTF_8, StandardCharsets.UTF_16LE)) {
      for (boundary <- Seq(1023, 1024, 1025)) {
        val text = ("x" * boundary) + "\ud83d\udca9" + mixedText
        assertArrayEquals(text.getBytes(cs), encodeWith(cs)(_.write(text)))
      }
    }
  }

  @Test def writeStringRange(): Unit = {
    val cs = StandardCharsets.UTF_8
    val expected = mixedText.substring(3, 4003).getBytes(cs)
    assertArrayEquals(expected, encodeWith(cs)(_.write(mixedText, 3, 4000)))
  }

  @Test def writeStringRangeOutOfBounds(): Unit = {
    val writer = new OutputStreamWriter(new ByteArrayOutputStream)
    assertThrows(
      classOf[IndexOutOfBoundsException],
      writer.write("abc", 2, 2)
    )
    assertThrows(
      classOf[IndexOutOfBoundsException],
      writer.write("abc", -1, 1)
    )
    assertThrows(
      classOf[IndexOutOfBoundsException],
      writer.write("abc", 0, -1)
    )
  }

  @Test def writeSurrogatePairAsTwoChars(): Unit = {
    val cs = StandardCharsets.UTF_8
    val bytes = encodeWith(cs) { w =>
      w.write('a')
      w.write(0xd83d)
      w.write(0xdca9)
      w.write("b")
    }
    assertArrayEquals("a\ud83d\udca9b".getBytes(cs), bytes)
  }

  @Test def writeAfterCloseThrows(): Unit = {
    val writer = new OutputStreamWriter(new ByteArrayOutputStream)
    writer.close()
    assertThrows(classOf[IOException], writer.write("abc"))
    assertThrows(classOf[IOException], writer.write('a'))
  }

  // Like the JDK: no input reaches the encoder, so no byte-order mark yet
  @Test def emptyWriteEmitsNothingBeforeClose(): Unit = {
    val out = new ByteArrayOutputStream
    val writer = new OutputStreamWriter(out, StandardCharsets.UTF_16)
    writer.write("")
    writer.flush()
    assertEquals(0, out.size())
    writer.write("a")
    writer.close()
    assertArrayEquals("a".getBytes(StandardCharsets.UTF_16), out.toByteArray())
  }
}
