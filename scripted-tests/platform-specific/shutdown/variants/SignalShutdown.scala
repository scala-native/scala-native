object Test {
  @volatile var stop = false
  @volatile var unwound = false
  @volatile var sink: AnyRef = null

  def main(args: Array[String]): Unit = {
    Runtime.getRuntime.addShutdownHook(new Thread(() => {
      stop = true
      // The interrupted thread must carry on, issue #5802
      val until = System.nanoTime() + 3000000000L
      while (!unwound && System.nanoTime() < until) Thread.sleep(5)
      println(if (unwound) "hook: unwound" else "hook: left behind")
    }))
    // Signals must not be lost while a thread allocates, issue #5802
    val busy = new Thread(() => while (true) sink = new Array[Byte](64))
    busy.setDaemon(true)
    busy.start()
    println("ready")
    while (!stop) sink = new Array[Byte](64)
    unwound = true
    Thread.sleep(Long.MaxValue)
  }
}
