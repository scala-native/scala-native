object Main {
  final class Cell(var value: Long, var next: Cell)

  private final val CellCount = 8 * 1024 * 1024 // 256 MiB of 32-byte cells
  private final val ArrayCount = 64 // and 64 MiB of 1 MiB arrays

  @volatile private var sink: AnyRef = null

  private def heapMiB(): Long = Runtime.getRuntime().totalMemory() >> 20

  // Every object starts out zeroed, also in memory given back to the OS
  private def build(seed: Long): (Cell, Array[Array[Long]]) = {
    var head: Cell = null
    var i = 0
    while (i < CellCount) {
      head = new Cell(seed + i, head)
      if (i % 8 == 0) {
        // Read before any write, unlike the fields of a cell
        val a = new Array[Long](4)
        var j = 0
        while (j < a.length) {
          assert(a(j) == 0L, s"small array at cell $i not zeroed at $j")
          a(j) = -1L
          j += 1
        }
        sink = a
      }
      i += 1
    }
    val arrays = new Array[Array[Long]](ArrayCount)
    i = 0
    while (i < ArrayCount) {
      val a = new Array[Long](128 * 1024)
      var j = 0
      while (j < a.length) {
        assert(a(j) == 0L, s"array $i not zeroed at $j")
        j += 1
      }
      java.util.Arrays.fill(a, seed + i)
      arrays(i) = a
      i += 1
    }
    (head, arrays)
  }

  private def check(live: (Cell, Array[Array[Long]]), seed: Long): Unit = {
    var cell = live._1
    var i = CellCount - 1
    while (cell != null) {
      assert(cell.value == seed + i, s"cell $i changed")
      cell = cell.next
      i -= 1
    }
    var k = 0
    while (k < ArrayCount) {
      assert(live._2(k).forall(_ == seed + k), s"array $k changed")
      k += 1
    }
  }

  private def churn(bytes: Long): Unit = {
    var i = 0L
    while (i < bytes / 32) {
      sink = new Cell(i, null)
      i += 1
    }
  }

  // Leaves no references to dead objects in the main thread's stack and
  // registers, where a single one can keep a whole list alive
  private def onNewThread(body: => Unit): Unit = {
    @volatile var error: Throwable = null
    val thread = new Thread(() =>
      try body
      catch { case e: Throwable => error = e }
    )
    thread.start()
    thread.join()
    if (error != null) throw error
  }

  // Allocation alone shrinks a heap that stays mostly free for a while
  private def churnUntilHalfOf(grown: Long): Int = {
    val deadline = System.nanoTime() + 60L * 1000000000L
    var churned = 0
    while (heapMiB() * 2 >= grown && System.nanoTime() < deadline) {
      churn(64L << 20)
      churned += 1
    }
    churned
  }

  // Released memory that is scattered between live objects does not fit a large
  // array: the heap has to grow elsewhere for it
  private def largeArrayAfterRelease(): Unit = {
    val kept = new Array[Array[Long]](64)
    onNewThread {
      // Fill the heap to its end, so that no large run is left above
      val arrays = new Array[Array[Long]](1024)
      var i = 0
      while (i < arrays.length &&
          (i < 256 || Runtime.getRuntime().freeMemory() > (4L << 20))) {
        arrays(i) = new Array[Long](128 * 1024)
        if (i % 28 == 27) kept(i / 28) = arrays(i)
        i += 1
      }
      kept(kept.length - 1) = arrays(i - 1)
    }
    val grown = heapMiB()
    churnUntilHalfOf(grown)
    val released = heapMiB()
    assert(released * 2 < grown, s"heap not released: $grown, $released MiB")
    val large = new Array[Byte](32 << 20)
    println(s"heap: $grown, $released, with a large array ${heapMiB()} MiB")
    assert(large.forall(_ == 0), "large array not zeroed")
    assert(
      kept.forall(a => a == null || a.forall(_ == 0L)),
      "kept arrays changed"
    )
  }

  // The heap size with a live set, which is garbage on return
  private def grownWithLiveSet(seed: Long): Long = {
    @volatile var grown = 0L
    onNewThread {
      check(build(seed), seed)
      grown = heapMiB()
    }
    grown
  }

  // Neither the free end of the heap nor the room above it is large enough for
  // the array, only both together
  private def largeArrayAtHeapLimit(filledMiB: Int): Unit = {
    val MiB = 1 << 20
    val kept = new Array[Array[Byte]](6)
    onNewThread {
      val live = new Array[Array[Byte]](filledMiB)
      var i = 0
      while (i < live.length) {
        live(i) = new Array[Byte](MiB)
        if (i < kept.length) {
          java.util.Arrays.fill(live(i), (i + 1).toByte)
          kept(i) = live(i)
        }
        i += 1
      }
    }
    onNewThread { System.gc(); System.gc() }
    val heap = heapMiB()
    val room = (Runtime.getRuntime().maxMemory() >> 20) - heap
    val size = room + (heap - 16) / 2
    println(s"heap: $heap of ${heap + room} MiB, allocating $size MiB")
    // Commix can fit 12 MiB in the initial heap, which does not end free
    if (filledMiB < 16 && size <= room) return
    assert(size > room, s"heap too small: $heap MiB")
    // Collections in quick succession grow a small heap
    Thread.sleep(1000)
    onNewThread {
      val large = new Array[Byte](size.toInt * MiB)
      assert(large.forall(_ == 0), "large array not zeroed")
    }
    assert(
      kept.indices.forall(i => kept(i).forall(_ == i + 1)),
      "kept arrays changed"
    )
  }

  def main(args: Array[String]): Unit =
    if (args.isEmpty) releaseAndReuse()
    else largeArrayAtHeapLimit(args(0).toInt)

  private def releaseAndReuse(): Unit = {
    onNewThread(largeArrayAfterRelease())
    val grown = grownWithLiveSet(1L)
    System.gc()
    // Commix sweeps after System.gc() returns, and releases at the sweep's end
    System.gc()
    val released = heapMiB()
    println(s"heap: grown $grown MiB, after System.gc() $released MiB")
    assert(grown >= 320, s"heap did not grow: $grown MiB")
    assert(released * 4 < grown, s"heap not released: $released MiB")

    val regrown = grownWithLiveSet(2L)
    val churned = churnUntilHalfOf(regrown)
    val shrunk = heapMiB()
    println(s"heap: regrown $regrown MiB, after $churned x 64 MiB $shrunk MiB")
    assert(shrunk * 2 < regrown, s"heap did not shrink: $shrunk MiB")
  }
}
