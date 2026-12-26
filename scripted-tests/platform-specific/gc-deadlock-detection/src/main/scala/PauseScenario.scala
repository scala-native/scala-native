import java.util.concurrent.atomic.AtomicBoolean

/** Check that GC times out on a thread waiting forever in a call which is
 *  missing the @blocking annotation.
 */
object PauseScenario {
  def run(): Unit = {
    println("[Test] Running PAUSE scenario (infinite wait without @blocking)")

    val ready = new AtomicBoolean(false)
    val pausedThread = new Thread(
      () => {
        ready.set(true)
        ZombieThread.nativeSleepMs(Int.MaxValue)
      },
      "paused-thread"
    )
    pausedThread.start()

    while (!ready.get()) Thread.sleep(10)
    Thread.sleep(100)

    println("[Main] Triggering GC, it should time out and abort...")
    System.gc()

    println("[Test] FAIL: GC did not wait for the paused thread")
    System.exit(0)
  }
}
