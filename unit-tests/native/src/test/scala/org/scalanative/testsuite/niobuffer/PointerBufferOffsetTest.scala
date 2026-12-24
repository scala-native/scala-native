package org.scalanative.testsuite.niobuffer

import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, StandardOpenOption}

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.memory.PointerBuffer
import scala.scalanative.memory.PointerBufferOps._
import scala.scalanative.unsafe._

/** Pointer-backed and mapped buffers that do not start at the wrapped memory:
 *  slices, duplicates and views created at a non-zero position.
 */
class PointerBufferOffsetTest {

  @Test def slicePointerIncludesOffset(): Unit = {
    val ptr = stackalloc[Byte](16)
    val buf = PointerBuffer.wrap(ptr, 16)
    buf.position(5)
    val slice = buf.slice()
    assertEquals(ptr + 5, slice.pointer())
    assertEquals(ptr + 7, slice.slice(2, 4).pointer())
    assertEquals(ptr + 5, slice.duplicate().pointer())
  }

  @Test def viewPointerIncludesOffset(): Unit = {
    val ptr = stackalloc[Byte](32)
    val buf = PointerBuffer.wrap(ptr, 32)
    buf.position(4)
    val ints = buf.asIntBuffer()
    assertEquals(ptr + 4, ints.pointer())
    ints.position(2)
    assertEquals(ptr + 12, ints.slice().pointer())
  }

  @Test def viewCompactWithOffsetStaysInsideView(): Unit = {
    // 32 bytes wrapped, followed by 32 guard bytes that must stay untouched.
    val ptr = stackalloc[Byte](64)
    for (i <- 32 until 64) ptr(i) = 0x55.toByte
    val buf = PointerBuffer.wrap(ptr, 32)
    buf.position(4)
    val ints = buf.asIntBuffer() // 7 ints at byte offset 4
    for (i <- 1 to 7) ints.put(i)
    ints.position(2)

    ints.compact()

    assertEquals(5, ints.position())
    assertEquals(7, ints.limit())
    assertEquals(Seq(3, 4, 5, 6, 7), (0 until 5).map(ints.get(_)))
    for (i <- 32 until 64) assertEquals(s"guard byte $i", 0x55.toByte, ptr(i))
  }

  @Test def sliceBulkGetAndPutUseOffset(): Unit = {
    val ptr = stackalloc[Byte](8)
    for (i <- 0 until 8) ptr(i) = i.toByte
    val buf = PointerBuffer.wrap(ptr, 8)
    buf.position(3)
    val slice = buf.slice()

    val dst = new Array[Byte](3)
    slice.get(dst)
    assertArrayEquals(Array[Byte](3, 4, 5), dst)

    slice.put(Array[Byte](-1, -2))
    assertEquals(Seq[Byte](3, 4, 5, -1, -2), (3 until 8).map(ptr(_)))
  }

  @Test def mappedSliceBulkGetAndPutUseOffset(): Unit = {
    // Windows refuses to delete a file while it is still mapped, and the
    // mapping is only released by its Cleaner, so delete it on exit.
    val file = Files.createTempFile("mapped-slice", ".bin")
    file.toFile().deleteOnExit()
    Files.write(file, Array.tabulate[Byte](8)(_.toByte))
    val channel = FileChannel.open(
      file,
      StandardOpenOption.READ,
      StandardOpenOption.WRITE
    )
    try {
      val buf = channel.map(FileChannel.MapMode.READ_WRITE, 0, 8)
      buf.position(3)
      val slice = buf.slice()

      val dst = new Array[Byte](3)
      slice.get(dst)
      assertArrayEquals(Array[Byte](3, 4, 5), dst)

      slice.put(Array[Byte](-1, -2))
      assertEquals(Seq[Byte](3, 4, 5, -1, -2), (3 until 8).map(buf.get(_)))
    } finally channel.close()
  }

  @Test def decodesSlicedPointerBuffer(): Unit = {
    for (charset <- Seq(
          StandardCharsets.UTF_8,
          StandardCharsets.ISO_8859_1,
          StandardCharsets.US_ASCII
        )) {
      val bytes = "XYZ!hello".getBytes(charset)
      val ptr = stackalloc[Byte](bytes.length)
      val buf = PointerBuffer.wrap(ptr, bytes.length)
      buf.put(bytes).flip().position(4)
      val slice = buf.slice()
      assertEquals(charset.name(), "hello", charset.decode(slice).toString())
    }
  }
}
