package org.scalanative.testsuite.javalib.nio.charset

import java.nio.charset.StandardCharsets.UTF_8

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.memory.PointerBuffer
import scala.scalanative.memory.PointerBufferOps._
import scala.scalanative.unsafe._

class UTF8DecoderNativeTest {
  @Test def decodesPointerSliceWithAsciiPrefix(): Unit =
    assertDecodesPointerSlice("abcde\u00e9Z")

  @Test def decodesPointerSliceWithoutAsciiPrefix(): Unit =
    assertDecodesPointerSlice("\u00e9")

  private def assertDecodesPointerSlice(expected: String): Unit = {
    val prefix = "XYZ!"
    val bytes = (prefix + expected).getBytes(UTF_8)
    val ptr = stackalloc[Byte](bytes.length)
    val buffer = PointerBuffer.wrap(ptr, bytes.length)
    buffer.put(bytes).flip().position(prefix.length)
    val input = buffer.slice()

    assertTrue(input.hasPointer())
    assertEquals(ptr + prefix.length, input.pointer())
    assertEquals(expected, UTF_8.newDecoder().decode(input).toString())
    assertEquals(input.limit(), input.position())
  }
}
