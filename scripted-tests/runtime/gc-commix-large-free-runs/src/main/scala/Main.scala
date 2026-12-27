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
    // Commix sweeps after System.gc() returns, the second one waits for it
    System.gc()
    System.gc()

    val gaps = kept.count(_ != null) - 1
    @volatile var allocated = 0
    onNewThread {
      // 79 blocks: more than the 64 a gap was split into
      allocated = fill(2500 * KiB, 200).count(_ != null)
    }
    println(s"$allocated large arrays, $gaps gaps")
    assert(gaps >= 50, s"heap not filled, $gaps gaps")
    // Some gaps may not form where the heap grew
    assert(
      allocated >= gaps * 9 / 10,
      s"only $allocated large arrays in $gaps gaps"
    )
  }
}
