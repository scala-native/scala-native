import java.lang.ref.{ReferenceQueue, WeakReference}

/** The reference handler looks at every listed reference when any referent is
 *  collected. It then idles, and must not keep the live ones it saw reachable.
 */
object Main {
  final class Referent
  private val queue = new ReferenceQueue[Referent]
  private var held: Referent = _

  // On threads that end, so that no stale stack slot of `main` holds a referent
  private def onThread(body: => Unit): Unit = {
    val thread = new Thread(() => body)
    thread.start()
    thread.join()
    Thread.sleep(50) // leaves the list of scanned threads after `join` returns
  }

  private def collectUntil(done: => Boolean): Boolean = {
    var attempts = 0
    while (!done && attempts < 30) {
      System.gc()
      Thread.sleep(20)
      attempts += 1
    }
    done
  }

  def main(args: Array[String]): Unit = {
    var kept, dropped: WeakReference[Referent] = null
    onThread {
      held = new Referent
      kept = new WeakReference(held, queue)
    }
    // The handler starts with the first reference added after a collection
    // cleared one, so only the second round is sure to run on it
    for (_ <- 1 to 2) {
      onThread { dropped = new WeakReference(new Referent, queue) }
      assert(collectUntil(dropped.isEnqueued()), "dropped referent is alive")
    }
    Thread.sleep(100) // the handler parks

    onThread { held = null }
    assert(
      collectUntil(kept.isEnqueued()),
      "the idle reference handler keeps a referent alive"
    )
    println("ok")
  }
}
