import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.posix.sys.wait._
import scala.scalanative.posix.{fcntl, signal, unistd}
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

object Test {
  @volatile var stop = false

  def main(args: Array[String]): Unit =
    if (!LinktimeInfo.isWindows) args.head match {
      case "signal"  => signalled()
      case "fork"    => forked()
      case "stalled" => stalled(args(1))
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

  private def stalled(path: String): Unit = {
    // The next row written blocks now, empty lines are ignored
    fill(Zone.acquire { implicit z =>
      fcntl.open(toCString(path), fcntl.O_WRONLY | fcntl.O_NONBLOCK)
    })
    // So does the warning about the lost ones
    val stderr = unistd.STDERR_FILENO
    val flags = fcntl.fcntl(stderr, fcntl.F_GETFL, 0)
    fcntl.fcntl(stderr, fcntl.F_SETFL, flags | fcntl.O_NONBLOCK)
    fill(stderr)
    fcntl.fcntl(stderr, fcntl.F_SETFL, flags)

    // More than the collectors can keep
    for (_ <- 1 to 1100) System.gc()
    println("done")
    // Exits once told to, the pipe may have to be read before
    while (System.in.read() != -1) ()
  }

  private def fill(pipe: Int): Unit = {
    val line = stackalloc[Byte]()
    !line = '\n'.toByte
    while (unistd.write(pipe, line, 1.toUSize) == 1) ()
  }
}
