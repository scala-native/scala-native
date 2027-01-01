import scala.io.Source

object Main {
  def main(args: Array[String]): Unit = {
    val content =
      Source.fromInputStream(getClass().getResourceAsStream("/repeated.txt"))
    val lines = content.getLines().toList
    assert(lines.head == "J", s"own copy should be first: $lines")
    assert(lines.sorted == List("A", "B", "J"), s"unexpected content: $lines")

    val urls = getClass().getClassLoader().getResources("repeated.txt")
    urls.nextElement()
    assert(!urls.hasMoreElements(), "there should be a single merged resource")
  }
}
