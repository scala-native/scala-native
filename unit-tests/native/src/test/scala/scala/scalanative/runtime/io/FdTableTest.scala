package scala.scalanative.runtime.io

import org.junit.Assert._
import org.junit.Test

class FdTableTest {
  @Test def holdsSparseDescriptors(): Unit = {
    val table = new FdTable[String]
    val fds = List(0, 3, 255, 256, 120004, 1 << 20)
    fds.foreach(fd => assertNull(table(fd)))
    fds.foreach(fd => table(fd) = fd.toString)
    fds.foreach(fd => assertEquals(fd.toString, table(fd)))
    List(1, 257, 120000, 1 << 21, Int.MaxValue, -1)
      .foreach(fd => assertNull(table(fd)))
  }

  @Test def visitsAndClearsValues(): Unit = {
    val table = new FdTable[String]
    List(7, 300, 5000).foreach(fd => table(fd) = fd.toString)
    table(300) = null
    table(9000) = null

    var seen = List.empty[(Int, String)]
    table.foreach { (fd, value) =>
      seen ::= ((fd, value))
      table(fd) = null
    }
    assertEquals(List(7 -> "7", 5000 -> "5000"), seen.reverse)
    table.foreach((fd, _) => fail(s"$fd is still set"))
  }
}
