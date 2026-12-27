package scala.scalanative.runtime.io
package windows

import java.util.concurrent.ConcurrentHashMap

import scala.scalanative.runtime.IOPoller

/** Waits for a Windows waitable object (such as a process) on the built-in
 *  poller, so a virtual thread can park instead of blocking its carrier.
 */
object WaitableHandle {

  /** The last wait of each handle, until [[release]]. */
  private val waits = new ConcurrentHashMap[java.lang.Long, Wait]()

  private final class Wait(handle: Long, callback: ReadyCallback)
      extends ReadyCallback {

    def ready(): Unit = {
      end()
      callback.ready()
    }

    /** Stops treating `handle` as a waitable object, unless it was released:
     *  its value may already belong to another object.
     */
    def end(): Unit =
      waits.computeIfPresent(
        handle,
        (_, last) => {
          if (last eq this) IocpQueue.removeWaitable(handle)
          last
        }
      )
  }

  /** Runs `callback` (see [[ReadyCallback]]) once `handle` may be signaled;
   *  returns false, without calling it, if it was not registered. Each call
   *  that returns true is followed by one call to `callback`. The poller keeps
   *  `handle` until [[release]].
   */
  def await(handle: Long, callback: ReadyCallback): Boolean = {
    val wait = new Wait(handle, callback)
    waits.compute(
      handle,
      (_, _) => {
        IocpQueue.addWaitable(handle)
        wait
      }
    )

    var queued = false
    try
      queued = BuiltinIOPoller.awaitAsync(
        handle.toInt,
        IOPoller.Interest.Read,
        wait
      )
    finally if (!queued) wait.end()
    queued
  }

  /** Drops the poller's registration of `handle`, calling back a pending wait.
   *  Call it before closing the handle: Windows reuses handle values, e.g. for
   *  sockets.
   */
  def release(handle: Long): Unit =
    if (waits.remove(handle) != null) {
      BuiltinIOPoller.release(handle)
      IocpQueue.removeWaitable(handle)
    }
}
