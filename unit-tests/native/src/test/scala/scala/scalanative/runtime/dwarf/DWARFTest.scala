package scala.scalanative.runtime.dwarf

import java.nio.file.Files

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.unsigned._

class DWARFTest {
  private val abbrevs = Array[Byte](
    1, 0x11, 1, // compile unit with children
    0x03, 0x0e, 0, 0, // name: strp
    2, 0x2e, 0, // subprogram
    0x03, 0x0e, 0x3b, 0x0b, 0x11, 0x01, 0x12, 0x06, 0,
    0, // name: strp, decl_line: data1, low_pc: addr, high_pc: data4
    3, 0x2e, 0, // subprogram with an unknown form
    0x03, 0x7f, 0, 0, //
    0
  )

  private def int32(value: Int): Array[Byte] =
    Array.tabulate(4)(i => (value >>> (i * 8)).toByte)

  private def unit(version: Int)(dies: Byte*): Array[Byte] = {
    val content = Array[Byte](version.toByte, 0) ++ int32(0) ++
      Array[Byte](8) ++ dies
    int32(content.length) ++ content
  }

  private def subprogram(lowPC: Int): Seq[Byte] =
    Seq[Byte](1, 0, 0, 0, 0, 2, 0, 0, 0, 0, 7) ++
      int32(lowPC) ++ int32(0) ++ int32(16) ++ Seq[Byte](0)

  private def parse(info: Array[Byte]): Seq[Long] = {
    val path = Files.createTempFile("dwarf", ".bin")
    path.toFile.deleteOnExit()
    Files.write(path, abbrevs ++ info)
    implicit val file: BinaryFile = new BinaryFile(path.toFile)
    DWARF
      .parse(
        DWARF.Section(abbrevs.length.toUInt, info.length.toLong),
        DWARF.Section(0.toUInt, abbrevs.length.toLong)
      )
      .map(_.lowPC)
      .toSeq
  }

  @Test def skipsUnsupportedAndDamagedUnits(): Unit = {
    val valid1 = unit(version = 4)(subprogram(0x100): _*)
    val valid2 = unit(version = 4)(subprogram(0x200): _*)
    assertEquals(Seq(0x100L, 0x200L), parse(valid1 ++ valid2))

    Seq(
      "version 5" -> unit(version = 5)(1, 8, 0, 0, 0, 0, 127),
      "unknown version" -> unit(version = 77)(1, 2, 3),
      "unknown form" -> unit(version = 4)(3, 1, 2, 3)
    ).foreach {
      case (name, unsupported) =>
        assertEquals(
          name,
          Seq(0x100L, 0x200L),
          parse(valid1 ++ unsupported ++ valid2)
        )
    }
  }

  @Test def readsTheUnitsBeforeDamagedLength(): Unit = {
    val valid = unit(version = 4)(subprogram(0x100): _*)
    for (length <- 0 until valid.length)
      assertEquals(
        s"length $length",
        Seq(0x100L),
        parse(valid ++ valid.take(length))
      )
    // 64-bit format with a negative length
    val negative = Array.fill[Byte](12)(-1)
    assertEquals(Seq(0x100L), parse(valid ++ negative ++ valid))
  }
}
