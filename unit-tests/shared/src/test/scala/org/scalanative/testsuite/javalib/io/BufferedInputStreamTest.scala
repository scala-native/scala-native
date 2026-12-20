package org.scalanative.testsuite.javalib.io

import java.io._

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class BufferedInputStreamTest {
  @Test def markedSkipAcrossRefills(): Unit = {
    val bytes = Array.tabulate[Byte](200)(i => (i % 127).toByte)
    val in = new BufferedInputStream(new ByteArrayInputStream(bytes), 8)
    try {
      in.mark(Int.MaxValue)
      for (offset <- List(3, 70, 1, 150, 5, 199, 2)) {
        in.reset()
        var remaining = offset.toLong
        while (remaining > 0) {
          val skipped = in.skip(remaining)
          assertTrue("skip must make progress", skipped > 0)
          remaining -= skipped
        }
        assertEquals(s"offset $offset", bytes(offset).toInt & 0xff, in.read())
      }
    } finally in.close()
  }

  @Test def markedShortReadsAcrossRefills(): Unit = {
    val bytes = Array.tabulate[Byte](53)(i => (i % 127).toByte)
    val source = new ByteArrayInputStream(bytes) {
      override def read(b: Array[Byte], off: Int, len: Int): Int =
        super.read(b, off, math.min(len, 3))
    }
    val in = new DataInputStream(new BufferedInputStream(source, 8))
    try {
      in.mark(Int.MaxValue)
      for ((offset, length) <- List((2, 3), (19, 5), (1, 40), (0, 53))) {
        in.reset()
        in.readFully(new Array[Byte](offset))
        val actual = new Array[Byte](length)
        in.readFully(actual)
        assertArrayEquals(
          s"offset $offset",
          bytes.slice(offset, offset + length),
          actual
        )
      }
    } finally in.close()
  }

  @Test def readAndSkipDoNotBlockOnceBytesAreRead(): Unit = {
    // Like a pipe or a terminal: `arrived` bytes are there, more would block
    class Source extends InputStream {
      var arrived = 0
      private var next = 0
      def read(): Int = throw new AssertionError("unexpected read()")
      override def read(b: Array[Byte], off: Int, len: Int): Int = {
        assertTrue("read would block", arrived > 0)
        val n = math.min(len, arrived)
        for (i <- off until off + n) { b(i) = next.toByte; next += 1 }
        arrived -= n
        n
      }
      override def available(): Int = arrived
    }
    val source = new Source
    val in = new BufferedInputStream(source, 4)
    val buf = new Array[Byte](100)

    source.arrived = 6
    assertEquals(6, in.read(buf, 0, 100))
    assertArrayEquals(Array[Byte](0, 1, 2, 3, 4, 5), buf.take(6))

    source.arrived = 3
    assertEquals(1, in.read(buf, 0, 1))
    assertEquals(2, in.read(buf, 0, 100))
    assertArrayEquals(Array[Byte](7, 8), buf.take(2))

    source.arrived = 6
    assertEquals(9, in.read())
    val skipped = in.skip(100) // the JDK skips only what is buffered
    assertTrue(s"skipped $skipped", skipped >= 1 && skipped <= 5)
    source.arrived += 1
    assertEquals(10 + skipped, in.read().toLong)
  }

  @Test def partialReadAtEndOfStream(): Unit = {
    val bytes = Array.tabulate[Byte](10)(_.toByte)
    for (marked <- List(false, true)) {
      val in = new BufferedInputStream(new ByteArrayInputStream(bytes), 4)
      try {
        if (marked) in.mark(Int.MaxValue)
        val actual = new Array[Byte](20)
        var total = 0
        var read = in.read(actual, total, actual.length - total)
        while (read != -1) {
          assertTrue(read > 0)
          total += read
          read = in.read(actual, total, actual.length - total)
        }
        assertEquals(bytes.length, total)
        assertArrayEquals(bytes, actual.take(total))
        assertEquals(0L, in.skip(1))
      } finally in.close()
    }
  }

  @Test def skipBeyondIntegerRange(): Unit = {
    val bytes = Array.tabulate[Byte](10)(_.toByte)
    val in = new BufferedInputStream(new ByteArrayInputStream(bytes), 4)
    try {
      in.mark(Int.MaxValue)
      var total = 0L
      var skipped = in.skip(Long.MaxValue)
      while (skipped > 0) {
        total += skipped
        skipped = in.skip(Long.MaxValue)
      }
      assertEquals(bytes.length.toLong, total)
      assertEquals(0L, skipped)
      assertEquals(-1, in.read())
    } finally in.close()
  }

  private val exampleBytes0 =
    List(0, 1, 2, 3, 4, 5, 6, 7, 8, 9).map(_.toByte).toArray[Byte]

  @Test def bufferOfNegativeSizeThrowsIllegalArgumentException(): Unit = {
    assertThrows(
      classOf[IllegalArgumentException], {
        val arrayIn = new ByteArrayInputStream(exampleBytes0, 0, 10)
        val in = new BufferedInputStream(arrayIn, -1)
      }
    )
  }

  @Test def simpleReads(): Unit = {
    val arrayIn = new ByteArrayInputStream(exampleBytes0, 0, 10)
    val in = new BufferedInputStream(arrayIn)
    assertTrue(in.read() == 0)
    assertTrue(in.read() == 1)
    assertTrue(in.read() == 2)

    val a = new Array[Byte](7)
    assertTrue(in.read(a, 0, 7) == 7)
    assertTrue(
      a(0) == 3 && a(1) == 4 && a(2) == 5 &&
      a(3) == 6 && a(4) == 7 && a(5) == 8 && a(6) == 9
    )
  }

  @Test def simpleArrayRead(): Unit = {
    val arrayIn = new ByteArrayInputStream(exampleBytes0, 0, 10)
    val in = new BufferedInputStream(arrayIn)
    val a = new Array[Byte](7)

    assertEquals(3, in.skip(3))
    assertEquals(7, in.read(a, 0, 7))

    assertEquals(3, a(0))
    assertEquals(4, a(1))
    assertEquals(5, a(2))
    assertEquals(6, a(3))
    assertEquals(7, a(4))
    assertEquals(8, a(5))
    assertEquals(9, a(6))
  }

  @Test def readValueBiggerThan0x7f(): Unit = {
    val inputArray = Array[Byte](0x85.toByte)
    val arrayIn = new ByteArrayInputStream(inputArray)
    val in = new BufferedInputStream(arrayIn)
    assertTrue(in.read() == 0x85)
    assertTrue(in.read() == -1)
  }

  @Test def readToClosedBufferThrowsIOException(): Unit = {
    val inputArray =
      List(0, 1, 2, 3, 4, 5, 6, 7, 8, 9).map(_.toByte).toArray[Byte]
    val arrayIn = new ByteArrayInputStream(inputArray, 0, 10)
    val in = new BufferedInputStream(arrayIn)
    in.close()
    assertThrows(classOf[java.io.IOException], in.read())
    assertThrows(classOf[java.io.IOException], in.read())
    assertThrows(classOf[java.io.IOException], in.read())
  }

  @Test def readIntoArrayWithBadIndexOrLengthThrowsException(): Unit = {
    val arrayIn = new ByteArrayInputStream(exampleBytes0, 0, 10)
    val in = new BufferedInputStream(arrayIn)
    val a = new Array[Byte](10)
    assertThrows(classOf[java.lang.IndexOutOfBoundsException], in.read(a, 8, 7))
    assertThrows(
      classOf[java.lang.IndexOutOfBoundsException],
      in.read(a, 0, -1)
    )
    assertThrows(
      classOf[java.lang.IndexOutOfBoundsException],
      in.read(a, -1, 7)
    )
    assertThrows(
      classOf[java.lang.IndexOutOfBoundsException],
      in.read(a, 0, 11)
    )
  }

  @Test def readArrayBehavesCorrectlyWhenAskingForElementsInBuffer(): Unit = {
    val arrayIn = new ByteArrayInputStream(exampleBytes0, 0, 10)
    // start with buffer of size 2 to force multiple refills of the buffer
    val in = new BufferedInputStream(arrayIn, 2)
    val a = new Array[Byte](10)
    in.read(a, 0, 10)
    assertArrayEquals(exampleBytes0, a)
  }

  /* interestingly... failing is not technically required according to the
   * InputStream or BufferedInputStream spec.
   */
  @Test def resetThrowsIOExceptionIfNoPriorMark(): Unit = {
    val arrayIn = new ByteArrayInputStream(exampleBytes0, 0, 10)
    val in = new BufferedInputStream(arrayIn)
    in.read()
    in.read()
    in.read()

    assertThrows(classOf[IOException], in.reset())
  }

  @Test def resetMovesPositionToMark_NoBufferResize(): Unit = {
    val arrayIn = new ByteArrayInputStream(exampleBytes0, 0, 10)
    val in = new BufferedInputStream(arrayIn, 10)
    in.mark(Int.MaxValue)

    assertEquals(0, in.read())
    assertEquals(1, in.read())
    assertEquals(2, in.read())

    in.reset()

    assertEquals(0, in.read())
    assertEquals(1, in.read())
    assertEquals(2, in.read())
  }

  @Test def resetMovesPositionToMark_WithBufferResize(): Unit = {
    val arrayIn = new ByteArrayInputStream(exampleBytes0, 0, 10)
    val in = new BufferedInputStream(arrayIn, 2)
    in.mark(Int.MaxValue)

    assertEquals(0, in.read())
    assertEquals(1, in.read())
    assertEquals(2, in.read())

    in.reset()

    assertEquals(0, in.read())
    assertEquals(1, in.read())
    assertEquals(2, in.read())
  }

  // there is no requirement in the spec that the mark is invalidated
  // exactly when read limit bytes exceeded: the exception "might be thrown"
  @Test def markIsInvalidatedAfterReadLimitBytesAndBufferExceeded(): Unit = {
    val arrayIn = new ByteArrayInputStream(exampleBytes0, 0, 10)
    val in = new BufferedInputStream(arrayIn, 2)

    in.mark(2)

    assertEquals(0, in.read())
    assertEquals(1, in.read())

    in.reset()

    // read enough to definitely invalidate mark
    for (_ <- 0 until 5) in.read()

    assertThrows(classOf[IOException], in.reset())
  }

  @Test def availableAfterCloseThrowsIOException(): Unit = {
    val arrayIn = new ByteArrayInputStream(exampleBytes0, 0, 10)
    val in = new BufferedInputStream(arrayIn)

    in.close()
    assertThrows(classOf[IOException], in.available())
  }

  @Test def availableBehaveCorrectly(): Unit = {
    val in = new BufferedInputStream(new ByteArrayInputStream(exampleBytes0))
    assertTrue(in.available() > 0)

    val tmp = new Array[Byte](10)
    var countBytes = 0
    while (in.available() > 0) {
      countBytes += in.read(tmp, 0, 5)
    }
    assertTrue(countBytes == 10)
    assertTrue(in.available() == 0)

    val emptyIn = new BufferedInputStream(new ByteArrayInputStream(Array()))
    assertTrue(emptyIn.available() == 0)
  }
}
