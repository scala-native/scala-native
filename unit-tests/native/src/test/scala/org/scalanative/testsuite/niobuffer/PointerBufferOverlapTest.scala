package org.scalanative.testsuite.niobuffer

import java.nio.ByteBuffer

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.memory.PointerBuffer
import scala.scalanative.unsafe._

/** A pointer buffer and a heap buffer over the same array: `put(ByteBuffer)`
 *  between them must handle overlapping ranges.
 */
class PointerBufferOverlapTest {

  private def check(srcPos: Int, dstPos: Int, ptrIsSrc: Boolean): Unit = {
    val len = 40
    val bytes = Array.tabulate[Byte](64)(_.toByte)
    val expected = bytes.clone()
    System.arraycopy(bytes, srcPos, expected, dstPos, len)

    val heap = ByteBuffer.wrap(bytes)
    val ptr = PointerBuffer.wrap(bytes.at(0), bytes.length)
    val (src, dst) = if (ptrIsSrc) (ptr, heap) else (heap, ptr)
    src.limit(srcPos + len).position(srcPos)
    dst.position(dstPos)
    dst.put(src)
    assertEquals(srcPos + len, src.position())
    assertEquals(dstPos + len, dst.position())
    assertArrayEquals(s"src=$srcPos dst=$dstPos", expected, bytes)
  }

  @Test def pointerIntoHeap(): Unit = {
    check(0, 8, ptrIsSrc = true)
    check(8, 0, ptrIsSrc = true)
  }

  @Test def heapIntoPointer(): Unit = {
    check(0, 8, ptrIsSrc = false)
    check(8, 0, ptrIsSrc = false)
  }

  @Test def compactPointerBuffer(): Unit = {
    val bytes = Array.tabulate[Byte](64)(_.toByte)
    val ptr = PointerBuffer.wrap(bytes.at(0), bytes.length)
    ptr.position(5)
    ptr.compact()
    assertEquals(59, ptr.position())
    for (i <- 0 until 59) assertEquals((i + 5).toByte, bytes(i))
  }
}
