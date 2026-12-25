package org.scalanative.testsuite.javalib.nio.file

import java.io.{FileOutputStream, IOException}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file._
import java.util.zip.{ZipEntry, ZipException, ZipFile, ZipOutputStream}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.utils.Platform.{executingInJVM, isWindows}

import ZipTestArchive._

/* What the zip file system understands of the archive format. */
class ZipFileSystemFormatTest {

  private val entries = Seq(
    file("a/b/c.txt", "hello"),
    file("stored.txt", "stored content", method = Stored),
    dir("d/"),
    file("d/e.txt", "in d")
  )

  private def checkEntries(fs: FileSystem): Unit = {
    assertEquals("hello", readString(fs.getPath("/a/b/c.txt")))
    assertEquals(5L, Files.size(fs.getPath("/a/b/c.txt")))
    assertEquals("stored content", readString(fs.getPath("/stored.txt")))
    assertEquals("in d", readString(fs.getPath("/d/e.txt")))
    assertTrue(Files.isDirectory(fs.getPath("/d")))
    val all = "/ /a /a/b /a/b/c.txt /d /d/e.txt /stored.txt"
    assertEquals(words(all), walk(fs.getPath("/")))
  }

  private def withBytes[T](archive: Array[Byte])(body: FileSystem => T): T =
    withArchiveBytes(archive)(withFs(_)(body))

  private final val Zip64EndSize = 56

  private def locator(offset: Long): Array[Byte] =
    new Out().u32(0x07064b50L).u32(0).u64(offset).u32(1).toByteArray()

  // Something like a ZIP64 end record of no entries, of `size`
  private def zip64EndLookalike(size: Long): Out = {
    val out = new Out().u32(0x06064b50L).u64(size)
    for (_ <- 0 until 11) out.u32(0)
    out
  }

  // A ZIP64 end record of no entries, its directory recorded at `cdOffset`
  private def emptyZip64End(size: Long, cdOffset: Long): Array[Byte] =
    new Out()
      .u32(0x06064b50L)
      .u64(size)
      .u16(45)
      .u16(45)
      .u32(0)
      .u32(0)
      .u64(0)
      .u64(0)
      .u64(0)
      .u64(cdOffset)
      .toByteArray()

  // Opens the archive, writes to it and checks its entries are kept
  private def checkRewrite(archive: Array[Byte]): Unit =
    withArchiveBytes(archive) { path =>
      withFs(path)(checkEntries)
      withFs(path)(fs => Files.createDirectory(fs.getPath("/new")))
      withFs(path) { fs =>
        assertTrue(Files.isDirectory(fs.getPath("/new")))
        assertEquals("in d", readString(fs.getPath("/d/e.txt")))
        assertEquals("hello", readString(fs.getPath("/a/b/c.txt")))
      }
    }

  @Test def archiveLayouts(): Unit = {
    // `jdkFailure`: what JDK 21 throws opening the archive, if anything
    def check(
        archive: Array[Byte],
        jdkFailure: Class[_ <: IOException] = null
    ): Unit =
      try withBytes(archive)(checkEntries)
      catch {
        case e: IOException
            if executingInJVM && jdkFailure != null &&
              jdkFailure.isInstance(e) =>
          ()
      }
    // JDK 21: "bad central directory size"
    val badSize = classOf[ZipException]
    // JDK 21 fails to read at the offset of the locator on Linux and Windows
    val badRead = classOf[IOException]
    val zip64 = entries.map(_.copy(zip64 = true))
    val ext = Array.fill[Byte](16)(7)
    val prefix = Array.fill[Byte](1001)(1)
    def lastWithComment(comment: Array[Byte]) =
      entries.init :+ entries.last.copy(comment = comment)

    check(bytes(entries))
    check(bytes(entries, comment = ("comment " * 40).getBytes(UTF_8)))
    // The comment contains the signature of an end record
    val endLike = Array[Byte]('P', 'K', 5, 6, 1, 2, 3, 4, 'P', 'K', 5, 6)
    check(bytes(entries, comment = endLike))
    check(bytes(entries.map(e => e.copy(comment = e.name.getBytes(UTF_8)))))
    // Offsets relative to the archive, then to the file
    check(prefix ++ bytes(entries))
    check(prefix ++ bytes(entries, recordedBase = prefix.length))
    check(bytes(entries, zip64Records = true))
    check(bytes(zip64, zip64Records = true))
    check(bytes(zip64))
    check(
      prefix ++ bytes(zip64, zip64Records = true, recordedBase = prefix.length)
    )
    check(prefix ++ bytes(zip64, zip64Records = true), badSize)
    check(bytes(entries, zip64Records = true, zip64ExtensibleData = ext))
    check(
      prefix ++ bytes(entries, zip64Records = true, zip64ExtensibleData = ext),
      badSize
    )
    val largeExt = Array.fill[Byte](200000)(7)
    check(
      prefix ++ bytes(
        entries,
        zip64Records = true,
        zip64ExtensibleData = largeExt
      ),
      badSize
    )
    // The extensible data is itself like a ZIP64 end record of no entries
    val recordLike = zip64EndLookalike(Zip64EndSize - 12).toByteArray()
    check(
      prefix ++ bytes(
        zip64,
        zip64Records = true,
        zip64ExtensibleData = recordLike
      ),
      badSize
    )
    // The last comment looks like a locator whose offset overflows, after
    // something like a ZIP64 end record or not
    check(bytes(lastWithComment(locator(Long.MaxValue))), badRead)
    val recordAndLocator = zip64EndLookalike(Zip64EndSize - 12)
      .raw(locator(Long.MaxValue))
      .toByteArray()
    check(bytes(lastWithComment(recordAndLocator)), badRead)
  }

  @Test def zip64RecordLookalikeOfAnEmptyDirectoryInExtensibleData(): Unit = {
    assumeFalse("JDK 21: bad central directory size", executingInJVM)
    val zip64 = entries.map(_.copy(zip64 = true))
    def archive(ext: Array[Byte]) =
      bytes(zip64, zip64Records = true, zip64ExtensibleData = ext)
    // Where the ZIP64 end record is, in the archive
    val recorded = archive(new Array(Zip64EndSize)).length - 22 - 20 -
      2L * Zip64EndSize
    // No entries, a directory which ends where the locator says
    val lookalike = emptyZip64End(Zip64EndSize - 12L, recorded)
    checkRewrite(Array.fill[Byte](1001)(1) ++ archive(lookalike))
  }

  @Test def prefixedEmptyZip64ArchiveAfterARecordLookalike(): Unit = {
    // A ZIP64 archive of no entries, after a prefix like a ZIP64 end
    // record at the recorded offset 0, of entries in no directory
    val empty = bytes(Nil, zip64Records = true)
    val prefix = new Out()
      .u32(0x06064b50L)
      .u64(Zip64EndSize - 12L + empty.length - 22 - 20)
      .u16(45)
      .u16(45)
      .u32(0)
      .u32(0)
      .u64(1)
      .u64(1)
      .u64(46)
      .u64(0)
      .toByteArray()
    withBytes(prefix ++ empty) { fs =>
      assertEquals(words("/"), walk(fs.getPath("/")))
    }
  }

  @Test def prefixWithARecordLookalikeAfterAHeaderSignature(): Unit = {
    assumeFalse("JDK 21: invalid CEN header", executingInJVM)
    // A ZIP64 archive of no entries, whose record is at 46 in it, after a
    // prefix: at 46 in the file something like a ZIP64 end record of one
    // entry, after the signature of a central header which does not read
    val prefix = Array.fill[Byte](154)(-1)
    val record = prefix.length + 46
    val locatorAt = record + Zip64EndSize
    new Out().u32(0x02014b50L).toByteArray().copyToArray(prefix, 0)
    new Out()
      .u32(0x06064b50L)
      .u64(locatorAt - 46 - 12L)
      .u16(45)
      .u16(45)
      .u32(0)
      .u32(0)
      .u64(1)
      .u64(1)
      .u64(46)
      .u64(0)
      .toByteArray()
      .copyToArray(prefix, 46)
    val end = new Out()
      .u32(0x06054b50L)
      .u16(0)
      .u16(0)
      .u16(0xffff)
      .u16(0xffff)
      .u32(0xffffffffL)
      .u32(0xffffffffL)
      .u16(0)
      .toByteArray()
    val archive = prefix ++ new Array[Byte](46) ++
      emptyZip64End(Zip64EndSize - 12L, 46L) ++ locator(46L) ++ end
    withBytes(archive) { fs =>
      assertEquals(words("/"), walk(fs.getPath("/")))
    }
  }

  @Test def prefixWithARecordLookalikeOfEntriesInNoDirectory(): Unit = {
    assumeFalse("JDK 21: bad central directory size", executingInJVM)
    // A ZIP64 archive of no entries after a 100 byte prefix; at 16 in the
    // prefix something like a ZIP64 end record of 1 entry, in 0 bytes
    val empty = bytes(Nil, zip64Records = true)
    val prefix = Array.fill[Byte](100)(1)
    val locator = prefix.length + empty.length - 22 - 20
    new Out()
      .u32(0x06064b50L)
      .u64(locator - 16 - 12L)
      .u16(45)
      .u16(45)
      .u32(0)
      .u32(0)
      .u64(1)
      .u64(1)
      .u64(0)
      .u64(1)
      .toByteArray()
      .copyToArray(prefix, 16)
    withArchiveBytes(prefix ++ empty) { path =>
      withFs(path)(fs =>
        Files.write(fs.getPath("/new.txt"), "new".getBytes(UTF_8))
      )
      // Written anew, the archive keeps the whole prefix
      assertArrayEquals(prefix, Files.readAllBytes(path).take(prefix.length))
      withFs(path) { fs =>
        assertEquals("new", readString(fs.getPath("/new.txt")))
      }
    }
  }

  @Test def zip64RecordAfterAGapWithAnEmptyLookalike(): Unit = {
    assumeFalse("JDK 21: invalid CEN header", executingInJVM)
    val zip64 = entries.map(_.copy(zip64 = true))
    def archive(ext: Array[Byte]) =
      bytes(zip64, zip64Records = true, zip64ExtensibleData = ext)
    val before = archive(new Array(Zip64EndSize)).length - 22 - 20 -
      2 * Zip64EndSize
    // Bytes between the directory and the ZIP64 end record, which the
    // locator records where it is: its directory does not end there
    val gap = 16
    val recorded = before + gap.toLong
    val b = archive(emptyZip64End(Zip64EndSize - 12L, recorded))
    val withGap = b.take(before) ++ new Array[Byte](gap) ++ b.drop(before)
    java.nio.ByteBuffer
      .wrap(withGap)
      .order(java.nio.ByteOrder.LITTLE_ENDIAN)
      .putLong(withGap.length - 22 - 20 + 8, recorded)
    checkRewrite(withGap)
  }

  @Test def classicArchiveWithAZip64RecordOfAnotherDisk(): Unit = {
    // The classic end record gives every field, the ZIP64 one says disk 1
    val b = bytes(entries, zip64Records = true)
    val buf =
      java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    val end = b.length - 22
    val record = end - 20 - Zip64EndSize
    buf.putInt(record + 16, 1)
    buf.putShort(end + 8, entries.size.toShort)
    buf.putShort(end + 10, entries.size.toShort)
    buf.putInt(end + 12, buf.getLong(record + 40).toInt)
    buf.putInt(end + 16, buf.getLong(record + 48).toInt)
    withBytes(b)(checkEntries)
  }

  @Test def prefixWithAZip64SignatureAtTheRecordedOffset(): Unit = {
    assumeFalse("JDK 21 reads a record at the recorded offset", executingInJVM)
    val archive = bytes(entries, zip64Records = true)
    // The prefix has the size of the archive: at the offset recorded for
    // the ZIP64 end record, it has a signature but no matching size
    val prefix = new Array[Byte](archive.length)
    val recorded = archive.length - 20 - 22 - Zip64EndSize
    Array[Byte](0x50, 0x4b, 0x06, 0x06).copyToArray(prefix, recorded)
    withBytes(prefix ++ archive)(checkEntries)
    // A whole record ending at the locator, of disk 1 so it does not agree
    new Out()
      .u32(0x06064b50L)
      .u64(prefix.length + Zip64EndSize - 12L)
      .u16(45)
      .u16(45)
      .u32(1)
      .toByteArray()
      .copyToArray(prefix, recorded)
    withBytes(prefix ++ archive)(checkEntries)
    // A record which agrees, of no entries, its directory recorded elsewhere
    emptyZip64End(prefix.length + Zip64EndSize - 12L, 0)
      .copyToArray(prefix, recorded)
    withBytes(prefix ++ archive)(checkEntries)
  }

  @Test def zip64RecordLookalikeInEntryData(): Unit = {
    // A classic archive: a stored entry starts with something like a ZIP64
    // end record of no entries, whose size ends it at a locator lookalike
    // in the comment of the last central header
    val payload = new Array[Byte](200000)
    def archive(size: Long): Array[Byte] = {
      val data = zip64EndLookalike(size).raw(payload).toByteArray()
      bytes(Seq(Entry("p", data, method = Stored, comment = locator(0))))
    }
    val probe = archive(0)
    val record = probe.indexOfSlice(Seq[Byte](0x50, 0x4b, 0x06, 0x06))
    val locatorPosition = probe.length - 22 - 20
    withBytes(archive(locatorPosition - record - 12)) { fs =>
      val size = Zip64EndSize.toLong + payload.length
      assertEquals(size, Files.size(fs.getPath("/p")))
    }
  }

  @Test def moreThan65535Entries(): Unit = {
    val many = (0 until 70000).map(i => file("e/" + i, "v" + i, Stored))
    withBytes(bytes(many)) { fs =>
      val stream = Files.newDirectoryStream(fs.getPath("/e"))
      var n = 0
      try stream.forEach(_ => n += 1)
      finally stream.close()
      assertEquals(70000, n)
      Seq(0, 65535, 69999).foreach { i =>
        assertEquals("v" + i, readString(fs.getPath("/e/" + i)))
      }
    }
  }

  @Test def offsetsAbove4GiB(): Unit = withTempDir { dir =>
    // A sparse file: the hole costs no disk space on APFS, ext4 or Linux tmpfs
    assumeFalse("no sparse files by default on NTFS", isWindows)
    val at = 5L << 30
    val big = Seq(
      file("x.txt", "after the hole").copy(zip64 = true),
      file("y.txt", "second", method = Stored).copy(zip64 = true)
    )
    val archive = bytes(big, recordedBase = at)
    val path = dir.resolve("big.zip")
    try writeAt(path, at, archive)
    catch {
      // NetBSD tmpfs counts sparse files at full size
      case e: IOException
          if String.valueOf(e.getMessage).contains("No space left") =>
        assumeTrue("no space for a 5 GiB sparse file", false)
    }
    withFs(path) { fs =>
      assertEquals("after the hole", readString(fs.getPath("/x.txt")))
      assertEquals("second", readString(fs.getPath("/y.txt")))
      assertEquals(6L, Files.size(fs.getPath("/y.txt")))
    }
  }

  @Test def sizesAbove4GiBInZip64ExtraField(): Unit = {
    // Only the recorded sizes are large: reading the attributes must not
    // need the data
    val size = (4L << 30) + 17
    val big = Entry(
      "big.bin",
      method = Stored,
      rawData = Array.emptyByteArray,
      recordedSize = size,
      zip64 = true
    )
    val archive =
      bytes(Seq(big, file("small.txt", "small")), zip64Records = true)
    withBytes(archive) { fs =>
      assertEquals(size, Files.size(fs.getPath("/big.bin")))
      assertEquals(size, Files.getAttribute(fs.getPath("/big.bin"), "size"))
      assertEquals("small", readString(fs.getPath("/small.txt")))
    }
  }

  @Test def unsupportedCompressionMethod(): Unit = {
    val bzip2 = Entry("bzip2.bin", "data".getBytes(UTF_8), method = 12)
    // JDK 21 refuses to open the archive, reading the entry is enough
    try
      withBytes(bytes(Seq(bzip2, file("ok.txt", "ok")))) { fs =>
        assertEquals("ok", readString(fs.getPath("/ok.txt")))
        val p = fs.getPath("/bzip2.bin")
        zipException(Files.readAllBytes(p))
        zipException(Files.newInputStream(p).read())
      }
    catch { case _: ZipException if executingInJVM => () }
  }

  @Test def names(): Unit = {
    val flagged = "\u00fc\u00e9\u4e2d\ud83d\ude00.txt"
    // Decoded as UTF-8 without the flag too, like JDK 21
    val unflagged = "caf\u00e9/\u00e9t\u00e9.txt"
    val archive = bytes(
      Seq(
        file(flagged, "flagged").copy(flags = Utf8Flag),
        file(unflagged, "unflagged"),
        file("/abs.txt", "abs"),
        file("p//q.txt", "pq")
      )
    )
    withBytes(archive) { fs =>
      val all = javaList(
        "/",
        "/abs.txt",
        "/caf\u00e9",
        "/" + unflagged,
        "/p",
        "/p/q.txt",
        "/" + flagged
      )
      assertEquals(all, walk(fs.getPath("/")))
      assertEquals("flagged", readString(fs.getPath(flagged)))
      assertEquals("unflagged", readString(fs.getPath(unflagged)))
      assertEquals("abs", readString(fs.getPath("/abs.txt")))
      assertEquals("pq", readString(fs.getPath("/p/q.txt")))
    }
  }

  @Test def rejectedArchives(): Unit = {
    val latin1 = Entry(
      "latin1",
      "x".getBytes(UTF_8),
      rawName = Array[Byte]('c', 'a', 'f', 0xe9.toByte)
    )
    val badNames = Seq(latin1, latin1.copy(flags = Utf8Flag)) ++
      Seq("x/../y.txt", "./z.txt", "a/./b").map(file(_, "dots"))
    val badCentralHeader = bytes(entries)
    // The signature of the first central header
    val at = badCentralHeader.indexOfSlice(Seq[Byte]('P', 'K', 1, 2))
    badCentralHeader(at + 1) = 'X'
    (badNames.map(e => bytes(Seq(e))) :+ badCentralHeader).foreach { a =>
      withArchiveBytes(a)(path => zipException(open(path)))
    }
  }

  @Test def dataDescriptors(): Unit = {
    val data = ("streamed " * 1000).getBytes(UTF_8)
    val streamed = Seq(
      Entry("signed.txt", data, dataDescriptor = true),
      Entry("unsigned.txt", data, dataDescriptor = true)
        .copy(descriptorSignature = false),
      Entry("stored.txt", data, method = Stored, dataDescriptor = true),
      Entry("zip64.txt", data, dataDescriptor = true, zip64 = true)
    )
    withBytes(bytes(streamed :+ file("plain.txt", "plain"))) { fs =>
      streamed.foreach { e =>
        val p = fs.getPath(e.name)
        assertArrayEquals(e.name, data, Files.readAllBytes(p))
        assertEquals(e.name, data.length.toLong, Files.size(p))
      }
      assertEquals("plain", readString(fs.getPath("plain.txt")))
    }
  }

  @Test def explicitAndImplicitDirectories(): Unit = {
    val dirs =
      Seq(dir("explicit/"), file("implicit/deep/f.txt", "f"), dir("e/x"))
    withBytes(bytes(dirs)) { fs =>
      Seq("/explicit", "/implicit", "/implicit/deep", "/e", "/e/x").foreach {
        d =>
          assertTrue(d, Files.isDirectory(fs.getPath(d)))
          assertFalse(d, Files.isRegularFile(fs.getPath(d)))
      }
      assertTrue(Files.isRegularFile(fs.getPath("/implicit/deep/f.txt")))
      val top = javaList("/e", "/explicit", "/implicit")
      assertEquals(top, list(fs.getPath("/")))
      assertEquals(javaList("/e/x"), list(fs.getPath("/e")))
      assertEquals(javaList(), list(fs.getPath("/explicit")))
    }
    withBytes(bytes(Nil)) { fs =>
      assertTrue(Files.isDirectory(fs.getPath("/")))
      assertEquals(javaList(), list(fs.getPath("/")))
      assertFalse(Files.exists(fs.getPath("/x")))
    }
  }

  @Test def truncatedArchivesThrow(): Unit = {
    val good = bytes(entries)
    Seq(
      good.take(good.length - 5), // end record cut
      good.take(10), // only part of a local header
      good.drop(good.length - 22) // end record pointing before the file
    ).foreach { archive =>
      // JDK 21 opens the last one as an empty archive
      throwsUnlessJdk(classOf[IOException])(withBytes(archive)(_ => ()))
    }
  }

  /* Archives written by java.util.zip.ZipOutputStream (deflated entries
   * with data descriptors) read the same as through java.util.zip.ZipFile.
   */
  @Test def sameEntriesAsZipFile(): Unit = withTempDir { dir =>
    val archive = dir.resolve("written.jar")
    val out = new ZipOutputStream(new FileOutputStream(archive.toFile()))
    try {
      def put(e: ZipEntry, data: Array[Byte]) = {
        out.putNextEntry(e)
        out.write(data)
        out.closeEntry()
      }
      put(new ZipEntry("META-INF/"), Array.emptyByteArray)
      for (i <- 0 until 50) {
        val data = Array.tabulate[Byte](i * 997)(j => (j * i).toByte)
        put(new ZipEntry(s"pkg/sub$i/Class$i.class"), data)
      }
      val stored = new ZipEntry("stored.bin")
      val data = "stored bytes".getBytes(UTF_8)
      stored.setMethod(ZipEntry.STORED)
      stored.setSize(data.length)
      stored.setCompressedSize(data.length)
      stored.setCrc(crc32(data))
      put(stored, data)
    } finally out.close()

    val zf = new ZipFile(archive.toFile())
    try
      withFs(archive) { fs =>
        val files =
          sorted(Files.walk(fs.getPath("/")).filter(Files.isRegularFile(_)))
        assertEquals(51, files.size())
        assertTrue(Files.isDirectory(fs.getPath("/META-INF")))
        files.forEach { name =>
          val e = zf.getEntry(name.substring(1))
          val p = fs.getPath(name)
          val in = zf.getInputStream(e)
          try assertArrayEquals(name, in.readAllBytes(), Files.readAllBytes(p))
          finally in.close()
          assertEquals(name, e.getSize(), Files.size(p))
          assertEquals(name, e.getCrc(), Files.getAttribute(p, "zip:crc"))
        }
      }
    finally zf.close()
  }

  @Test def compressedSizeNearTheLargestLong(): Unit = {
    assumeFalse("not tried on the JVM, which may not return", executingInJVM)
    val archive = bytes(
      Seq(file("big.txt", "data", Stored).copy(zip64 = true), file("ok", "ok"))
    )
    // The compressed size in the ZIP64 extra field of the central header
    val extra = new Out().u16(0x0001).u16(24).u64(4L).u64(4L).toByteArray()
    val at = archive.indexOfSlice(extra.toSeq) + 12
    assertTrue(at >= 12)
    new Out().u64(Long.MaxValue - 10).toByteArray().copyToArray(archive, at)
    withArchiveBytes(archive) { path =>
      val fs = open(path)
      try {
        assertEquals("ok", readString(fs.getPath("/ok")))
        zipException(Files.readAllBytes(fs.getPath("/big.txt")))
        Files.createDirectory(fs.getPath("/new"))
      } finally
        // The archive cannot be written anew: it stays as it was
        zipException(fs.close())
      assertArrayEquals(archive, Files.readAllBytes(path))
    }
  }
}
