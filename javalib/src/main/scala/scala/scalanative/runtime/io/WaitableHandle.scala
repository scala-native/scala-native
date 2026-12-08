package scala.scalanative.runtime.io

import scala.scalanative.runtime.IOPoller

/** Waits for a Windows waitable object (such as a process) on the built-in
 *  poller, so a virtual thread can park instead of blocking its carrier.
 */
object WaitableHandle {

  /** Runs `callback` (see [[ReadyCallback]]) once `handle` may be signaled;
   *  returns false, without calling it, if it was not registered. Each call
   *  that returns true is followed by one call to `callback`, which should call
   *  [[done]] first.
   */
  def await(handle: Long, callback: ReadyCallback): Boolean = {
    IocpQueue.addWaitable(handle)
    val queued =
      try BuiltinIOPoller.awaitAsync(handle.toInt, IOPoller.Read, callback)
      catch {
        case t: Throwable =>
          IocpQueue.removeWaitable(handle)
          throw t
      }
    if (!queued) IocpQueue.removeWaitable(handle)
    queued
  }

  def done(handle: Long): Unit = IocpQueue.removeWaitable(handle)
}
