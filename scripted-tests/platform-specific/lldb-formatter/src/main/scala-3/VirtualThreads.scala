import java.util.concurrent.CountDownLatch

object VirtualThreads {

  /** Starts virtual threads that park, a few frames deep, until `latch` is
   *  released. The second one holds `lock` meanwhile.
   */
  def start(latch: CountDownLatch, lock: Object, n: Int): Seq[Thread] = {
    def park(): Unit = Test.sink(Test.parkedDeep(latch, n))
    Seq(
      Thread.ofVirtual().name("virtual-a").start(() => park()),
      Thread
        .ofVirtual()
        .name("virtual-b")
        .start(() => lock.synchronized(park()))
    )
  }

  /** Starts a virtual thread that holds `lock` and stays mounted until `latch`
   *  is released; returns once it has the lock.
   */
  def startMounted(latch: CountDownLatch, lock: Object): Option[Thread] = {
    val locked = new CountDownLatch(1)
    val thread = Thread
      .ofVirtual()
      .name("virtual-mounted")
      .start(() =>
        lock.synchronized {
          locked.countDown()
          while (latch.getCount() > 0) Thread.onSpinWait()
        }
      )
    locked.await()
    Some(thread)
  }
}
