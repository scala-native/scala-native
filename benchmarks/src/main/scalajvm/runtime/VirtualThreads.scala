package runtime

object VirtualThreads:
  def run(body: () => Unit): Unit =
    Thread.ofVirtual().start(() => body()).join()
