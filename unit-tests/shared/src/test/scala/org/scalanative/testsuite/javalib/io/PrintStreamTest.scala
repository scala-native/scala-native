package org.scalanative.testsuite.javalib.io

import java.io.{ByteArrayOutputStream, File, OutputStream, PrintStream}
import java.nio.charset.StandardCharsets

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform

class PrintStreamTest {

  final val secondComing =
    """
               |""The darkness drops again; but now I know
               """

  // Do not use /dev/null on Windows. It leads to FileNotFoundException
  final val devNull = if (Platform.isWindows) "NUL" else "/dev/null"

  final val bytesUTF_8 = secondComing.getBytes(StandardCharsets.UTF_8)

  @Test def printStreamOutputStreamStringWithUnsupportedEncoding(): Unit = {
    assertThrows(
      classOf[java.io.UnsupportedEncodingException],
      new PrintStream(new File(devNull), "unsupported encoding")
    )
  }

  @Test def constructorString(): Unit = {
    val ps = new PrintStream(devNull)
    // check only that created ps is healthy enough so no Exception is thown
    ps.write(bytesUTF_8)
  }

  @Test def constructorStringString(): Unit = {
    val ps = new PrintStream(devNull, "UTF_16LE")

    // check only that created ps is healthy enough so no Exception is thown
    ps.write(bytesUTF_8)
  }

  private def printed(body: PrintStream => Unit): String = {
    val out = new ByteArrayOutputStream
    val ps = new PrintStream(out, false, "UTF-8")
    body(ps)
    ps.flush()
    out.toString("UTF-8")
  }

  @Test def printStringBuilder(): Unit = {
    val sb = new java.lang.StringBuilder("caf\u00e9 \ud83d\udca9 \u0416")
    assertEquals(sb.toString(), printed(_.print(sb: AnyRef)))
    assertEquals(sb.toString() + System.lineSeparator(), printed(_.println(sb)))
    assertEquals(sb.toString(), printed(_.append(sb)))
    assertEquals(sb.substring(2, 9), printed(_.append(sb, 2, 9)))
  }

  @Test def printLongStringBuilder(): Unit = {
    val sb = new java.lang.StringBuilder
    while (sb.length() < 5000) sb.append("ab\u00e9\ud83d\udca9")
    assertEquals(sb.toString(), printed(_.print(sb: AnyRef)))
  }

  @Test def appendNull(): Unit = {
    assertEquals("null", printed(_.append(null: CharSequence)))
    assertEquals("ul", printed(_.append(null: CharSequence, 1, 3)))
  }

  @Test def appendRangeOutOfBounds(): Unit = {
    val ps = new PrintStream(new ByteArrayOutputStream)
    val sb = new java.lang.StringBuilder("abc")
    assertThrows(classOf[IndexOutOfBoundsException], ps.append(sb, 2, 5))
    assertThrows(classOf[IndexOutOfBoundsException], ps.append("abc", 2, 1))
  }

  @Test def appendGoesThroughPrintStringInSubclass(): Unit = {
    val seen = new java.lang.StringBuilder
    val ps = new PrintStream(new ByteArrayOutputStream) {
      override def print(s: String): Unit =
        seen.append('[').append(s).append(']')
    }
    ps.append(new java.lang.StringBuilder("ab"))
    ps.append("cde", 1, 2)
    assertEquals("[ab][d]", seen.toString())
  }

  @Test def printStringBuilderChangedByTheStream(): Unit = {
    for (len <- Seq(600, 3000)) {
      val sb = new java.lang.StringBuilder
      while (sb.length() < len) sb.append("abc\u00e9")
      val expected = sb.toString()
      val bytes = new ByteArrayOutputStream
      val out = new OutputStream {
        def write(b: Int): Unit = { sb.setLength(0); bytes.write(b) }
        override def write(b: Array[Byte], off: Int, n: Int): Unit = {
          sb.setLength(0)
          bytes.write(b, off, n)
        }
      }
      val ps = new PrintStream(out, false, "UTF-8")
      ps.print(sb: AnyRef)
      ps.flush()
      assertFalse(ps.checkError())
      assertEquals(expected, bytes.toString("UTF-8"))
    }
  }
}
