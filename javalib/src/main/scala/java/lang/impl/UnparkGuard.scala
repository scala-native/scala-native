package java.lang.impl

import scala.scalanative.annotation.alwaysinline
import scala.scalanative.concurrent.atomic._

/** Lets unpark, and setPriority on POSIX, run without the target thread's
 *  monitor while termination releases its native resources. The guard holds a
 *  Closed bit and the number of calls still using those resources.
 */
private[impl] final class UnparkGuard {
  import UnparkGuard.Closed

  @volatile private var state: Int = 0

  @alwaysinline def tryEnter(): Boolean =
    (state.atomic.fetchAdd(1) & Closed) == 0 || {
      state.atomic.fetchSub(1)
      false
    }

  @alwaysinline def exit(): Unit = {
    state.atomic.fetchSub(1)
    ()
  }

  /** Rejects new calls and waits for in-flight ones to finish. */
  def close(): Unit = {
    state.atomic.fetchOr(Closed)
    while (state.atomic.load() != Closed) Thread.`yield`()
  }
}

private[impl] object UnparkGuard {
  private final val Closed = Int.MinValue
}
