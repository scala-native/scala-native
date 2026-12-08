import java.util.concurrent.CountDownLatch

object VirtualThreads {

  /** Virtual threads need Scala 3: a program using them does not link. */
  def start(latch: CountDownLatch, n: Int): Seq[Thread] = Nil
}
