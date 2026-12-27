package scala.scalanative.runtime.dwarf

import java.nio.file.Files

import org.junit.Assert._
import org.junit.Test

class DWARFTest {
  private def u8(values: Int*): Array[Byte] = values.map(_.toByte).toArray
  private def u16(value: Int): Array[Byte] = u8(value, value >>> 8)
  private def u32(value: Int): Array[Byte] =
    Array.tabulate(4)(i => (value >>> (i * 8)).toByte)
  private def u64(value: Int): Array[Byte] = u32(value) ++ u32(0)
  private def cString(value: String): Array[Byte] =
    value.getBytes("ASCII") ++ u8(0)

  private val abbrevs =
    // 1: compile unit: name string, low_pc addr, stmt_list sec_offset
    u8(1, 0x11, 1, 0x03, 0x08, 0x11, 0x01, 0x10, 0x17, 0, 0) ++
      // 2: subprogram with children: linkage_name strp, decl_file data1,
      // decl_line data1, low_pc addr, high_pc data4
      u8(2, 0x2e, 1, 0x6e, 0x0e, 0x3a, 0x0b, 0x3b, 0x0b, 0x11, 0x01) ++
      u8(0x12, 0x06, 0, 0) ++
      // 3: inlined subroutine: ranges sec_offset, call_file data1, call_line
      // data1
      u8(3, 0x1d, 0, 0x55, 0x17, 0x58, 0x0b, 0x59, 0x0b, 0, 0) ++
      // 4: out-of-line copy of 2: abstract_origin ref4, low_pc addr, high_pc
      // addr
      u8(4, 0x2e, 0, 0x31, 0x13, 0x11, 0x01, 0x12, 0x01, 0, 0) ++
      // 5: subprogram: a form that does not exist
      u8(5, 0x2e, 0, 0x03, 0x7f, 0, 0) ++
      // 6: subprogram: low_pc addr, high_pc data4, name string
      u8(6, 0x2e, 0, 0x11, 0x01, 0x12, 0x06, 0x03, 0x08, 0, 0) ++
      u8(0)

  private val strings = cString("other") ++ cString("method")
  private val methodName = 6

  // [0x1010, 0x1014) and [0x1020, 0x1024) relative to the unit at 0x1000
  private val ranges =
    u64(0x10) ++ u64(0x14) ++ u64(0x20) ++ u64(0x24) ++ u64(0) ++ u64(0)

  private def withLength(content: Array[Byte]): Array[Byte] =
    u32(content.length) ++ content

  private def unit(version: Int = 4)(entries: Array[Byte]): Array[Byte] =
    withLength(u16(version) ++ u32(0) ++ u8(8) ++ entries)

  // Declared at line 7 of file 1, spans 0x100 bytes
  private val methodEntry = 11 + 1 + 7 + 8 + 4
  private def method(lowPC: Int, name: Int = methodName): Array[Byte] =
    u8(1) ++ cString("A.file") ++ u64(0x1000) ++ u32(0) ++
      u8(2) ++ u32(name) ++ u8(1, 7) ++ u64(lowPC) ++ u32(0x100) ++
      u8(3) ++ u32(0) ++ u8(1, 30) ++
      u8(0) ++
      u8(4) ++ u32(methodEntry) ++ u64(lowPC + 0x100) ++ u64(lowPC + 0x200) ++
      u8(0)

  // Line base -3, line range 12, opcode base 10
  private def lines(version: Int)(program: Array[Byte]): Array[Byte] = {
    val header =
      u8(1) ++ (if (version >= 4) u8(1) else u8()) ++ u8(1, -3, 12, 10) ++
        u8(0, 1, 1, 1, 1, 0, 0, 0, 1) ++ u8(0) ++
        cString("A.file") ++ u8(0, 0, 0) ++ u8(0)
    withLength(u16(version) ++ u32(header.length) ++ header ++ program)
  }

  private def setAddress(address: Int) = u8(0, 9, 2) ++ u64(address)
  private val endSequence = u8(0, 1, 1)
  private def special(address: Int, line: Int) =
    u8((line + 3) + 12 * address + 10)

  private val program =
    // Another sequence, which starts above the method
    setAddress(0x9000) ++ u8(3, 40, 1) ++ u8(2, 16) ++ endSequence ++
      setAddress(0x1000) ++
      u8(3, 9, 1) ++ // line 10 at 0x1000
      special(address = 4, line = 1) ++ // line 11 at 0x1004
      u8(3, 0x7f, 2, 4, 1) ++ // line 10 at 0x1008
      u8(8) ++ special(address = 0, line = 2) ++ // line 12 at 0x101c
      u8(9) ++ u16(0x24) ++ u8(4, 2, 1) ++ // file 2 at 0x1040
      u8(4, 1, 3, 116, 2, 16, 1) ++ // line 0 at 0x1050
      u8(3, 20, 2, 16, 1) ++ // line 20 at 0x1060
      u8(2) ++ u8(0xa0, 1) ++ endSequence // to 0x1100

  // The positions of the addresses
  private def describe(
      info: Array[Byte],
      line: Array[Byte],
      str: Array[Byte] = strings,
      abbrevsSize: Int = abbrevs.length
  )(addresses: Int*): Seq[String] = {
    val path = Files.createTempFile("dwarf", ".bin")
    val contents = Seq(abbrevs, str, ranges, line, info)
    Files.write(path, contents.flatten.toArray)
    val sections = contents.zip(contents.scanLeft(0L)(_ + _.length)).map {
      case (content, offset) => DWARF.Section(offset, content.length.toLong)
    }
    val file = new BinaryFile(path.toFile)
    val debugInfo = DWARF.parse(
      file,
      DWARF.Sections(
        abbrev = sections(0).copy(size = abbrevsSize.toLong),
        str = sections(1),
        ranges = Some(sections(2)),
        line = Some(sections(3)),
        info = sections(4)
      )
    )
    try
      addresses.map { address =>
        val position = debugInfo.positionOf(address.toLong)
        if (position == null) "none"
        else {
          val name =
            if (position.linkageName == null) "unnamed"
            else new String(position.linkageName.takeWhile(_ != 0))
          s"$name(${position.filename}:${position.line})"
        }
      }
    finally {
      file.close()
      Files.delete(path)
    }
  }

  @Test def findsLineOfInstruction(): Unit = {
    val expected = Seq(
      0x1000 -> 10,
      0x1003 -> 10,
      0x1004 -> 11,
      0x1008 -> 10,
      0x101c -> 12,
      0x1060 -> 20,
      0x10ff -> 20,
      // Inlined, called at line 30
      0x1010 -> 30,
      0x1023 -> 30,
      0x1024 -> 12,
      // In another file, and without a line: the declaration
      0x1040 -> 7,
      0x1050 -> 7,
      // The copy, which has no rows
      0x1100 -> 7,
      0x11ff -> 7
    )
    for (version <- 2 to 4) {
      val positions =
        describe(unit()(method(0x1000)), lines(version)(program))(
          Seq(0xfff, 0x1200) ++ expected.map(_._1): _*
        )
      assertEquals(
        s"version $version",
        Seq("none", "none") ++ expected.map(e => s"method(A.file:${e._2})"),
        positions
      )
    }
  }

  @Test def interruptDoesNotCloseFile(): Unit = {
    Thread.currentThread().interrupt()
    val positions =
      try
        describe(unit()(method(0x1000)), lines(4)(program))(0x1000, 0x1010)
      finally assertTrue(Thread.interrupted())
    assertEquals(Seq("method(A.file:10)", "method(A.file:30)"), positions)
  }

  @Test def skipsUnsupportedAndDamagedUnits(): Unit =
    Seq(
      "version 5" -> unit(version = 5)(u8(1, 8, 0, 0, 0, 0, 127)),
      "unknown version" -> unit(version = 77)(u8(1, 2, 3)),
      "unknown form" -> unit()(u8(5, 1, 2, 3)),
      "unknown abbreviation" -> unit()(u8(99, 1, 2, 3)),
      "too short" -> withLength(u8(4))
    ).foreach {
      case (name, unsupported) =>
        val info =
          unit()(method(0x1000)) ++ unsupported ++ unit()(method(0x5000))
        assertEquals(
          name,
          Seq("method(A.file:10)", "method(A.file:7)"),
          describe(info, lines(4)(program))(0x1000, 0x5000)
        )
    }

  @Test def ignoresEntriesOfDamagedUnit(): Unit = {
    // [0x1040, 0x1048), inside of the method in the other unit
    val entry = u8(2) ++ u32(methodName) ++ u8(1, 7) ++ u64(0x1040) ++ u32(8)
    val info = unit()(method(0x1000)) ++ unit()(entry ++ u8(99))
    assertEquals(
      Seq("method(A.file:7)", "method(A.file:20)"),
      describe(info, lines(4)(program))(0x1040, 0x1060)
    )
  }

  @Test def ignoresNameOutsideOfStrings(): Unit =
    Seq(strings.length, strings.length + 8, -1).foreach { name =>
      assertEquals(
        s"offset $name",
        Seq("unnamed(A.file:10)"),
        describe(unit()(method(0x1000, name)), lines(4)(program))(0x1000)
      )
    }

  @Test def endsNameWithItsSectionOrUnit(): Unit = {
    val unterminated =
      unit()(u8(6) ++ u64(0x5000) ++ u32(0x10) ++ "inline".getBytes())
    val other = unit()(method(0x1000))
    Seq(unterminated ++ other, other ++ unterminated).foreach { info =>
      assertEquals(
        Seq("inline(null:0)", "method(A.file:7)"),
        describe(info, lines(4)(program), strings.init)(0x5000, 0x1040)
      )
    }
  }

  @Test def ignoresAbbreviationsPastTheirSection(): Unit =
    for (size <- abbrevs.indices)
      assertEquals(
        s"size $size",
        Seq("none"),
        describe(
          unit()(method(0x1000)),
          lines(4)(program),
          abbrevsSize = size
        )(0x1000)
      )

  @Test def ignoresLinesWithWrongHeaderLength(): Unit = {
    // From the last operand count, which is a copy opcode there, the start of
    // the file name is an extended opcode that ends between the no-ops
    val line = lines(4)(
      u8(3, 9) ++ Array.fill[Byte](60)(6) ++ setAddress(0x1000) ++
        u8(1, 2, 16) ++ endSequence
    )
    val info = unit()(method(0x1000))
    val headerLength = 6
    val lastOperandCount = 14
    Seq(
      line(headerLength).toInt -> 10,
      lastOperandCount -> 7,
      0 -> 7,
      line.length -> 7,
      -1 -> 7
    ).foreach {
      case (length, expected) =>
        assertEquals(
          s"header length $length",
          Seq(s"method(A.file:$expected)"),
          describe(info, line.patch(headerLength, u32(length), 4))(0x1000)
        )
    }
  }

  @Test def fallsBackToDeclaration(): Unit =
    Seq(
      "version 5" -> lines(5)(program),
      "no line range" -> lines(4)(program).updated(14, 0.toByte),
      "truncated" -> lines(4)(program).take(40),
      "empty" -> u8()
    ).foreach {
      case (name, line) =>
        assertEquals(
          name,
          Seq("method(A.file:7)"),
          describe(unit()(method(0x1000)), line)(0x1000)
        )
    }

  @Test def damageDoesNotThrow(): Unit = {
    val info = unit()(method(0x1000))
    val line = lines(4)(program)
    def check(info: Array[Byte], line: Array[Byte]): Unit =
      describe(info, line)(0x1000, 0x1010, 0x1040, 0x1100)

    for (length <- 0 until info.length) check(info.take(length), line)
    for (value <- Seq(0, 0xff).map(_.toByte)) {
      for (idx <- 0 until info.length) check(info.updated(idx, value), line)
      for (idx <- 0 until line.length) check(info, line.updated(idx, value))
    }
  }
}
