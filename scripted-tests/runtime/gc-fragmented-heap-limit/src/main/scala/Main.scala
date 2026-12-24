object Main {
  private final val Survivors = 60000
  // 16 + 72 * 8 = 592 bytes: three 256-byte lines
  private final val MediumLongs = 72
  private final val MediumBytes = 512L * 1024 * 1024

  @volatile private var sink: AnyRef = null

  def main(args: Array[String]): Unit = {
    // Console allocates an 8 KiB buffer, a large object, which needs a wholly
    // free block: take it before there are none.
    println("start")
    // Small survivors, replaced in random order, end up spread over every
    // block: each keeps a 256-byte line alive, 15 MiB of the 64 MiB heap.
    val keep = new Array[AnyRef](Survivors)
    var seed = 42L
    var i = 0
    while (i < Survivors * 48) {
      val o = new Array[Byte](40)
      if ((i & 15) == 0) {
        seed = seed * 6364136223846793005L + 1442695040888963407L
        keep(((seed >>> 33) % Survivors).toInt) = o
      }
      i += 1
    }
    val count = MediumBytes / (16 + MediumLongs * 8)
    var j = 0L
    var sum = 0L
    while (j < count) {
      val a = new Array[Long](MediumLongs)
      a(0) = j
      sum += a(0) & 1
      if ((j & 1023) == 0) sink = a
      j += 1
    }
    if (sum != count / 2) throw new AssertionError(s"checksum $sum")
    println(s"allocated $count medium arrays, ${keep.count(_ != null)} kept")
  }
}
