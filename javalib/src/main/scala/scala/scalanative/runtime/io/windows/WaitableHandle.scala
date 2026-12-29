package scala.scalanative.runtime.io
package windows

import java.util.concurrent.ConcurrentHashMap

import scala.scalanative.runtime.IOPoller

/** Waits for a Windows waitable object (such as a process) on the built-in
 *  poller, so a virtual thread can park instead of blocking its carrier.
 */
object WaitableHandle {

  /** The waits of each handle that have not ended. A handle stays here, also
   *  without waits, until [[release]].
   */
  private val waits = new ConcurrentHashMap[java.lang.Long, List[Wait]]()

  private final class Wait(handle: Long, callback: ReadyCallback)
      extends ReadyCallback {
    private var ended = false // guarded by `this`

    IocpQueue.addWaitable(handle)
    waits.compute(
      handle,
      (_, others) => if (others == null) this :: Nil else this :: others
    )

    def ready(): Unit = {
      end()
      callback.ready()
    }

    /** Forgets this wait and undoes its `addWaitable`, once: after [[release]]
     *  the value of `handle` may already belong to another object. When it
     *  returns, the undo is complete, also if another thread did it.
     */
    def end(): Unit = synchronized {
      if (!ended) {
        ended = true
        IocpQueue.removeWaitable(handle)
        waits.computeIfPresent(handle, (_, all) => all.filterNot(_ eq this))
      }
    }
  }

  /** Runs `callback` (see [[ReadyCallback]]) once `handle` may be signaled;
   *  returns false, without calling it, if it was not registered. Each call
   *  that returns true is followed by one call to `callback`. The poller keeps
   *  `handle` until [[release]].
   */
  def await(handle: Long, callback: ReadyCallback): Boolean = {
    val wait = new Wait(handle, callback)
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
   *  sockets. It must not overlap an [[await]] of the same handle, which could
   *  then stay registered.
   */
  def release(handle: Long): Unit = {
    val open = waits.remove(handle)
    if (open != null) {
      BuiltinIOPoller.release(handle)
      // The poller may have taken a wait without having called it back yet.
      open.foreach(_.end())
    }
  }
}
