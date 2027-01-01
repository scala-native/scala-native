import java.net.URL
import java.util.Collections

import scala.io.Source

object Main {
  def read(url: URL): String =
    Source.fromInputStream(url.openStream()).mkString

  def main(args: Array[String]): Unit = {
    val loader = getClass().getClassLoader()
    val urls = Collections
      .list(loader.getResources("repeated.txt"))
      .toArray(Array.empty[URL])
      .toList

    val contents = urls.map(read)
    assert(contents.head == "I", s"own copy should be first: $contents")
    assert(
      contents.sorted == List("A", "B", "I"),
      s"every copy should be embedded: $contents"
    )

    assert(urls.head == loader.getResource("repeated.txt"))
    assert(urls.head.toString == "resource:/repeated.txt")
    assert(urls.map(_.toString).distinct.size == 3, s"same URLs: $urls")
    for (a <- urls; b <- urls if a ne b) assert(a != b, s"$a == $b")
    assert(urls.map(u => read(new URL(u.toString))) == contents)
    assert(urls.map(u => read(u.toURI().toURL())) == contents)
    urls.foreach(u => assert(read(new URL(u, "a-res")) == "a-resource"))

    val stream = getClass().getResourceAsStream("/repeated.txt")
    assert(Source.fromInputStream(stream).mkString == "I")
  }
}
