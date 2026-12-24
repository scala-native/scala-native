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
      val cell = new Cell(0L, head)
      assert(cell.value == 0L, s"cell $i not zeroed")
      cell.value = seed + i
      head = cell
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

  def main(args: Array[String]): Unit = {
    var live = build(1L)
    check(live, 1L)
    val grown = heapMiB()
    live = null
    System.gc()
    // Commix sweeps after System.gc() returns, and releases at the sweep's end
    System.gc()
    val released = heapMiB()
    println(s"heap: grown $grown MiB, after System.gc() $released MiB")
    assert(grown >= 320, s"heap did not grow: $grown MiB")
    assert(released * 4 < grown, s"heap not released: $released MiB")

    live = build(2L)
    check(live, 2L)
    val regrown = heapMiB()
    live = null
    // Allocation alone shrinks a heap that stays mostly free for a while
    val deadline = System.nanoTime() + 60L * 1000000000L
    var churned = 0
    while (heapMiB() * 2 >= regrown && System.nanoTime() < deadline) {
      churn(64L << 20)
      churned += 1
    }
    val shrunk = heapMiB()
    println(s"heap: regrown $regrown MiB, after $churned x 64 MiB $shrunk MiB")
    assert(shrunk * 2 < regrown, s"heap did not shrink: $shrunk MiB")
  }
}
