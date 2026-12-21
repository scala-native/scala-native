package org.scalanative.testsuite.javalib.nio.file

import java.io.IOException
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file._
import java.util.zip.ZipException

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform.{executingInJVM, isWindows}

import ZipTestArchive._

/* R3: what the zip file system understands of the archive format. */
class ZipFileSystemFormatTest {

  private val entries = Seq(
    file("a/b/c.txt", "hello"),
    file("stored.txt", "stored content", method = Stored),
    dir("d/"),
    file("d/e.txt", "in d")
  )

  private def checkEntries(fs: FileSystem): Unit = {
    assertEquals("hello", readString(fs.getPath("/a/b/c.txt")))
    assertEquals("stored content", readString(fs.getPath("/stored.txt")))
    assertEquals("in d", readString(fs.getPath("/d/e.txt")))
    assertTrue(Files.isDirectory(fs.getPath("/d")))
    assertTrue(Files.isDirectory(fs.getPath("/a/b")))
    assertEquals(
      javaList(
        "/",
        "/a",
        "/a/b",
        "/a/b/c.txt",
        "/d",
        "/d/e.txt",
        "/stored.txt"
      ),
      walk(fs.getPath("/"))
    )
  }

  private def withBytes[T](archive: Array[Byte])(body: FileSystem => T): T =
    withTempDir { dir =>
      val path = Files.write(dir.resolve("test.zip"), archive)
      val fs = open(path)
      try body(fs)
      finally fs.close()
    }

  @Test def plainArchive(): Unit = withBytes(bytes(entries))(checkEntries)

  @Test def archiveWithComment(): Unit = {
    val comment = ("an archive comment " * 20).getBytes(UTF_8)
    withBytes(bytes(entries, comment = comment))(checkEntries)
  }

  @Test def archiveWithCommentLookingLikeARecord(): Unit = {
    // The comment contains the signature of an end of central directory record
    val comment = Array[Byte]('P', 'K', 5, 6, 1, 2, 3, 4, 'P', 'K', 5, 6)
    withBytes(bytes(entries, comment = comment))(checkEntries)
  }

  @Test def archiveWithEntryComments(): Unit = {
    val commented =
      entries.map(e => e.copy(comment = ("about " + e.name).getBytes(UTF_8)))
    withBytes(bytes(commented))(checkEntries)
  }

  @Test def prefixedArchiveWithOffsetsRelativeToArchive(): Unit = {
    val prefix = Array.fill[Byte](1000)('#')
    withBytes(prefix ++ bytes(entries))(checkEntries)
  }

  @Test def prefixedArchiveWithOffsetsRelativeToFile(): Unit = {
    val prefix = Array.fill[Byte](777)(0x7f)
    withBytes(prefix ++ bytes(entries, recordedBase = prefix.length))(
      checkEntries
    )
  }

  @Test def zip64Records(): Unit =
    withBytes(bytes(entries, zip64Records = true))(checkEntries)

  @Test def zip64ExtraFields(): Unit =
    withBytes(bytes(entries.map(_.copy(zip64 = true)), zip64Records = true)) {
      fs =>
        checkEntries(fs)
        assertEquals(5L, Files.size(fs.getPath("/a/b/c.txt")))
    }

  @Test def zip64ExtraFieldsWithoutZip64Records(): Unit =
    withBytes(bytes(entries.map(_.copy(zip64 = true))))(checkEntries)

  @Test def prefixedZip64ArchiveWithOffsetsRelativeToFile(): Unit = {
    val prefix = Array.fill[Byte](4321)(1)
    val archive = bytes(
      entries.map(_.copy(zip64 = true)),
      zip64Records = true,
      recordedBase = prefix.length
    )
    withBytes(prefix ++ archive)(checkEntries)
  }

  @Test def prefixedZip64ArchiveWithOffsetsRelativeToArchive(): Unit = {
    val prefix = Array.fill[Byte](4321)(1)
    val archive =
      prefix ++ bytes(entries.map(_.copy(zip64 = true)), zip64Records = true)
    // JDK 21 rejects it ("bad central directory size")
    try withBytes(archive)(checkEntries)
    catch { case _: ZipException if executingInJVM => () }
  }

  @Test def zip64RecordWithExtensibleData(): Unit = {
    val data = Array.fill[Byte](16)(7)
    withBytes(
      bytes(entries, zip64Records = true, zip64ExtensibleData = data)
    )(checkEntries)
  }

  @Test def prefixedZip64ArchiveWithExtensibleData(): Unit = {
    val prefix = Array.fill[Byte](1000)(1)
    val data = Array.fill[Byte](16)(7)
    val archive =
      prefix ++ bytes(entries, zip64Records = true, zip64ExtensibleData = data)
    // JDK 21 rejects it, like the one without extensible data
    try withBytes(archive)(checkEntries)
    catch { case _: ZipException if executingInJVM => () }
  }

  @Test def prefixedZip64ArchiveWithLargeExtensibleData(): Unit = {
    val prefix = Array.fill[Byte](1000)(1)
    val data = Array.fill[Byte](200000)(7)
    val archive =
      prefix ++ bytes(entries, zip64Records = true, zip64ExtensibleData = data)
    try withBytes(archive)(checkEntries)
    catch { case _: ZipException if executingInJVM => () }
  }

  @Test def prefixWithAZip64SignatureAtTheRecordedOffset(): Unit = {
    assumeFalse("JDK 21 reads a record at the recorded offset", executingInJVM)
    val archive = bytes(entries, zip64Records = true)
    // The prefix has the size of the archive: at the offset recorded for
    // the ZIP64 end record, it has a signature but no matching size
    val prefix = new Array[Byte](archive.length)
    val recorded = archive.length - 20 - 22 - 56
    prefix(recorded) = 0x50
    prefix(recorded + 1) = 0x4b
    prefix(recorded + 2) = 0x06
    prefix(recorded + 3) = 0x06
    withBytes(prefix ++ archive)(checkEntries)
  }

  @Test def zip64RecordLookalikeInEntryData(): Unit = {
    // A classic archive: a stored entry starts with something like a ZIP64
    // end record of no entries, whose size ends it at a locator lookalike
    // in the comment of the last central header
    val payload = new Array[Byte](200000)
    def archive(size: Long): Array[Byte] = {
      val data = new java.io.ByteArrayOutputStream()
      le32(data, 0x06064b50L)
      le64(data, size)
      for (_ <- 0 until 11) le32(data, 0)
      data.write(payload, 0, payload.length)
      val locator = new java.io.ByteArrayOutputStream()
      le32(locator, 0x07064b50L)
      le32(locator, 0)
      le64(locator, 0)
      le32(locator, 1)
      bytes(
        Seq(
          Entry(
            "payload.bin",
            data.toByteArray(),
            method = Stored,
            comment = locator.toByteArray()
          )
        )
      )
    }
    val probe = archive(0)
    val record = probe.indices
      .find(i =>
        probe(i) == 0x50 && probe(i + 1) == 0x4b && probe(i + 2) == 0x06 &&
          probe(i + 3) == 0x06
      )
      .get
    val locatorPosition = probe.length - 22 - 20
    withBytes(archive(locatorPosition - record - 12)) { fs =>
      assertEquals(
        56L + payload.length,
        Files.size(fs.getPath("/payload.bin"))
      )
    }
  }

  @Test def classicArchiveEndingLikeALocator(): Unit = {
    // The last central header's comment looks like a ZIP64 end of central
    // directory locator, with an offset which overflows when added to
    val locator = new java.io.ByteArrayOutputStream()
    le32(locator, 0x07064b50L)
    le32(locator, 0)
    le64(locator, Long.MaxValue)
    le32(locator, 1)
    val last = entries.last.copy(comment = locator.toByteArray())
    withJdkReadFailure(withBytes(bytes(entries.init :+ last))(checkEntries))
  }

  @Test def classicArchiveWithZip64RecordBeforeALocator(): Unit = {
    // As above, after something like a ZIP64 end record of no entries,
    // which the offset of the locator cannot point to
    val comment = new java.io.ByteArrayOutputStream()
    le32(comment, 0x06064b50L)
    le64(comment, Zip64EndSize - 12)
    for (_ <- 0 until (Zip64EndSize - 12) / 4) le32(comment, 0)
    le32(comment, 0x07064b50L)
    le32(comment, 0)
    le64(comment, Long.MaxValue)
    le32(comment, 1)
    val last = entries.last.copy(comment = comment.toByteArray())
    withJdkReadFailure(withBytes(bytes(entries.init :+ last))(checkEntries))
  }

  // JDK 21 fails to read at the offset of the locator on Linux and Windows
  private def withJdkReadFailure(body: => Unit): Unit =
    try body
    catch { case _: IOException if executingInJVM => () }

  private final val Zip64EndSize = 56

  @Test def moreThan65535Entries(): Unit = {
    val count = 70000
    val many = (0 until count).map(i =>
      Entry("e/" + i, ("v" + i).getBytes(UTF_8), method = Stored)
    )
    withBytes(bytes(many)) { fs =>
      var n = 0
      val stream = Files.newDirectoryStream(fs.getPath("/e"))
      try stream.forEach(_ => n += 1)
      finally stream.close()
      assertEquals(count, n)
      assertEquals("v0", readString(fs.getPath("/e/0")))
      assertEquals("v65535", readString(fs.getPath("/e/65535")))
      assertEquals("v69999", readString(fs.getPath("/e/69999")))
    }
  }

  @Test def offsetsAbove4GiB(): Unit = {
    // A sparse file: the hole costs no disk space on APFS, ext4 or tmpfs
    assumeFalse("no sparse files by default on NTFS", isWindows)
    val at = 5L << 30
    val big = Seq(
      file("x.txt", "after the hole").copy(zip64 = true),
      file("y.txt", "second", method = Stored).copy(zip64 = true)
    )
    withTempDir { dir =>
      val path =
        writeAt(dir.resolve("big.zip"), at, bytes(big, recordedBase = at))
      val fs = open(path)
      try {
        assertEquals("after the hole", readString(fs.getPath("/x.txt")))
        assertEquals("second", readString(fs.getPath("/y.txt")))
        assertEquals(6L, Files.size(fs.getPath("/y.txt")))
      } finally fs.close()
    }
  }

  @Test def sizesAbove4GiBInZip64ExtraField(): Unit = {
    /* Only the recorded sizes are large: reading the attributes must not
     * need the data.
     */
    val size = (4L << 30) + 17
    val big = Entry(
      "big.bin",
      method = Stored,
      rawData = Array.emptyByteArray,
      recordedSize = size,
      zip64 = true
    )
    withBytes(
      bytes(Seq(big, file("small.txt", "small")), zip64Records = true)
    ) { fs =>
      assertEquals(size, Files.size(fs.getPath("/big.bin")))
      assertEquals(size, Files.getAttribute(fs.getPath("/big.bin"), "size"))
      assertEquals("small", readString(fs.getPath("/small.txt")))
    }
  }

  @Test def storedAndDeflatedEntries(): Unit = {
    val data = (0 until 100000).map(i => (i * 31 % 251).toByte).toArray
    withBytes(
      bytes(
        Seq(
          Entry("deflated.bin", data, method = Deflated),
          Entry("stored.bin", data, method = Stored),
          Entry("empty.bin", Array.emptyByteArray, method = Deflated),
          Entry("emptyStored.bin", Array.emptyByteArray, method = Stored)
        )
      )
    ) { fs =>
      assertArrayEquals(data, Files.readAllBytes(fs.getPath("/deflated.bin")))
      assertArrayEquals(data, Files.readAllBytes(fs.getPath("/stored.bin")))
      assertEquals(0, Files.readAllBytes(fs.getPath("/empty.bin")).length)
      assertEquals(0, Files.readAllBytes(fs.getPath("/emptyStored.bin")).length)
    }
  }

  @Test def unsupportedCompressionMethod(): Unit = {
    val archive = bytes(
      Seq(
        Entry("bzip2.bin", "data".getBytes(UTF_8), method = 12),
        file("ok.txt", "ok")
      )
    )
    // JDK 21 refuses to open the archive, reading the entry is enough
    withTempDir { dir =>
      val path = Files.write(dir.resolve("m.zip"), archive)
      try {
        val fs = open(path)
        try {
          assertEquals("ok", readString(fs.getPath("/ok.txt")))
          assertThrows(
            classOf[ZipException],
            Files.readAllBytes(fs.getPath("/bzip2.bin"))
          )
          assertThrows(
            classOf[ZipException],
            Files.newInputStream(fs.getPath("/bzip2.bin")).read()
          )
        } finally fs.close()
      } catch { case _: ZipException if executingInJVM => () }
    }
  }

  @Test def utf8NamesWithFlag(): Unit = {
    val name = "\u00fc\u00e9\u4e2d\ud83d\ude00.txt"
    withBytes(bytes(Seq(file(name, "flagged").copy(flags = Utf8Flag)))) { fs =>
      assertEquals(javaList("/" + name), list(fs.getPath("/")))
      assertEquals("flagged", readString(fs.getPath(name)))
    }
  }

  @Test def utf8NamesWithoutFlag(): Unit = {
    // Decoded as UTF-8 by default, like JDK 21
    val name = "caf\u00e9/\u00e9t\u00e9.txt"
    withBytes(bytes(Seq(file(name, "unflagged")))) { fs =>
      assertEquals(javaList("/caf\u00e9"), list(fs.getPath("/")))
      assertEquals("unflagged", readString(fs.getPath(name)))
    }
  }

  @Test def namesWhichAreNotUtf8(): Unit = {
    val latin1 = Entry(
      "latin1",
      "x".getBytes(UTF_8),
      rawName = Array[Byte]('c', 'a', 'f', 0xe9.toByte)
    )
    Seq(latin1, latin1.copy(flags = Utf8Flag)).foreach { e =>
      withTempDir { dir =>
        val path = Files.write(dir.resolve("names.zip"), bytes(Seq(e)))
        assertThrows(classOf[ZipException], open(path))
      }
    }
  }

  @Test def namesWithDotElementsAreRejected(): Unit =
    Seq("x/../y.txt", "./z.txt", "a/./b").foreach { name =>
      withTempDir { dir =>
        val path =
          Files.write(dir.resolve("dots.zip"), bytes(Seq(file(name, "dots"))))
        assertThrows(classOf[ZipException], open(path))
      }
    }

  @Test def namesWithLeadingOrRepeatedSlashes(): Unit =
    withBytes(bytes(Seq(file("/abs.txt", "abs"), file("p//q.txt", "pq")))) {
      fs =>
        assertEquals(
          javaList("/", "/abs.txt", "/p", "/p/q.txt"),
          walk(fs.getPath("/"))
        )
        assertEquals("abs", readString(fs.getPath("/abs.txt")))
        assertEquals("pq", readString(fs.getPath("/p/q.txt")))
    }

  @Test def dataDescriptors(): Unit = {
    val data = ("streamed " * 1000).getBytes(UTF_8)
    val streamed = Seq(
      Entry("signed.txt", data, dataDescriptor = true),
      Entry(
        "unsigned.txt",
        data,
        dataDescriptor = true,
        descriptorSignature = false
      ),
      Entry("stored.txt", data, method = Stored, dataDescriptor = true),
      Entry("zip64.txt", data, dataDescriptor = true, zip64 = true),
      file("plain.txt", "plain")
    )
    withBytes(bytes(streamed)) { fs =>
      Seq("signed.txt", "unsigned.txt", "stored.txt", "zip64.txt").foreach {
        name =>
          assertArrayEquals(name, data, Files.readAllBytes(fs.getPath(name)))
          assertEquals(name, data.length.toLong, Files.size(fs.getPath(name)))
      }
      assertEquals("plain", readString(fs.getPath("plain.txt")))
    }
  }

  @Test def explicitAndImplicitDirectories(): Unit =
    withBytes(
      bytes(
        Seq(dir("explicit/"), file("implicit/deep/f.txt", "f"), dir("e2/x/"))
      )
    ) { fs =>
      Seq("/explicit", "/implicit", "/implicit/deep", "/e2", "/e2/x").foreach {
        d =>
          assertTrue(d, Files.isDirectory(fs.getPath(d)))
          assertFalse(d, Files.isRegularFile(fs.getPath(d)))
      }
      assertTrue(Files.isRegularFile(fs.getPath("/implicit/deep/f.txt")))
      assertEquals(
        javaList("/e2", "/explicit", "/implicit"),
        list(fs.getPath("/"))
      )
      assertEquals(javaList("/e2/x"), list(fs.getPath("/e2")))
      assertEquals(0, list(fs.getPath("/explicit")).size())
    }

  @Test def emptyArchive(): Unit = withBytes(bytes(Nil)) { fs =>
    assertTrue(Files.isDirectory(fs.getPath("/")))
    assertEquals(0, list(fs.getPath("/")).size())
    assertFalse(Files.exists(fs.getPath("/x")))
  }

  @Test def truncatedArchivesThrow(): Unit = {
    val good = bytes(entries)
    Seq(
      good.take(good.length - 5), // end record cut
      good.take(10), // only part of a local header
      good.drop(good.length - 22) // end record pointing before the file
    ).foreach { archive =>
      withTempDir { dir =>
        val path = Files.write(dir.resolve("t.zip"), archive)
        try {
          val fs = open(path)
          fs.close()
          // JDK 21 opens the last one as an empty archive
          if (!executingInJVM) fail("expected an exception")
        } catch { case _: IOException => () }
      }
    }
  }

  @Test def corruptedCentralDirectoryThrows(): Unit = {
    val good = bytes(entries)
    val cdStart = indexOf(good, Array[Byte]('P', 'K', 1, 2))
    val broken = good.clone()
    broken(cdStart + 1) = 'X' // signature of the first central header
    withTempDir { dir =>
      val path = Files.write(dir.resolve("c.zip"), broken)
      assertThrows(classOf[ZipException], open(path))
    }
  }

  private def indexOf(haystack: Array[Byte], needle: Array[Byte]): Int =
    haystack.indices
      .find(i => haystack.slice(i, i + needle.length).sameElements(needle))
      .get
}
