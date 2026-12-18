package org.scalanative.testsuite.javalib.io

import java.io._

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class BufferedWriterTest {

  @Test def creatingBufferedWriterWithBufferSizeZeroThrowsException(): Unit = {
    val writer = new OutputStreamWriter(new ByteArrayOutputStream)
    assertThrows(
      classOf[IllegalArgumentException],
      new BufferedWriter(writer, -1)
    )
  }

  @Test def canWriteSmallChunksToBufferedWriter(): Unit = {
    val stream = new ByteArrayOutputStream
    val writer = new BufferedWriter(new OutputStreamWriter(stream))
    val string = "Hello, world!"
    writer.write(string)
    writer.flush()
    assertTrue(stream.toString == string)
  }

  @Test def canWriteChunkLargerThanBufferSizeToBufferedWriter(): Unit = {
    val stream = new ByteArrayOutputStream
    val writer = new BufferedWriter(new OutputStreamWriter(stream), 1)
    val string = "Hello, world!"
    writer.write(string)
    writer.flush()
    assertTrue(stream.toString == string)
  }

  @Test def closingTwiceIsHarmless(): Unit = {
    val stream = new ByteArrayOutputStream
    val writer = new BufferedWriter(new OutputStreamWriter(stream))
    writer.close()
    writer.close()
  }

  private class RecordingWriter extends Writer {
    val chars = new java.lang.StringBuilder
    var writes = 0
    var flushes = 0
    def write(cbuf: Array[Char], off: Int, len: Int): Unit = {
      chars.append(cbuf, off, len)
      writes += 1
    }
    def flush(): Unit = flushes += 1
    def close(): Unit = ()
  }

  @Test def writeStringRangeThroughSmallBuffer(): Unit = {
    val out = new RecordingWriter
    val writer = new BufferedWriter(out, 3)
    val string = "Hello, world!"
    writer.write(string, 2, 9)
    writer.write('?')
    writer.flush()
    assertEquals("llo, worl?", out.chars.toString())
  }

  @Test def writeStringNegativeLengthWritesNothing(): Unit = {
    val out = new RecordingWriter
    val writer = new BufferedWriter(out)
    writer.write("abc", 1, -1)
    writer.flush()
    assertEquals("", out.chars.toString())
  }

  @Test def writeStringRangeOutOfBounds(): Unit = {
    val writer = new BufferedWriter(new RecordingWriter)
    assertThrows(
      classOf[IndexOutOfBoundsException],
      writer.write("abc", 2, 2)
    )
  }

  @Test def fullBufferIsHandedOnWithoutFlushingTarget(): Unit = {
    val out = new RecordingWriter
    val writer = new BufferedWriter(out, 4)
    writer.write("abcdef")
    assertEquals("abcd", out.chars.toString())
    assertEquals(0, out.flushes)
    writer.flush()
    assertEquals("abcdef", out.chars.toString())
    assertEquals(1, out.flushes)
  }

  @Test def largeCharArrayIsWrittenThrough(): Unit = {
    val out = new RecordingWriter
    val writer = new BufferedWriter(out, 4)
    writer.write("ab")
    writer.write("0123456789".toCharArray())
    assertEquals("ab0123456789", out.chars.toString())
    assertEquals(2, out.writes)
  }

  @Test def writeAfterCloseThrows(): Unit = {
    val writer = new BufferedWriter(new RecordingWriter)
    writer.close()
    assertThrows(classOf[IOException], writer.write("abc"))
    assertThrows(classOf[IOException], writer.write('a'))
  }

  @Test def writeAfterFailedHandOff(): Unit = {
    var failNext = true
    val out = new RecordingWriter {
      override def write(cbuf: Array[Char], off: Int, len: Int): Unit = {
        if (failNext) { failNext = false; throw new IOException("boom") }
        super.write(cbuf, off, len)
      }
    }
    val writer = new BufferedWriter(out, 2)
    for (c <- "abc") {
      try writer.write(c)
      catch { case _: IOException => () }
    }
    writer.flush()
    assertTrue(out.chars.toString(), out.chars.toString().startsWith("ab"))
  }

  @Test def arrayPrefixIsKeptWhenHandOffFails(): Unit = {
    var failNext = false
    val out = new RecordingWriter {
      override def write(cbuf: Array[Char], off: Int, len: Int): Unit = {
        if (failNext) { failNext = false; throw new IOException("boom") }
        super.write(cbuf, off, len)
      }
    }
    val writer = new BufferedWriter(out, 4)
    writer.write("ab")
    failNext = true
    assertThrows(classOf[IOException], writer.write("cde".toCharArray()))
    writer.flush()
    assertEquals("abcd", out.chars.toString())
  }
}
