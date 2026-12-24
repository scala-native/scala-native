package scala.scalanative.codegen

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files

import org.junit.Assert._
import org.junit.Test

/** `!tbaa` and `!range` metadata of field and array accesses. */
class AccessMetadataTest extends CodeGenSpec {

  private val source = Map(
    "Main.scala" ->
      """|import scala.scalanative.runtime.{Intrinsics, RawPtr}
         |class Box { var n: Int = 0 }
         |object Main {
         |  @noinline def touch(box: Box, a: Array[Double], b: Array[Int], p: RawPtr): Int = {
         |    a(0) = 1.0
         |    b(0) = 2
         |    box.n = 3
         |    Intrinsics.storeInt(p, 4)
         |    a.length + b.length
         |  }
         |  def main(args: Array[String]): Unit = {
         |    val p = Intrinsics.castLongToRawPtr(args.length.toLong)
         |    println(touch(new Box, new Array[Double](1), new Array[Int](1), p))
         |  }
         |}""".stripMargin
  )

  /** The instructions of `Main.touch` and the metadata of its module. */
  private def touch: (Seq[String], Map[String, String]) =
    codegen("Main", source, _.withMultithreading(true)) {
      case (_, _, outfiles) =>
        val module = outfiles
          .map(p => new String(Files.readAllBytes(p), UTF_8))
          .find(_.contains("touch"))
          .getOrElse(throw new AssertionError("Main.touch not found"))
        val lines = module.linesIterator.toVector
        val body = lines
          .dropWhile(l => !(l.startsWith("define") && l.contains("touch")))
          .takeWhile(_ != "}")
        val Node = """(![0-9]+) = (?:distinct )?(!\{.*\})""".r
        val nodes = lines.collect { case Node(id, node) => id -> node }.toMap
        (body, nodes)
    }

  private def attached(inst: String, kind: String): Option[String] =
    s"""!$kind (![0-9]+)""".r.findFirstMatchIn(inst).map(_.group(1))

  /** The name of the type of a TBAA access tag. */
  private def tbaaType(tag: String, nodes: Map[String, String]): String = {
    val typeNode =
      """!\{(![0-9]+),""".r.findFirstMatchIn(nodes(tag)).get.group(1)
    """!"([^"]*)"""".r.findFirstMatchIn(nodes(typeNode)).get.group(1)
  }

  @Test def tagsFieldAndArrayAccesses(): Unit = {
    val (body, nodes) = touch
    def tbaaOf(p: String => Boolean): Set[String] =
      body.filter(p).flatMap(attached(_, "tbaa")).map(tbaaType(_, nodes)).toSet

    assertEquals(Set("element double"), tbaaOf(_.contains("store double")))
    assertEquals(
      Set("element i32", "field i32"),
      tbaaOf(l => l.contains("store i32") && l.contains("!tbaa"))
    )
    val lengths =
      body.filter(l => l.contains("load i32") && l.contains("!range"))
    // `a.length`, `b.length` and the bounds checks of `a(0)` and `b(0)`
    assertEquals(4, lengths.size)
    for (length <- lengths) {
      assertEquals(Set("array length i32"), tbaaOf(_ == length))
      assertEquals(
        "!{i32 0, i32 -2147483648}",
        nodes(attached(length, "range").get)
      )
    }
    // The store through a pointer may alias anything
    val raw = body.filter(l => l.contains("store") && l.contains("i32 4,"))
    assertEquals(1, raw.size)
    assertEquals(None, attached(raw.head, "tbaa"))
  }
}
