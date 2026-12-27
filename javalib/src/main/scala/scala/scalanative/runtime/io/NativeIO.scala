package scala.scalanative.runtime.io

import java.io.IOException

import scala.scalanative.libc.LibcExt
import scala.scalanative.unsafe._

/** Helpers shared by the [[EventQueue]] backends and [[IOWait]]. */
private[io] object NativeIO {

  implicit final class FlagOps(private val bits: Int) extends AnyVal {
    @inline def hasAny(mask: Int): Boolean = (bits & mask) != 0
  }

  @inline def flagIf(cond: Boolean, flag: Int): Int = if (cond) flag else 0

  /** Power-of-two multiple of `length` greater than `index`, or `index + 1`
   *  when doubling would overflow.
   */
  def grownSize(length: Int, index: Int): Int = {
    var n = length
    while (n <= index && n <= Int.MaxValue / 2) n *= 2
    if (n > index) n
    else if (index < Int.MaxValue) index + 1
    else throw new OutOfMemoryError(s"cannot grow past $index")
  }

  def ioException(what: String, err: Int): IOException =
    new IOException(s"$what failed: ${LibcExt.strError(err)}")

  /** Milliseconds for `epoll_wait`/`poll`: positive timeouts round up. */
  def timeoutMillis(nanos: Long): Int =
    if (nanos < 0) -1
    else if (nanos == 0) 0
    else Math.min(1L + (nanos - 1L) / 1000000L, Int.MaxValue.toLong).toInt
}

/** Growable buffer for native calls. A GC array: the collector does not move
 *  objects, and `Long` elements keep it 8-byte aligned. Not thread-safe.
 */
private[io] final class NativeBuffer {
  private var words = new Array[Long](64)

  /** Room for `count` elements of `elementSize` bytes. */
  def ensure(count: Int, elementSize: Int): Ptr[Byte] = {
    val needed = NativeBuffer.wordsFor(count, elementSize)
    if (needed > words.length)
      words = new Array[Long](NativeIO.grownSize(words.length, needed))
    words.at(0).asInstanceOf[Ptr[Byte]]
  }
}

private[io] object NativeBuffer {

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
