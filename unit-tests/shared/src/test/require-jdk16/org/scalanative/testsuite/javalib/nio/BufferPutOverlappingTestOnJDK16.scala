package org.scalanative.testsuite.javalib.nio

import java.nio._

import org.junit.Assert._
import org.junit.Test

/* `put(XBuffer)` between buffers sharing storage must behave as if the
 * source elements were first copied to an intermediate location.
 */
class BufferPutOverlappingTestOnJDK16 {

  private def checkIntViews(
      srcByte: Int,
      dstByte: Int,
      count: Int,
      srcOrder: ByteOrder,
      dstOrder: ByteOrder
  ): Unit = {
    val bytes = Array.tabulate[Byte](64)(i => (i * 7 + 3).toByte)

    val original = ByteBuffer.wrap(bytes.clone()).order(srcOrder)
    val expected = bytes.clone()
    val expectedBuf = ByteBuffer.wrap(expected).order(dstOrder)
    for (i <- 0 until count)
      expectedBuf.putInt(dstByte + 4 * i, original.getInt(srcByte + 4 * i))

    val bb = ByteBuffer.wrap(bytes)
    val src = bb.slice(srcByte, 4 * count).order(srcOrder).asIntBuffer()
    val dst = bb.slice(dstByte, 4 * count).order(dstOrder).asIntBuffer()
    dst.put(src)
    assertEquals(count, src.position())
    assertEquals(count, dst.position())
    assertArrayEquals(
      s"src=$srcByte dst=$dstByte $srcOrder -> $dstOrder",
      expected,
      bytes
    )
  }

  @Test def putBetweenOverlappingViews(): Unit = {
    val orders = Seq(ByteOrder.BIG_ENDIAN, ByteOrder.LITTLE_ENDIAN)
    for {
      (srcByte, dstByte) <- Seq((0, 4), (4, 0), (0, 2), (2, 0), (1, 6), (6, 1))
      srcOrder <- orders
      dstOrder <- orders
    } checkIntViews(srcByte, dstByte, 12, srcOrder, dstOrder)
  }

  @Test def absolutePutBetweenOverlappingViews(): Unit = {
    val bytes = Array.tabulate[Byte](32)(_.toByte)
    val view = ByteBuffer.wrap(bytes).asShortBuffer()
    val other = ByteBuffer.wrap(bytes).asShortBuffer()
    // shift elements 0..9 up by one, then 1..10 down by two
    view.put(1, other, 0, 10)
    val expected1 = Array.tabulate[Short](16)(i =>
      if (i >= 1 && i <= 10) (((2 * i - 2) << 8) | (2 * i - 1)).toShort
      else (((2 * i) << 8) | (2 * i + 1)).toShort
    )
    val actual1 = new Array[Short](16)
    view.get(0, actual1)
    assertArrayEquals(expected1, actual1)

    val expected2 = expected1.clone()
    System.arraycopy(expected1, 2, expected2, 0, 9)
    view.put(0, other, 2, 9)
    val actual2 = new Array[Short](16)
    view.get(0, actual2)
    assertArrayEquals(expected2, actual2)
  }
}
