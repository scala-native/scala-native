package org.scalanative.testsuite.javalib.util.zip

import java.io.{
  ByteArrayInputStream, ByteArrayOutputStream, EOFException, IOException
}
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.zip._

import org.junit.Assert._
import org.junit.Assume.assumeFalse
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform.{
  executingInJVM, executingInJVMOnLowerThanJDK
}

/* Archives built byte by byte, following the PKWARE APPNOTE.TXT layouts of
 * the local file header, the central directory file header, the end of
 * central directory record and their ZIP64 counterparts (4.3.14 - 4.3.16,
 * 4.5.3).
 */
object ZipArchiveLayoutTest {
  final val LocalSig = 0x04034b50L
  final val CentralSig = 0x02014b50L
  final val EndSig = 0x06054b50L
  final val Zip64EndSig = 0x06064b50L
  final val Zip64LocatorSig = 0x07064b50L
  final val DataDescriptorSig = 0x08074b50L
  final val Zip64ExtraTag = 0x0001

  final val Max16 = 0xffff
  final val Max32 = 0xffffffffL

  class LEWriter {
    private val out = new ByteArrayOutputStream()

    def u8(v: Int): LEWriter = { out.write(v & 0xff); this }
    def u16(v: Int): LEWriter = u8(v).u8(v >>> 8)
    def u32(v: Long): LEWriter =
      u16((v & 0xffff).toInt).u16(((v >>> 16) & 0xffff).toInt)
    def u64(v: Long): LEWriter = u32(v & Max32).u32(v >>> 32)
    def bytes(b: Array[Byte]): LEWriter = { out.write(b, 0, b.length); this }

    def position: Long = out.size().toLong
    def toByteArray(): Array[Byte] = out.toByteArray()
  }

  def extraField(tag: Int)(body: LEWriter => Unit): Array[Byte] = {
    val data = new LEWriter
    body(data)
    val bytes = data.toByteArray()
    new LEWriter().u16(tag).u16(bytes.length).bytes(bytes).toByteArray()
  }

  def ascii(s: String): Array[Byte] = s.getBytes(StandardCharsets.US_ASCII)

  def crcOf(data: Array[Byte]): Long = {
    val crc = new CRC32()
    crc.update(data, 0, data.length)
    crc.getValue()
  }

  def deflate(data: Array[Byte]): Array[Byte] = {
    val deflater = new Deflater(Deflater.DEFAULT_COMPRESSION, true)
    try {
      deflater.setInput(data)
      deflater.finish()
      val out = new ByteArrayOutputStream()
      val buf = new Array[Byte](1024)
      while (!deflater.finished()) {
        val n = deflater.deflate(buf)
        out.write(buf, 0, n)
      }
      out.toByteArray()
    } finally deflater.end()
  }

  def localHeader(
      w: LEWriter,
      version: Int,
      flags: Int,
      method: Int,
      crc: Long,
      compressedSize: Long,
      size: Long,
      name: Array[Byte],
      extra: Array[Byte]
  ): Unit = {
    w.u32(LocalSig)
      .u16(version)
      .u16(flags)
      .u16(method)
      .u16(0) // time
      .u16(0x21) // date: 1980-01-01
      .u32(crc)
      .u32(compressedSize)
      .u32(size)
      .u16(name.length)
      .u16(extra.length)
      .bytes(name)
      .bytes(extra)
  }

  def centralHeader(
      w: LEWriter,
      version: Int,
      flags: Int,
      method: Int,
      crc: Long,
      compressedSize: Long,
      size: Long,
      name: Array[Byte],
      extra: Array[Byte],
      localHeaderOffset: Long
  ): Unit = {
    w.u32(CentralSig)
      .u16(version) // version made by
      .u16(version) // version needed to extract
      .u16(flags)
      .u16(method)
      .u16(0) // time
      .u16(0x21) // date: 1980-01-01
      .u32(crc)
      .u32(compressedSize)
      .u32(size)
      .u16(name.length)
      .u16(extra.length)
      .u16(0) // comment length
      .u16(0) // disk number start
      .u16(0) // internal attributes
      .u32(0) // external attributes
      .u32(localHeaderOffset)
      .bytes(name)
      .bytes(extra)
  }

  def endRecord(
      w: LEWriter,
      entries: Int,
      centralDirSize: Long,
      centralDirOffset: Long,
      comment: Array[Byte] = new Array[Byte](0)
  ): Unit = {
    w.u32(EndSig)
      .u16(0) // number of this disk
      .u16(0) // disk with the central directory
      .u16(entries)
      .u16(entries)
      .u32(centralDirSize)
      .u32(centralDirOffset)
      .u16(comment.length)
      .bytes(comment)
  }

  def zip64EndRecordAndLocator(
      w: LEWriter,
      entries: Long,
      centralDirSize: Long,
      centralDirOffset: Long
  ): Unit = {
    val recordOffset = w.position
    w.u32(Zip64EndSig)
      .u64(44) // size of the remaining record
      .u16(45) // version made by
      .u16(45) // version needed to extract
      .u32(0) // number of this disk
      .u32(0) // disk with the central directory
      .u64(entries)
      .u64(entries)
      .u64(centralDirSize)
      .u64(centralDirOffset)
    w.u32(Zip64LocatorSig)
      .u32(0) // disk with the zip64 end record
      .u64(recordOffset)
      .u32(1) // total number of disks
  }

  def withZipFile[T](bytes: Array[Byte])(body: ZipFile => T): T = {
    val path = Files.createTempFile("scala-native-testsuite_zip-layout", ".zip")
    try {
      Files.write(path, bytes)
      val zip = new ZipFile(path.toFile())
      try body(zip)
      finally zip.close()
    } finally Files.deleteIfExists(path)
  }

  def readEntry(zip: ZipFile, name: String): Array[Byte] = {
    val entry = zip.getEntry(name)
    assertNotNull(s"entry $name", entry)
    val in = zip.getInputStream(entry)
    try in.readAllBytes()
    finally in.close()
  }

  final val ManyEntries = 70000

  /* ManyEntries empty stored entries. The end of central directory record
   * says 0xFFFF entries; the real count is in the ZIP64 end record.
   */
  def manyEntriesArchive(maxAllEndFields: Boolean): Array[Byte] = {
    val w = new LEWriter
    val names = Array.tabulate(ManyEntries)(i => ascii(s"e$i"))
    val offsets = new Array[Long](ManyEntries)
    var i = 0
    while (i < ManyEntries) {
      offsets(i) = w.position
      localHeader(w, 10, 0, ZipEntry.STORED, 0L, 0L, 0L, names(i), Array())
      i += 1
    }
    val cdOffset = w.position
    i = 0
    while (i < ManyEntries) {
      centralHeader(
        w,
        10,
        0,
        ZipEntry.STORED,
        0L,
        0L,
        0L,
        names(i),
        Array(),
        offsets(i)
      )
      i += 1
    }
    val cdSize = w.position - cdOffset
    zip64EndRecordAndLocator(w, ManyEntries, cdSize, cdOffset)
    if (maxAllEndFields) endRecord(w, Max16, Max32, Max32)
    else endRecord(w, Max16, cdSize, cdOffset)
    w.toByteArray()
  }

  final val allMaxedData = ascii("all three fields in the zip64 extra")
  final val offsetOnlyData = ascii("only the offset is in the zip64 extra")
  final val sizesData =
    ascii("both sizes are in the zip64 extra; " * 20)
  final val compressedOnlyData =
    ascii("only the compressed size is in the zip64 extra; " * 20)

  /* Four entries whose central directory fields are 0xFFFFFFFF, with the
   * real (small) values in the ZIP64 extended information extra field.
   * Only the maxed fields are present there, in APPNOTE order.
   */
  def zip64ExtraArchive(): Array[Byte] = {
    val w = new LEWriter
    val cen = new LEWriter

    // 1. size, compressed size and offset maxed.
    val name1 = ascii("all.txt")
    val crc1 = crcOf(allMaxedData)
    val len1 = allMaxedData.length.toLong
    val offset1 = w.position
    localHeader(
      w,
      45,
      0,
      ZipEntry.STORED,
      crc1,
      Max32,
      Max32,
      name1,
      extraField(Zip64ExtraTag)(_.u64(len1).u64(len1))
    )
    w.bytes(allMaxedData)
    centralHeader(
      cen,
      45,
      0,
      ZipEntry.STORED,
      crc1,
      Max32,
      Max32,
      name1,
      extraField(Zip64ExtraTag)(_.u64(len1).u64(len1).u64(offset1)),
      Max32
    )

    // 2. only the offset maxed, after an unrelated extra field.
    val name2 = ascii("offset.txt")
    val crc2 = crcOf(offsetOnlyData)
    val len2 = offsetOnlyData.length.toLong
    val offset2 = w.position
    localHeader(w, 10, 0, ZipEntry.STORED, crc2, len2, len2, name2, Array())
    w.bytes(offsetOnlyData)
    centralHeader(
      cen,
      45,
      0,
      ZipEntry.STORED,
      crc2,
      len2,
      len2,
      name2,
      extraField(0x7777)(_.u32(0x12345678L)) ++
        extraField(Zip64ExtraTag)(_.u64(offset2)),
      Max32
    )

    // 3. deflated, both sizes maxed.
    val name3 = ascii("sizes.txt")
    val crc3 = crcOf(sizesData)
    val deflated3 = deflate(sizesData)
    val len3 = sizesData.length.toLong
    val clen3 = deflated3.length.toLong
    val offset3 = w.position
    localHeader(
      w,
      45,
      0,
      ZipEntry.DEFLATED,
      crc3,
      Max32,
      Max32,
      name3,
      extraField(Zip64ExtraTag)(_.u64(len3).u64(clen3))
    )
    w.bytes(deflated3)
    centralHeader(
      cen,
      45,
      0,
      ZipEntry.DEFLATED,
      crc3,
      Max32,
      Max32,
      name3,
      extraField(Zip64ExtraTag)(_.u64(len3).u64(clen3)),
      offset3
    )

    // 4. deflated, only the compressed size maxed.
    val name4 = ascii("compressed.txt")
    val crc4 = crcOf(compressedOnlyData)
    val deflated4 = deflate(compressedOnlyData)
    val len4 = compressedOnlyData.length.toLong
    val clen4 = deflated4.length.toLong
    val offset4 = w.position
    localHeader(
      w,
      45,
      0,
      ZipEntry.DEFLATED,
      crc4,
      Max32,
      Max32,
      name4,
      extraField(Zip64ExtraTag)(_.u64(len4).u64(clen4))
    )
    w.bytes(deflated4)
    centralHeader(
      cen,
      45,
      0,
      ZipEntry.DEFLATED,
      crc4,
      Max32,
      len4,
      name4,
      extraField(Zip64ExtraTag)(_.u64(clen4)),
      offset4
    )

    val cdOffset = w.position
    val cdBytes = cen.toByteArray()
    w.bytes(cdBytes)
    endRecord(w, 4, cdBytes.length, cdOffset)
    w.toByteArray()
  }

  final val descriptorData = ascii(
    "streamed with a zip64 data descriptor " * 10
  )
  final val trailingData = ascii("stored entry after the descriptor")

  /* A deflated entry written in streaming mode (bit 3 set) with a ZIP64
   * extra field (with zero sizes) in its local header, followed by an
   * ordinary stored entry. With `zip64Sizes` the local header sizes are
   * 0xFFFFFFFF and the data descriptor has 8-byte sizes; otherwise the
   * local header sizes are zero and the data descriptor has 4-byte sizes.
   * Without `signature` the data descriptor starts with the CRC.
   */
  def zip64DataDescriptorArchive(
      zip64Sizes: Boolean,
      signature: Boolean = true,
      data: Array[Byte] = descriptorData
  ): Array[Byte] = {
    val w = new LEWriter
    val cen = new LEWriter

    val name1 = ascii("streamed.txt")
    val crc1 = crcOf(data)
    val deflated1 = deflate(data)
    val len1 = data.length.toLong
    val clen1 = deflated1.length.toLong
    val offset1 = w.position
    localHeader(
      w,
      45,
      8,
      ZipEntry.DEFLATED,
      0L,
      if (zip64Sizes) Max32 else 0L,
      if (zip64Sizes) Max32 else 0L,
      name1,
      extraField(Zip64ExtraTag)(_.u64(0L).u64(0L))
    )
    w.bytes(deflated1)
    if (signature) w.u32(DataDescriptorSig)
    w.u32(crc1)
    if (zip64Sizes) w.u64(clen1).u64(len1)
    else w.u32(clen1).u32(len1)
    centralHeader(
      cen,
      45,
      8,
      ZipEntry.DEFLATED,
      crc1,
      Max32,
      Max32,
      name1,
      extraField(Zip64ExtraTag)(_.u64(len1).u64(clen1)),
      offset1
    )

    val name2 = ascii("after.txt")
    val crc2 = crcOf(trailingData)
    val len2 = trailingData.length.toLong
    val offset2 = w.position
    localHeader(w, 10, 0, ZipEntry.STORED, crc2, len2, len2, name2, Array())
    w.bytes(trailingData)
    centralHeader(
      cen,
      10,
      0,
      ZipEntry.STORED,
      crc2,
      len2,
      len2,
      name2,
      Array(),
      offset2
    )

    val cdOffset = w.position
    val cdBytes = cen.toByteArray()
    w.bytes(cdBytes)
    endRecord(w, 2, cdBytes.length, cdOffset)
    w.toByteArray()
  }

  class ClosingSource(bytes: Array[Byte]) extends ByteArrayInputStream(bytes) {
    var closed = false
    override def close(): Unit = closed = true
  }

  // Its CRC is the signature of a data descriptor
  final val crcLikeSignature = Array[Byte](0xac.toByte, 0x0a, 0x7a, 0xd5.toByte)

  /* A deflated entry whose data ends before the deflated stream does. */
  def truncatedDeflatedEntry(): Array[Byte] = {
    val w = new LEWriter
    val name = ascii("truncated.txt")
    localHeader(w, 20, 0, ZipEntry.DEFLATED, 0L, 1L, 100L, name, Array())
    w.u8(0x03)
    w.toByteArray()
  }

  final val lookalikeData = ascii("a classic archive")

  /* A classic archive whose last central directory entry ends with bytes
   * which look like a ZIP64 end of central directory locator: its
   * signature, disk 0, offset 0 (a local header, not a ZIP64 end record)
   * and 1 disk.
   */
  def locatorLookalikeArchive(
      data: Array[Byte] = lookalikeData,
      recorded: Long = 0L
  ): Array[Byte] = {
    val w = new LEWriter
    val cen = new LEWriter
    val name = ascii("classic.txt")
    val crc = crcOf(data)
    val len = data.length.toLong
    localHeader(w, 10, 0, ZipEntry.STORED, crc, len, len, name, Array())
    w.bytes(data)
    centralHeader(
      cen,
      10,
      0,
      ZipEntry.STORED,
      crc,
      len,
      len,
      name,
      extraField(0x7777)(_.u32(Zip64LocatorSig).u32(0).u64(recorded).u32(1)),
      0L
    )
    val cdOffset = w.position
    val cdBytes = cen.toByteArray()
    w.bytes(cdBytes)
    endRecord(w, 1, cdBytes.length, cdOffset)
    w.toByteArray()
  }
}

class ZipArchiveLayoutTest {
  import ZipArchiveLayoutTest._

  @Test def zipFileOpensEmptyArchive(): Unit = {
    val w = new LEWriter
    endRecord(w, 0, 0L, 0L)
    val bytes = w.toByteArray()
    assertEquals(22, bytes.length)

    withZipFile(bytes) { zip =>
      assertEquals(0, zip.size())
      assertFalse(zip.entries().hasMoreElements())
      assertNull(zip.getEntry("missing"))
      assertEquals(0L, zip.stream().count())
    }
  }

  @Test def zipFileOpensEmptyArchiveWithComment(): Unit = {
    val w = new LEWriter
    endRecord(w, 0, 0L, 0L, ascii("nothing here"))

    withZipFile(w.toByteArray()) { zip =>
      assertEquals(0, zip.size())
      assertFalse(zip.entries().hasMoreElements())
      assertEquals("nothing here", zip.getComment())
    }
  }

  @Test def zipInputStreamReadsEmptyArchive(): Unit = {
    val w = new LEWriter
    endRecord(w, 0, 0L, 0L)
    val zis = new ZipInputStream(new ByteArrayInputStream(w.toByteArray()))
    try assertNull(zis.getNextEntry())
    finally zis.close()
  }

  private def checkManyEntries(bytes: Array[Byte]): Unit =
    withZipFile(bytes) { zip =>
      assertEquals(ManyEntries, zip.size())

      val entries = zip.entries()
      var count = 0
      while (entries.hasMoreElements()) {
        val e = entries.nextElement()
        if (count == 0) assertEquals("e0", e.getName())
        count += 1
      }
      assertEquals(ManyEntries, count)

      for (name <- Seq("e0", "e65535", "e65536", s"e${ManyEntries - 1}")) {
        val e = zip.getEntry(name)
        assertNotNull(name, e)
        assertEquals(name, 0L, e.getSize())
        assertEquals(name, 0, readEntry(zip, name).length)
      }
      assertNull(zip.getEntry(s"e$ManyEntries"))
    }

  @Test def zipFileReadsZip64EntryCount(): Unit =
    checkManyEntries(manyEntriesArchive(maxAllEndFields = false))

  @Test def zipFileReadsZip64EndRecord(): Unit =
    checkManyEntries(manyEntriesArchive(maxAllEndFields = true))

  @Test def zipFileReadsZip64ExtraFields(): Unit =
    withZipFile(zip64ExtraArchive()) { zip =>
      assertEquals(4, zip.size())

      val all = zip.getEntry("all.txt")
      assertEquals(allMaxedData.length.toLong, all.getSize())
      assertEquals(allMaxedData.length.toLong, all.getCompressedSize())
      assertEquals(crcOf(allMaxedData), all.getCrc())
      assertArrayEquals(allMaxedData, readEntry(zip, "all.txt"))

      val offset = zip.getEntry("offset.txt")
      assertEquals(offsetOnlyData.length.toLong, offset.getSize())
      assertEquals(offsetOnlyData.length.toLong, offset.getCompressedSize())
      assertArrayEquals(offsetOnlyData, readEntry(zip, "offset.txt"))

      val sizes = zip.getEntry("sizes.txt")
      assertEquals(ZipEntry.DEFLATED, sizes.getMethod())
      assertEquals(sizesData.length.toLong, sizes.getSize())
      assertEquals(deflate(sizesData).length.toLong, sizes.getCompressedSize())
      assertArrayEquals(sizesData, readEntry(zip, "sizes.txt"))

      val compressed = zip.getEntry("compressed.txt")
      assertEquals(ZipEntry.DEFLATED, compressed.getMethod())
      assertEquals(compressedOnlyData.length.toLong, compressed.getSize())
      // JDK 21 and 27 report 0xFFFFFFFF here, the extra field is not applied
      // when the size field is not maxed as well.
      if (!executingInJVM)
        assertEquals(
          deflate(compressedOnlyData).length.toLong,
          compressed.getCompressedSize()
        )
      assertArrayEquals(compressedOnlyData, readEntry(zip, "compressed.txt"))
    }

  @Test def zipInputStreamReadsZip64LocalHeaders(): Unit = {
    val zis = new ZipInputStream(new ByteArrayInputStream(zip64ExtraArchive()))
    try {
      val expected = Seq(
        "all.txt" -> allMaxedData,
        "offset.txt" -> offsetOnlyData,
        "sizes.txt" -> sizesData,
        "compressed.txt" -> compressedOnlyData
      )
      for ((name, data) <- expected) {
        val e = zis.getNextEntry()
        assertNotNull(name, e)
        assertEquals(name, e.getName())
        assertEquals(name, data.length.toLong, e.getSize())
        assertArrayEquals(name, data, zis.readAllBytes())
      }
      assertNull(zis.getNextEntry())
    } finally zis.close()
  }

  @Test def zipInputStreamReadsZip64DataDescriptor(): Unit = {
    // JDK 21 reads a 4-byte-size data descriptor here; JDK 27 follows
    // APPNOTE 4.3.9.2. Versions in between were not checked.
    assumeFalse(executingInJVMOnLowerThanJDK(27))
    checkDataDescriptorArchive(
      zip64DataDescriptorArchive(zip64Sizes = true),
      descriptorData
    )
  }

  @Test def zipInputStreamReadsDataDescriptorAfterZip64Extra(): Unit =
    checkDataDescriptorArchive(
      zip64DataDescriptorArchive(zip64Sizes = false),
      descriptorData
    )

  @Test def zipInputStreamReadsDataDescriptorWithoutSignature(): Unit =
    checkDataDescriptorArchive(
      zip64DataDescriptorArchive(zip64Sizes = false, signature = false),
      descriptorData
    )

  @Test def zipInputStreamReadsDescriptorWithCrcLikeASignature(): Unit = {
    assumeFalse("JDK 21 reads the CRC as a signature", executingInJVM)
    assertEquals(DataDescriptorSig, crcOf(crcLikeSignature))
    checkDataDescriptorArchive(
      zip64DataDescriptorArchive(
        zip64Sizes = false,
        signature = false,
        data = crcLikeSignature
      ),
      crcLikeSignature
    )
  }

  @Test def zipInputStreamStopsAtTruncatedDeflatedData(): Unit = {
    val source = new ClosingSource(truncatedDeflatedEntry())
    val zis = new ZipInputStream(source)
    try {
      assertEquals("truncated.txt", zis.getNextEntry().getName())
      try {
        zis.readAllBytes()
        fail("expected EOFException")
      } catch { case _: EOFException => () }
    } finally {
      try zis.close()
      catch { case _: IOException => () }
    }
    // Closing the entry failed, the source is closed all the same
    assertTrue(source.closed)
  }

  @Test def zipInputStreamRejectsZip64SizesWithoutTheExtraField(): Unit = {
    assumeFalse("JDK 21 accepts the header", executingInJVM)
    val w = new LEWriter
    val name = ascii("stored.txt")
    val data = ascii("hello")
    localHeader(
      w,
      20,
      0,
      ZipEntry.STORED,
      crcOf(data),
      Max32,
      Max32,
      name,
      Array.emptyByteArray
    )
    w.bytes(data)
    val zis = new ZipInputStream(new ByteArrayInputStream(w.toByteArray()))
    try {
      zis.getNextEntry()
      fail("expected ZipException")
    } catch { case _: ZipException => () }
    finally zis.close()
  }

  @Test def zipInputStreamRejectsShortZip64Sizes(): Unit = {
    assumeFalse("JDK 21 accepts the header", executingInJVM)
    val w = new LEWriter
    val name = ascii("short.txt")
    // ZIP64 sizes, but an extra field with one of the two values
    val extra = extraField(Zip64ExtraTag)(_.u64(5L))
    localHeader(w, 45, 0, ZipEntry.DEFLATED, 0L, Max32, Max32, name, extra)
    w.bytes(deflate(ascii("hello")))
    val source = new ClosingSource(w.toByteArray())
    val zis = new ZipInputStream(source)
    try {
      zis.getNextEntry()
      fail("expected ZipException")
    } catch { case _: ZipException => () }
    // The rejected entry is not read when the stream is closed
    zis.close()
    assertTrue(source.closed)
  }

  @Test def zipFileOpensClassicArchiveWith65535Entries(): Unit = {
    val out = new ByteArrayOutputStream()
    val zos = new ZipOutputStream(out)
    try {
      zos.setMethod(ZipEntry.STORED)
      var i = 0
      while (i < 65535) {
        val e = new ZipEntry("e" + i)
        e.setSize(0)
        e.setCrc(0)
        zos.putNextEntry(e)
        zos.closeEntry()
        i += 1
      }
    } finally zos.close()
    withZipFile(out.toByteArray()) { zip =>
      assertEquals(65535, zip.size())
      assertNotNull(zip.getEntry("e65534"))
    }
  }

  @Test def zipFileIgnoresLocatorLookalike(): Unit =
    withZipFile(locatorLookalikeArchive()) { zip =>
      assertEquals(1, zip.size())
      assertArrayEquals(lookalikeData, readEntry(zip, "classic.txt"))
    }

  @Test def zipFileIgnoresZip64RecordLookalike(): Unit = {
    // The locator lookalike points to the data, which starts like a ZIP64
    // end record of no entries but whose size does not end it there
    val w = new LEWriter
    w.u32(0x06064b50L).u64(0L)
    for (_ <- 0 until 11) w.u32(0)
    val data = w.toByteArray()
    withZipFile(locatorLookalikeArchive(data, 30L + "classic.txt".length)) {
      zip =>
        assertEquals(1, zip.size())
        assertArrayEquals(data, readEntry(zip, "classic.txt"))
    }
  }

  @Test def zipFileIgnoresZip64RecordLookalikeEndingAtTheLocator(): Unit = {
    assumeFalse("JDK 21 takes the second record", executingInJVM)
    // As above, with a size which ends it at the locator lookalike: it has
    // no entries, or the end record's entries on all disks but none on this
    def record(size: Long, onDisk: Long, total: Long, cd: Array[Byte]) = {
      val w = new LEWriter
      w.u32(0x06064b50L).u64(size).u32(0).u32(0).u32(0)
      w.u64(onDisk).u64(total).bytes(cd)
      w.toByteArray()
    }
    val at = 30L + "classic.txt".length
    val probe = locatorLookalikeArchive(record(0L, 0L, 0L, new Array(16)), at)
    val size = probe.length - 22 - 20 - at - 12
    // The end record's central directory size and offset, as 8-byte values
    val end = probe.length - 22
    val zero = new Array[Byte](4)
    val cd = probe.slice(end + 12, end + 16) ++ zero ++
      probe.slice(end + 16, end + 20) ++ zero
    for (data <- Seq(
          record(size, 0L, 0L, new Array(16)),
          record(size, 0L, 1L, cd)
        ))
      withZipFile(locatorLookalikeArchive(data, at)) { zip =>
        assertEquals(1, zip.size())
        assertArrayEquals(data, readEntry(zip, "classic.txt"))
      }
  }

  @Test def zipFileRejectsAnEmptyEndRecordWithADirectory(): Unit = {
    assumeFalse("JDK 21 opens it as empty", executingInJVM)
    val w = new LEWriter
    endRecord(w, 0, 46L, 0L)
    assertThrows(classOf[ZipException], withZipFile(w.toByteArray())(_ => ()))
  }

  @Test def zipInputStreamRejectsDifferentStoredSizes(): Unit = {
    assumeFalse("JDK 21 reads the entry", executingInJVM)
    val w = new LEWriter
    val data = ascii("hello")
    localHeader(
      w,
      20,
      0,
      ZipEntry.STORED,
      crcOf(data),
      5L,
      6L,
      ascii("s"),
      Array()
    )
    w.bytes(data)
    val zis = new ZipInputStream(new ByteArrayInputStream(w.toByteArray()))
    try assertThrows(classOf[ZipException], zis.getNextEntry())
    finally zis.close()
  }

  @Test def zipFileChecksLocalHeaderSignature(): Unit = {
    val bytes = locatorLookalikeArchive()
    // The central directory entry now points into the local header
    val cdOffset = bytes.length - 22 - (46 + "classic.txt".length + 24)
    bytes(cdOffset + 42) = 4
    withZipFile(bytes) { zip =>
      try {
        readEntry(zip, "classic.txt")
        fail("expected ZipException")
      } catch { case _: ZipException => () }
    }
  }

  private def checkDataDescriptorArchive(
      bytes: Array[Byte],
      descriptorData: Array[Byte]
  ): Unit = {
    val zis = new ZipInputStream(new ByteArrayInputStream(bytes))
    try {
      val first = zis.getNextEntry()
      assertEquals("streamed.txt", first.getName())
      assertArrayEquals(descriptorData, zis.readAllBytes())
      zis.closeEntry()
      assertEquals(descriptorData.length.toLong, first.getSize())
      assertEquals(
        deflate(descriptorData).length.toLong,
        first.getCompressedSize()
      )
      assertEquals(crcOf(descriptorData), first.getCrc())

      val second = zis.getNextEntry()
      assertNotNull(second)
      assertEquals("after.txt", second.getName())
      assertArrayEquals(trailingData, zis.readAllBytes())
      assertNull(zis.getNextEntry())
    } finally zis.close()

    withZipFile(bytes) { zip =>
      assertArrayEquals(descriptorData, readEntry(zip, "streamed.txt"))
      assertArrayEquals(trailingData, readEntry(zip, "after.txt"))
    }
  }
}
