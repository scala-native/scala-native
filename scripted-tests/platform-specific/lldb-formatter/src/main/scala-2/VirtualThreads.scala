import java.util.concurrent.CountDownLatch

object VirtualThreads {

  /** Virtual threads need Scala 3: a program using them does not link. */
  def start(latch: CountDownLatch, lock: Object, n: Int): Seq[Thread] = Nil

  def startMounted(latch: CountDownLatch, lock: Object): Option[Thread] = None
}
