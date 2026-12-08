import java.util.concurrent.CountDownLatch

object VirtualThreads {

  /** Starts virtual threads that park, a few frames deep, until `latch` is
   *  released.
   */
  def start(latch: CountDownLatch, n: Int): Seq[Thread] =
    Seq("virtual-a", "virtual-b").map { name =>
      Thread
        .ofVirtual()
        .name(name)
        .start(() => Test.sink(Test.parkedDeep(latch, n)))
    }
}
