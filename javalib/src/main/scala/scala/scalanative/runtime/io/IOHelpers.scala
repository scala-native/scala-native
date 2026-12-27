package scala.scalanative.runtime.io

import java.io.IOException

import scala.scalanative.libc.LibcExt

/** Bit flag, array growth, timeout and error helpers of this package. */
private[io] object IOHelpers {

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
