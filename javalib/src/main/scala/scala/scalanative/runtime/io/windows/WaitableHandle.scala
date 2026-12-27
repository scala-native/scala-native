package scala.scalanative.runtime.io.windows

import java.util.concurrent.ConcurrentHashMap

import scala.scalanative.runtime.IOPoller
import scala.scalanative.runtime.io.{BuiltinIOPoller, ReadyCallback}

/** Waits for a Windows waitable object (such as a process) on the built-in
 *  poller, so a virtual thread can park instead of blocking its carrier.
 */
object WaitableHandle {

  private val registered =
    new ConcurrentHashMap[java.lang.Long, java.lang.Boolean]()

  /** Runs `callback` (see [[ReadyCallback]]) once `handle` may be signaled;
   *  returns false, without calling it, if it was not registered. Each call
   *  that returns true is followed by one call to `callback`, which should call
   *  [[done]] first. The poller keeps `handle` until [[release]].
   */
  def await(handle: Long, callback: ReadyCallback): Boolean = {
    IocpQueue.addWaitable(handle)
    registered.put(handle, java.lang.Boolean.TRUE)
    val queued =
      try
        BuiltinIOPoller.awaitAsync(
          handle.toInt,
          IOPoller.Interest.Read,
          callback
        )
      catch {
        case t: Throwable =>
          IocpQueue.removeWaitable(handle)
          throw t
      }
    if (!queued) IocpQueue.removeWaitable(handle)
    queued
  }

  def done(handle: Long): Unit = IocpQueue.removeWaitable(handle)

  /** Drops the poller's registration of `handle`, calling back a pending wait.
   *  Call it before closing the handle: Windows reuses handle values, e.g. for
   *  sockets.
   */
  def release(handle: Long): Unit =
    if (registered.remove(handle) != null) {
      BuiltinIOPoller.release(handle)
      IocpQueue.removeWaitable(handle)
    }
}
