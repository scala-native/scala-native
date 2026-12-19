object Test {
  @volatile var stop = false
  @volatile var sink: AnyRef = null

  def main(args: Array[String]): Unit = {
    val main = Thread.currentThread()
    Runtime.getRuntime.addShutdownHook(new Thread(() => {
      stop = true
      // The interrupted thread must carry on and end, issue #5802
      main.join(3000)
      println(if (main.isAlive()) "hook: left behind" else "hook: unwound")
    }))
    // Signals must not be lost while a thread allocates, issue #5802
    val busy = new Thread(() => while (true) sink = new Array[Byte](64))
    busy.setDaemon(true)
    busy.start()
    println("ready")
    while (!stop) sink = new Array[Byte](64)
  }
}
