import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.posix.{fcntl, unistd}

object Test {
  @volatile var stop = false
  @volatile var sink: AnyRef = null

  def main(args: Array[String]): Unit = if (!LinktimeInfo.isWindows) {
    val mode = args.headOption.getOrElse("allocating")
    val main = Thread.currentThread()
    val hook = new Thread(() => {
      if (mode == "normal-exit") {
        println("ready")
        System.in.read()
        println("hook: normal exit")
      } else if (mode == "explicit-exit") {
        stop = true
        // Explicit exit must wait once the dispatcher has claimed shutdown.
        val deadline = System.nanoTime() + 3000000000L
        while (main.getState() != Thread.State.TIMED_WAITING &&
            System.nanoTime() < deadline) Thread.`yield`()
        println(
          if (main.getState() == Thread.State.TIMED_WAITING) "hook: exit waited"
          else "hook: exit did not wait"
        )
      } else {
        if (mode != "parked") stop = true
        main.join(3000)
        println(if (main.isAlive()) "hook: left behind" else "hook: unwound")
        stop = true
      }
    })

    // Creating an internal dispatcher must not invoke application callbacks.
    val local = new InheritableThreadLocal[String] {
      override def childValue(parentValue: String): String =
        throw new AssertionError("Dispatcher inherited thread-local state")
    }
    local.set("application state")
    if (mode == "closed-standard") {
      unistd.close(0)
      unistd.close(2)
    }
    Runtime.getRuntime.addShutdownHook(hook)
    if (mode == "closed-standard") {
      assert(fcntl.fcntl(0, fcntl.F_GETFD, 0) == -1)
      assert(fcntl.fcntl(2, fcntl.F_GETFD, 0) == -1)
    }
    local.remove()

    if (mode == "normal-exit") System.exit(7)
    else if (mode == "parked") {
      val worker = new Thread(() => {
        val deadline = System.nanoTime() + 3000000000L
        while (main.getState() != Thread.State.WAITING &&
            System.nanoTime() < deadline) Thread.`yield`()
        println(
          if (main.getState() == Thread.State.WAITING) "ready" else "not parked"
        )
        while (!stop) Thread.sleep(1)
      })
      worker.start()
    } else {
      // Signals must not be lost while a thread allocates, issue #5802
      val busy = new Thread(() => while (true) sink = new Array[Byte](64))
      busy.setDaemon(true)
      busy.start()
      println("ready")
      while (!stop) sink = new Array[Byte](64)
      if (mode == "throw") throw new RuntimeException("main failed")
      if (mode == "explicit-exit") System.exit(7)
    }
  }
}
