package scala.scalanative.runtime

import java.io.IOException

import scala.scalanative.libc.LibcExt

package object io {

  private[io] implicit final class FlagOps(private val bits: Int)
      extends AnyVal {
    @inline def hasAny(mask: Int): Boolean = (bits & mask) != 0
  }

  @inline private[io] def flagIf(cond: Boolean, flag: Int): Int =
    if (cond) flag else 0

  /** Power-of-two multiple of `length` greater than `index`, or `index + 1`
   *  when doubling would overflow.
   */
  private[io] def grownSize(length: Int, index: Int): Int = {
    var n = length
    while (n <= index && n <= Int.MaxValue / 2) n *= 2
    if (n > index) n
    else if (index < Int.MaxValue) index + 1
    else throw new OutOfMemoryError(s"cannot grow past $index")
  }

  private[io] def ioException(what: String, err: Int): IOException =
    new IOException(s"$what failed: ${LibcExt.strError(err)}")

  /** Milliseconds for `epoll_wait`/`poll`: positive timeouts round up. */
  private[io] def timeoutMillis(nanos: Long): Int =
    if (nanos < 0) -1
    else if (nanos == 0) 0
    else Math.min(1L + (nanos - 1L) / 1000000L, Int.MaxValue.toLong).toInt

  /** Starts a runtime daemon thread in the root thread group. The thread that
   *  needs it first is arbitrary, so the new thread takes neither its group nor
   *  its inheritable thread locals.
   */
  private[io] def startDaemon(name: String)(body: Runnable): Thread = {
    var group = Thread.currentThread().getThreadGroup()
    while (group.getParent() != null) group = group.getParent()
    Thread
      .ofPlatform()
      .group(group)
      .name(name)
      .daemon()
      .inheritInheritableThreadLocals(false)
      .start(body)
  }

  /** Clears a pending interrupt of the current thread, for a wait that goes on
   *  regardless; returns whether there was one.
   *
   *  `Thread.interrupt` wakes the thread first, and then closes the channel it
   *  is blocked on only if the flag is still set. So a woken thread interrupts
   *  itself once more before it clears the flag, which closes the channel.
   */
  def consumeInterrupt(): Boolean = {
    val thread = Thread.currentThread()
    thread.isInterrupted() && {
      thread.interrupt()
      Thread.interrupted()
    }
  }
}
