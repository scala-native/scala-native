package scala.scalanative
package codegen

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.linker.Class

/** Atomic operations need 64-bit values to be 8-byte aligned. */
class LongAlignmentTest extends CodeGenSpec {

  private val sources = Map(
    "Main.scala" ->
      """|import scala.scalanative.unsafe._
         |import scala.scalanative.annotation.align
         |import scala.scalanative.concurrent.atomic._
         |
         |class Base { var long = 1L; var byte: Byte = 1 }
         |class Holder extends Base {
         |  var double = 1.0
         |  var ref: AnyRef = this
         |  var last = 2L
         |  var int = 1
         |}
         |class Aligned { @align(8) var int = 1; var long = 1L }
         |
         |object Main {
         |  @noinline def slot(value: Long): Long = {
         |    val ptr = stackalloc[Long]()
         |    (!ptr).atomic.fetchAdd(value)
         |  }
         |  def main(args: Array[String]): Unit = {
         |    val h = new Holder
         |    val a = new Aligned
         |    h.byte = args.length.toByte
         |    h.int = args.length
         |    h.ref = args
         |    a.int = args.length
         |    println(List[Any](h.long))
         |    println(h.long + h.byte + h.double + h.last + h.int + a.int + a.long + slot(h.last) + h.ref.##)
         |  }
         |}""".stripMargin
  )

  private def check(triple: String, multithreading: Boolean): Unit =
    codegen(
      entry = "Main",
      sources = sources,
      setupConfig = _.withTargetTriple(triple)
        .withMultithreading(multithreading)
        .withOptimize(false)
    ) {
      case (config, analysis, outfiles) =>
        implicit val platform: PlatformInfo = PlatformInfo(config)
        implicit val meta: Metadata = new Metadata(analysis, config, Nil)
        val clue = s"$triple, multithreading=$multithreading"

        for (name <- Seq("Base", "Holder", "Aligned")) {
          val cls = analysis.infos(nir.Global.Top(name)).asInstanceOf[Class]
          val layout = meta.layout(cls)
          val offsets = layout.layout.fieldOffsets
          assertEquals(clue, layout.entries.size, offsets.size)
          layout.entries.zip(offsets).foreach {
            case (field, offset) =>
              val alignment = MemoryLayout.sizeOf(field.ty)
              assertEquals(s"$clue, ${field.name.show}", 0, offset % alignment)
          }
          assertEquals(s"$clue, size of $name", 0, layout.size % 8)
          // LLVM places the fields by the ABI alignment
          assertEquals(
            s"$clue, LLVM layout of $name",
            layout.layout.tys.map(_.offset),
            MemoryLayout(layout.struct.tys).tys.map(_.offset)
          )
        }
        assertEquals(clue, 0, meta.layouts.ArrayHeader.size % 8)

        meta.boxCaches.foreach {
          case (cls, cache) =>
            assertEquals(
              s"$clue, static box of ${cls.name.show}",
              meta.layout(cls).layout.tys.last.offset,
              MemoryLayout(
                Lower.cachedBox(cls, cache.min).values.map(_.ty)
              ).tys.last.offset
            )
        }
        assertTrue(
          clue,
          meta.boxCaches.exists(_._1.name == nir.Global.Top("java.lang.Long"))
        )

        val ir = emittedIr(outfiles)
        val longCache = Lower
          .BoxCaches(nir.Global.Top("java.lang.Long"))
          .name
          .mangle
        val cache = ir.linesIterator
          .find { line =>
            line.contains("_S" + longCache + "\" = ") && !line.contains(
              " external "
            )
          }
          .getOrElse("")
        assertTrue(s"$clue\n$cache", cache.contains(", align 8"))

        val start = ir.indexOf("""define hidden i64 @"_SM5Main$D4slot""")
        assertTrue(clue, start >= 0)
        val slot = ir.substring(start, ir.indexOf("\n}\n", start))
        assertTrue(s"$clue\n$slot", slot.contains("alloca i64, i32 1, align 8"))
    }

  @Test def x86(): Unit = {
    check("i686-unknown-linux-gnu", multithreading = true)
    check("i686-unknown-linux-gnu", multithreading = false)
  }

  @Test def arm(): Unit = {
    check("armv7a-unknown-linux-gnueabihf", multithreading = true)
    check("armv7a-unknown-linux-gnueabihf", multithreading = false)
  }
}
