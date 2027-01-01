package java.nio.channels

import java.nio.ByteBuffer
import java.util.Objects

import scala.scalanative.unsafe._

/* The non-empty buffers of a scatter/gather call, as native addresses. A
 * buffer's memory does not move: heap arrays are not moved by the GC.
 */
private[channels] final class BufferVector private (
    bufs: Array[ByteBuffer],
    starts: Array[Int], // positions before the call
    val addrs: Array[Long],
    val lens: Array[Int],
    val count: Int
) {

  /** Moves the positions past the `n` bytes that were transferred. */
  def advance(n: Long): Unit = {
    var left = n
    var i = 0
    while (left > 0 && i < count) {
      val step = Math.min(left, lens(i).toLong).toInt
      // From the entry's own start, so a buffer given twice stays in
      // bounds; the last entry it reached sets its position.
      bufs(i).position(starts(i) + step)
      left -= step
      i += 1
    }
  }
}

private[channels] object BufferVector {

  // Buffers per scatter/gather call, like the usual IOV_MAX.
  private final val MaxBuffers = 1024

  def checkBounds(bufs: Array[ByteBuffer], offset: Int, length: Int): Unit =
    Objects.checkFromIndexSize(offset, length, bufs.length)

  /** Checks the arguments of a scattering read. */
  def checkDestinations(
      bufs: Array[ByteBuffer],
      offset: Int,
      length: Int
  ): Unit = {
    checkBounds(bufs, offset, length)
    var i = offset
    while (i < offset + length) {
      if (bufs(i).isReadOnly())
        throw new IllegalArgumentException("Read-only buffer")
      i += 1
    }
  }

  def of(all: Array[ByteBuffer], offset: Int, length: Int): BufferVector = {
    val bufs = new Array[ByteBuffer](Math.min(length, MaxBuffers))
    val starts = new Array[Int](bufs.length)
    val addrs = new Array[Long](bufs.length)
    val lens = new Array[Int](bufs.length)
    var count = 0
    var i = offset
    while (i < offset + length && count < MaxBuffers) {
      val b = all(i)
      val rem = b.remaining()
      if (rem > 0) {
        bufs(count) = b
        starts(count) = b.position()
        addrs(count) = (b.address + b.position()).toLong
        lens(count) = rem
        count += 1
      }
      i += 1
    }
    new BufferVector(bufs, starts, addrs, lens, count)
  }
}
