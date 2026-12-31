import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.posix.sys.wait._
import scala.scalanative.posix.{signal, unistd}
import scala.scalanative.unsafe._

object Test {
  @volatile var stop = false

  def main(args: Array[String]): Unit =
    if (!LinktimeInfo.isWindows) args.head match {
      case "signal" => signalled()
      case "fork"   => forked()
    }

  private def signalled(): Unit = {
    System.gc()
    Runtime.getRuntime.addShutdownHook(new Thread(() => println("hook")))
    println("ready")
    while (true) Thread.sleep(1000)
  }

  private def forked(): Unit = {
    val collecting = new Thread(() => while (!stop) System.gc())
    collecting.start()
    var failed = false
    for (_ <- 1 to 100 if !failed) {
      val pid = unistd.fork()
      // Allocates nothing, only the exit handlers use the stats
      if (pid == 0) scala.scalanative.libc.stdlib.exit(0)
      failed = !exits(pid)
    }
    stop = true
    collecting.join()
    println(if (failed) "failed" else "done")
  }

  private def exits(pid: Int): Boolean = pid > 0 && {
    val status = stackalloc[CInt]()
    val deadline = System.nanoTime() + 10000000000L
    var result = 0
    while ({
      result = waitpid(pid, status, WNOHANG)
      result == 0 && System.nanoTime() < deadline
    }) Thread.sleep(1)
    if (result == 0) signal.kill(pid, signal.SIGKILL)
    result == pid && !status == 0
  }
}
