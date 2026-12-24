import java.util.concurrent.atomic.AtomicBoolean

import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

/** Check that GC times out on a thread waiting forever in a call which is
 *  missing the @blocking annotation: pause() on POSIX, Sleep(INFINITE) on
 *  Windows.
 */
object PauseScenario {
  def run(): Unit = {
    println("[Test] Running PAUSE scenario (infinite wait without @blocking)")

    val ready = new AtomicBoolean(false)
    val pausedThread = new Thread(
      () => {
        ready.set(true)
        if (LinktimeInfo.isWindows) WindowsPause.Sleep(-1.toUInt)
        else PosixPause.pause()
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

@extern
private object PosixPause {
  def pause(): CInt = extern
}

@extern
@link("kernel32")
private object WindowsPause {
  def Sleep(milliseconds: CUnsignedInt): Unit = extern
}
