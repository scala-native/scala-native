package org.scalanative.testsuite.javalib.util.zip

import java.io.{ByteArrayInputStream, EOFException, IOException}
import java.util.zip.ZipEntry.{DEFLATED, STORED}
import java.util.zip._

import org.junit.Assert._
import org.junit.Assume.assumeFalse
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform.{
  executingInJVM, executingInJVMOnLowerThanJDK
}

import ZipLayout._

object ZipArchiveLayoutTest {
  final val DataDescriptorSig = 0x08074b50L

  class ClosingSource(bytes: Array[Byte]) extends ByteArrayInputStream(bytes) {
    var closed = false
    override def close(): Unit = closed = true
  }

  // `count` empty stored entries named e0, e1, ...
  def emptyEntries(count: Int): ArchiveBuilder = {
    val a = new ArchiveBuilder
    for (i <- 0 until count) a.add(Header(s"e$i"), Array.emptyByteArray)
    a
  }

  final val allData = ascii("all three fields in the zip64 extra")
  final val offsetData = ascii("only the offset is in the zip64 extra")
  final val sizesData = ascii("both sizes are in the zip64 extra; " * 20)
  final val compressedData =
    ascii("only the compressed size is in the zip64 extra; " * 20)

  final val zip64ExtraEntries = Seq(
    ("all.txt", allData, STORED),
    ("offset.txt", offsetData, STORED),
    ("sizes.txt", sizesData, DEFLATED),
    ("compressed.txt", compressedData, DEFLATED)
  )

  /* Entries whose central directory fields are 0xFFFFFFFF, the real values
   * being in the ZIP64 extra field: only the maxed ones, in APPNOTE order.
   */
  def zip64ExtraArchive(): Array[Byte] = {
    val a = new ArchiveBuilder

    val all = header("all.txt", allData)
    val allSizes = zip64Extra(all.size, all.compressedSize)
    val allAt = a.local(maxed(all, allSizes), allData)
    a.central(
      maxed(all, zip64Extra(all.size, all.compressedSize, allAt)),
      Max32
    )

    // After an unrelated extra field
    val offset = header("offset.txt", offsetData)
    val unrelated = extraField(0x7777)(_.u32(0x12345678L))
    val offsetAt = a.local(offset, offsetData)
    val offsetExtra = unrelated ++ zip64Extra(offsetAt)
    a.central(offset.copy(version = 45, extra = offsetExtra), Max32)

    val sizes = header("sizes.txt", sizesData, DEFLATED)
    val sizesExtra = zip64Extra(sizes.size, sizes.compressedSize)
    a.add(maxed(sizes, sizesExtra), deflate(sizesData))

    val comp = header("compressed.txt", compressedData, DEFLATED)
    val compSizes = zip64Extra(comp.size, comp.compressedSize)
    val compAt = a.local(maxed(comp, compSizes), deflate(compressedData))
    val compExtra = zip64Extra(comp.compressedSize)
    a.central(
      comp.copy(version = 45, compressedSize = Max32, extra = compExtra),
      compAt
    )
    a.finish()
  }

  final val descriptorData =
    ascii("streamed with a zip64 data descriptor " * 10)
  final val trailingData = ascii("stored entry after the descriptor")

  /* A deflated entry streamed with flag bit 3 and a ZIP64 extra field of zero
   * sizes in its local header, then a stored entry. With `zip64Sizes` the
   * local sizes are 0xFFFFFFFF and the data descriptor (APPNOTE 4.3.9) has
   * 8-byte sizes, otherwise they are 0 and it has 4-byte sizes.
   */
  def dataDescriptorArchive(
      zip64Sizes: Boolean,
      signature: Boolean = true,
      data: Array[Byte] = descriptorData
  ): Array[Byte] = {
    val h = header("streamed.txt", data, DEFLATED).copy(version = 45, flags = 8)
    val descriptor = new LEWriter
    if (signature) descriptor.u32(DataDescriptorSig)
    descriptor.u32(h.crc)
    if (zip64Sizes) descriptor.u64(h.compressedSize, h.size)
    else descriptor.u32(h.compressedSize, h.size)
    val localSize = if (zip64Sizes) Max32 else 0L
    val local = h.copy(
      crc = 0L,
      compressedSize = localSize,
      size = localSize,
      extra = zip64Extra(0L, 0L)
    )

    val a = new ArchiveBuilder
    val at = a.local(local, deflate(data) ++ descriptor.toByteArray())
    a.central(maxed(h, zip64Extra(h.size, h.compressedSize)), at)
    a.add(header("after.txt", trailingData), trailingData)
    a.finish()
  }

  // Its CRC is the signature of a data descriptor
  final val crcLikeSignature = Array[Byte](0xac.toByte, 0x0a, 0x7a, 0xd5.toByte)

  final val lookalikeData = ascii("a classic archive")
  // The offset of the entry's data
  final val LookalikeAt = 30L + "classic.txt".length

  /* A classic archive whose central directory ends with bytes which look like
   * a ZIP64 end record locator: its signature, disk 0, offset `recorded` and
   * 1 disk.
   */
  def locatorLookalikeArchive(
      data: Array[Byte] = lookalikeData,
      recorded: Long = 0L
  ): Array[Byte] = {
    val h = header("classic.txt", data)
    val locator =
      extraField(0x7777)(_.u32(Zip64LocatorSig, 0).u64(recorded).u32(1))
    val a = new ArchiveBuilder
    a.central(h.copy(extra = locator), a.local(h, data))
    a.finish()
  }
}

class ZipArchiveLayoutTest {
  import ZipArchiveLayoutTest._

  @Test def readsEmptyArchive(): Unit = {
    val bytes = new ArchiveBuilder().finish()
    assertEquals(22, bytes.length)
    for (comment <- Seq("", "nothing here"))
      withZipFile(new ArchiveBuilder().finish(comment)) { zip =>
        assertEquals(0, zip.size())
        assertFalse(zip.entries().hasMoreElements())
        assertNull(zip.getEntry("missing"))
        assertEquals(0L, zip.stream().count())
        if (comment.nonEmpty) assertEquals(comment, zip.getComment())
      }
    withZipStream(bytes)(zis => assertNull(zis.getNextEntry()))
  }

  @Test def zipFileRejectsAnEmptyEndRecordWithADirectory(): Unit = {
    assumeFalse("JDK 21 opens it as empty", executingInJVM)
    val bytes = endRecord(0, 46L, 0L)
    assertThrows(classOf[ZipException], withZipFile(bytes)(_ => ()))
  }

  @Test def zipFileReadsEntryCounts(): Unit = {
    // 65535 entries in a classic archive; 70000, counted in ZIP64 records
    val archives = Seq(
      emptyEntries(65535).finish() -> 65535,
      emptyEntries(70000).finish(zip64 = true) -> 70000,
      emptyEntries(70000).finish(zip64 = true, maxedEnd = true) -> 70000
    )
    for ((bytes, count) <- archives) withZipFile(bytes) { zip =>
      assertEquals(count, zip.size())
      val entries = zip.entries()
      assertEquals("e0", entries.nextElement().getName())
      var n = 1
      while (entries.hasMoreElements()) { entries.nextElement(); n += 1 }
      assertEquals(count, n)
      for (i <- Seq(0, 65534, 65535, 65536, count - 1) if i < count) {
        val name = s"e$i"
        assertEquals(name, 0, readEntry(zip, name).length)
        assertEquals(name, 0L, zip.getEntry(name).getSize())
      }
      assertNull(zip.getEntry(s"e$count"))
    }
  }

  @Test def readsZip64ExtraFields(): Unit = {
    val bytes = zip64ExtraArchive()
    withZipFile(bytes) { zip =>
      assertEquals(4, zip.size())
      for ((name, data, method) <- zip64ExtraEntries) {
        val expected = header(name, data, method)
        val e = zip.getEntry(name)
        assertEquals(name, method, e.getMethod())
        assertEquals(name, expected.size, e.getSize())
        assertEquals(name, expected.crc, e.getCrc())
        // JDK 21 and 27 keep 0xFFFFFFFF when the size is not maxed as well
        if (name != "compressed.txt" || !executingInJVM)
          assertEquals(name, expected.compressedSize, e.getCompressedSize())
        assertArrayEquals(name, data, readEntry(zip, name))
      }
    }
    withZipStream(bytes) { zis =>
      for ((name, data, _) <- zip64ExtraEntries) {
        val e = zis.getNextEntry()
        assertEquals(name, e.getName())
        assertEquals(name, data.length.toLong, e.getSize())
        assertArrayEquals(name, data, zis.readAllBytes())
      }
      assertNull(zis.getNextEntry())
    }
  }

  private def checkDataDescriptor(
      bytes: Array[Byte],
      data: Array[Byte]
  ): Unit = {
    withZipStream(bytes) { zis =>
      val first = zis.getNextEntry()
      assertEquals("streamed.txt", first.getName())
      assertArrayEquals(data, zis.readAllBytes())
      zis.closeEntry()
      val expected = header("streamed.txt", data, DEFLATED)
      assertEquals(expected.size, first.getSize())
      assertEquals(expected.compressedSize, first.getCompressedSize())
      assertEquals(expected.crc, first.getCrc())
      assertEquals("after.txt", zis.getNextEntry().getName())
      assertArrayEquals(trailingData, zis.readAllBytes())
      assertNull(zis.getNextEntry())
    }
    withZipFile(bytes) { zip =>
      assertArrayEquals(data, readEntry(zip, "streamed.txt"))
      assertArrayEquals(trailingData, readEntry(zip, "after.txt"))
    }
  }

  @Test def zipInputStreamReadsDataDescriptorAfterZip64Extra(): Unit =
    for (signature <- Seq(true, false)) {
      val bytes = dataDescriptorArchive(zip64Sizes = false, signature)
      checkDataDescriptor(bytes, descriptorData)
    }

  @Test def zipInputStreamReadsZip64DataDescriptor(): Unit = {
    // JDK 21 reads a 4-byte-size data descriptor here; JDK 27 follows
    // APPNOTE 4.3.9.2. Versions in between were not checked.
    assumeFalse(executingInJVMOnLowerThanJDK(27))
    checkDataDescriptor(
      dataDescriptorArchive(zip64Sizes = true),
      descriptorData
    )
  }

  @Test def zipInputStreamReadsDescriptorWithCrcLikeASignature(): Unit = {
    assumeFalse("JDK 21 reads the CRC as a signature", executingInJVM)
    assertEquals(DataDescriptorSig, crcOf(crcLikeSignature))
    val bytes = dataDescriptorArchive(
      zip64Sizes = false,
      signature = false,
      data = crcLikeSignature
    )
    checkDataDescriptor(bytes, crcLikeSignature)
  }

  @Test def zipInputStreamStopsAtTruncatedDeflatedData(): Unit = {
    // The data ends before the deflated stream does
    val h = Header(
      "truncated.txt",
      version = 20,
      method = DEFLATED,
      compressedSize = 1L,
      size = 100L
    )
    val source = new ClosingSource(localEntry(h, Array[Byte](3)))
    val zis = new ZipInputStream(source)
    assertEquals("truncated.txt", zis.getNextEntry().getName())
    assertThrows(classOf[EOFException], zis.readAllBytes())
    // Closing the entry fails, the source is closed all the same
    try zis.close()
    catch { case _: IOException => () }
    assertTrue(source.closed)
  }

  @Test def zipInputStreamRejectsInconsistentLocalHeaders(): Unit = {
    assumeFalse("JDK 21 accepts these headers", executingInJVM)
    val hello = ascii("hello")
    val stored = header("stored.txt", hello)
    val deflated = header("deflated.txt", hello, DEFLATED)
    val headers = Seq(
      // ZIP64 sizes without the ZIP64 extra field
      localEntry(stored.copy(compressedSize = Max32, size = Max32), hello),
      // ZIP64 sizes, the extra field having only one of the two
      localEntry(maxed(deflated, zip64Extra(5L)), deflate(hello)),
      // Stored, with different sizes
      localEntry(stored.copy(size = 6L), hello)
    )
    for (bytes <- headers) {
      val source = new ClosingSource(bytes)
      val zis = new ZipInputStream(source)
      assertThrows(classOf[ZipException], zis.getNextEntry())
      // The rejected entry is not read when the stream is closed
      zis.close()
      assertTrue(source.closed)
    }
  }

  private def checkLookalike(data: Array[Byte], recorded: Long): Unit =
    withZipFile(locatorLookalikeArchive(data, recorded)) { zip =>
      assertEquals(1, zip.size())
      assertArrayEquals(data, readEntry(zip, "classic.txt"))
    }

  @Test def zipFileIgnoresZip64Lookalikes(): Unit = {
    // The locator lookalike points to a local header
    checkLookalike(lookalikeData, 0L)
    // It points to data which starts like a ZIP64 end record of no entries,
    // but whose size does not end it there
    checkLookalike(zip64EndRecord(0L, 0L, 0L), LookalikeAt)
  }

  @Test def zipFileIgnoresZip64RecordLookalikeEndingAtTheLocator(): Unit = {
    assumeFalse("JDK 21 takes the second record", executingInJVM)
    // As above, with a size which ends it at the locator lookalike: it has
    // no entries, or the end record's entries on all disks but none on this
    val probe = locatorLookalikeArchive(zip64EndRecord(0L, 0L, 0L))
    val size = probe.length - 22 - 20 - LookalikeAt - 12
    val end = probe.length - 22
    val (cdSize, cdOffset) = (u32At(probe, end + 12), u32At(probe, end + 16))
    checkLookalike(zip64EndRecord(size, 0L, 0L), LookalikeAt)
    checkLookalike(zip64EndRecord(size, 0L, 1L, cdSize, cdOffset), LookalikeAt)
  }

  @Test def zipFileChecksLocalHeaderSignature(): Unit = {
    val bytes = locatorLookalikeArchive()
    // Point the central directory entry 4 bytes into the local header
    bytes(u32At(bytes, bytes.length - 6).toInt + 42) = 4
    withZipFile(bytes) { zip =>
      assertThrows(classOf[ZipException], readEntry(zip, "classic.txt"))
    }
  }
}
