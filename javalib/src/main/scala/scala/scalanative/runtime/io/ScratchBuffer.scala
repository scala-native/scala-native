package scala.scalanative.runtime.io

import scala.scalanative.unsafe._

/** Growable memory for the arguments and results of C calls, reused between
 *  calls. A GC array: the collector does not move objects, and `Long` elements
 *  keep it 8-byte aligned. Not thread-safe.
 */
private[io] final class ScratchBuffer {
  private var words = new Array[Long](64)

  /** Room for `count` elements of `elementSize` bytes. */
  def ensure(count: Int, elementSize: Int): Ptr[Byte] = {
    val needed = ScratchBuffer.wordsFor(count, elementSize)
    if (needed > words.length)
      words = new Array[Long](IOHelpers.grownSize(words.length, needed))
    words.at(0).asInstanceOf[Ptr[Byte]]
  }
}

private[io] object ScratchBuffer {

  /** 8-byte words holding `count * elementSize` bytes, computed in `Long`.
   *  @throws IllegalArgumentException
   *    if that exceeds an array's capacity
   */
  def wordsFor(count: Int, elementSize: Int): Int = {
    if (count < 0 || elementSize <= 0)
      throw new IllegalArgumentException(
        s"invalid native buffer size: $count x $elementSize bytes"
      )
    val words = (count.toLong * elementSize + 7L) / 8L
    if (words > Int.MaxValue)
      throw new IllegalArgumentException(
        s"native buffer too large: $count x $elementSize bytes"
      )
    words.toInt
  }
}
