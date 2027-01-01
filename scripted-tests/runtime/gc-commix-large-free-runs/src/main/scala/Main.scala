import java.lang.management.ManagementFactory

object Main {
  private final val KiB = 1024

  // Allocates until OutOfMemoryError
  private def fill(size: Int, max: Int): Array[Array[Byte]] = {
    val arrays = new Array[Array[Byte]](max)
    var i = 0
    try {
      while (i < max) {
        arrays(i) = new Array[Byte](size)
        i += 1
      }
    } catch { case _: OutOfMemoryError => () }
    arrays
  }

  // Leaves no references to dead objects in the main thread's stack and
  // registers
  private def onNewThread(body: => Unit): Unit = {
    val thread = new Thread(() => body)
    thread.start()
    thread.join()
  }

  private def collections(): Long = {
    var count = 0L
    ManagementFactory
      .getGarbageCollectorMXBeans()
      .forEach(bean => count += bean.getCollectionCount())
    count
  }

  def main(args: Array[String]): Unit = {
    val kept = new Array[Array[Byte]](100)
    onNewThread {
      // 17 blocks of 32 KiB each: gaps of 102 blocks between the kept ones
      val arrays = fill(512 * KiB, kept.length * 7)
      var i = 0
      while (i < kept.length) {
        kept(i) = arrays(i * 7)
        i += 1
      }
    }
    // A collection is counted when its concurrent sweep ends. During a sweep an
    // array could also get a gap that is just being put together.
    val swept = collections() + 1
    System.gc()
    while (collections() < swept) Thread.sleep(1)

    val gaps = kept.count(_ != null) - 1
    assert(gaps >= 50, s"heap not filled, $gaps gaps")
    // Not all, some gaps may be shorter where the heap grew
    val count = gaps * 3 / 4
    val before = collections()
    @volatile var allocated = 0
    onNewThread {
      // 79 blocks: more than the 64 a gap was split into
      allocated = fill(2500 * KiB, count).count(_ != null)
    }
    val collected = collections() - before
    println(s"$allocated of $count large arrays, $collected collections")
    assert(allocated == count, "gaps not used")
    assert(collected == 0, "gaps found only while sweeping")
  }
}
