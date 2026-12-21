package org.scalanative.testsuite.javalib.nio.file

import java.io.IOException
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file._
import java.nio.file.attribute.{
  BasicFileAttributeView, BasicFileAttributes, FileTime, PosixFilePermission,
  PosixFilePermissions
}
import java.util.Arrays
import java.util.zip.ZipEntry

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform.{executingInJVM, isWindows}

import ZipTestArchive._
import ZipTestWriting._

/* W5: attributes, W6: persistence. */
class ZipFileSystemPersistenceTest {
  // Whole seconds: the extended timestamp keeps seconds only
  private val m = FileTime.fromMillis(1600000000000L)
  private val a = FileTime.fromMillis(1500000000000L)
  private val c = FileTime.fromMillis(1400000000000L)
  private val old = FileTime.fromMillis(1300000000000L)

  // W5 -----------------------------------------------------------------------

  @Test def timesSurviveReopening(): Unit = withArchive(standardEntries) {
    archive =>
      update(archive) { fs =>
        Files.setLastModifiedTime(fs.getPath("/top.txt"), m)
        Files.setAttribute(fs.getPath("/dir"), "basic:lastModifiedTime", old)
        Files.setAttribute(fs.getPath("/a/b/c.txt"), "zip:lastModifiedTime", m)
        val created = writeString(fs.getPath("/new.txt"), "n")
        Files
          .getFileAttributeView(created, classOf[BasicFileAttributeView])
          .setTimes(m, a, c)
        // null leaves a time as it is
        Files
          .getFileAttributeView(created, classOf[BasicFileAttributeView])
          .setTimes(null, null, null)
        assertEquals(m, Files.getLastModifiedTime(fs.getPath("/top.txt")))
        val attrs = Files.readAttributes(created, classOf[BasicFileAttributes])
        assertEquals(m, attrs.lastModifiedTime())
        assertEquals(a, attrs.lastAccessTime())
        assertEquals(c, attrs.creationTime())
      }
      update(archive) { fs =>
        assertEquals(m, Files.getLastModifiedTime(fs.getPath("/top.txt")))
        assertEquals(old, Files.getLastModifiedTime(fs.getPath("/dir")))
        assertEquals(m, Files.getLastModifiedTime(fs.getPath("/a/b/c.txt")))
        val attrs = Files.readAttributes(
          fs.getPath("/new.txt"),
          classOf[BasicFileAttributes]
        )
        assertEquals(m, attrs.lastModifiedTime())
        assertEquals(a, attrs.lastAccessTime())
        assertEquals(c, attrs.creationTime())
        assertEquals("top", readString(fs.getPath("/top.txt")))
      }
      // Readers of the MS-DOS time see it too (to the 2 seconds it keeps)
      val zf = new java.util.zip.ZipFile(archive.toFile())
      try
        assertTrue(
          Math.abs(m.toMillis() - zf.getEntry("top.txt").getTime()) <= 2000L
        )
      finally zf.close()
  }

  @Test def setAttribute(): Unit = withArchive(standardEntries) { archive =>
    update(archive) { fs =>
      val top = fs.getPath("/top.txt")
      Files.setAttribute(top, "lastAccessTime", a)
      Files.setAttribute(top, "basic:creationTime", c)
      assertEquals(a, Files.getAttribute(top, "lastAccessTime"))
      assertEquals(c, Files.getAttribute(top, "creationTime"))
      val perms = PosixFilePermissions.fromString("rwxr-x---")
      Files.setAttribute(top, "zip:permissions", perms)
      assertEquals(perms, Files.getAttribute(top, "zip:permissions"))
      assertThrows(
        classOf[ClassCastException],
        Files.setAttribute(top, "lastModifiedTime", java.lang.Long.valueOf(3))
      )
      // JDK 21 throws UnsupportedOperationException
      try {
        Files.setAttribute(top, "basic:foo", m)
        fail("expected an exception")
      } catch {
        case _: IllegalArgumentException      => ()
        case e: UnsupportedOperationException => if (!executingInJVM) throw e
      }
      assertThrows(
        classOf[UnsupportedOperationException],
        Files.setAttribute(top, "posix:permissions", perms)
      )
      assertThrows(
        classOf[NoSuchFileException],
        Files.setLastModifiedTime(fs.getPath("/missing"), m)
      )
    }
    update(archive) { fs =>
      assertEquals(
        PosixFilePermissions.fromString("rwxr-x---"),
        Files.getAttribute(fs.getPath("/top.txt"), "zip:permissions")
      )
      assertEquals(
        a,
        Files.getAttribute(fs.getPath("/top.txt"), "lastAccessTime")
      )
    }
  }

  // W6 -----------------------------------------------------------------------

  @Test def changesAppearWhenClosed(): Unit = withArchive(standardEntries) {
    archive =>
      val before = Files.readAllBytes(archive)
      val fs = open(archive)
      try {
        writeString(fs.getPath("/new.txt"), "new")
        Files.delete(fs.getPath("/top.txt"))
        assertTrue(Arrays.equals(before, Files.readAllBytes(archive)))
      } finally fs.close()
      assertEquals(
        javaList("a/b/c.txt=hello", "dir/=", "new.txt=new"),
        zipFileContents(archive)
      )
      assertEquals(
        javaList("a/b/c.txt=hello", "dir/=", "new.txt=new"),
        zipInputStreamContents(archive)
      )
      assertEquals(ZipEntry.DEFLATED, zipFileMethod(archive, "new.txt"))
  }

  @Test def unchangedArchivesAreNotWritten(): Unit =
    withArchive(standardEntries) { archive =>
      Files.setLastModifiedTime(archive, old)
      val before = Files.readAllBytes(archive)
      update(archive) { fs =>
        assertEquals("hello", readString(fs.getPath("/a/b/c.txt")))
        Files.readAttributes(fs.getPath("/top.txt"), "zip:*")
        assertEquals(javaList("/a", "/dir", "/top.txt"), list(fs.getPath("/")))
        // Failed changes are no changes
        assertThrows(
          classOf[FileAlreadyExistsException],
          Files.createDirectory(fs.getPath("/dir"))
        )
      }
      assertTrue(Arrays.equals(before, Files.readAllBytes(archive)))
      assertEquals(old, Files.getLastModifiedTime(archive))
    }

  @Test def unchangedEntriesAreKept(): Unit = {
    val extra = Array[Byte](0x34, 0x12, 2, 0, 7, 9)
    // JDK 21 refuses archives with encrypted entries
    val encrypted =
      if (executingInJVM) Nil
      else
        Seq(
          // Encrypted (data not decrypted here), sizes after the data
          Entry(
            "encrypted.bin",
            data = "secret".getBytes(UTF_8),
            method = Stored,
            flags = 0x1,
            dataDescriptor = true,
            rawData = Array.tabulate[Byte](18)(i => (i * 7).toByte),
            recordedSize = 6L
          )
        )
    val entries = Seq(
      file("stored.txt", "stored data", method = Stored)
        .copy(centralExtra = extra, localExtra = extra),
      file("described.txt", "descriptor").copy(dataDescriptor = true),
      file("comment.txt", "c").copy(comment = "note".getBytes(UTF_8)),
      // UTF-8 without the language encoding flag
      file("caf\u00e9.txt", "cafe"),
      file("flagged-\u00fc.txt", "u").copy(flags = Utf8Flag),
      file("changed.txt", "old"),
      dir("dir/")
    ) ++ encrypted
    withArchive(entries) { archive =>
      val before = rawEntries(archive)
      update(archive)(fs => writeString(fs.getPath("/changed.txt"), "new"))
      val after = rawEntries(archive)
      assertEquals(before.keySet, after.keySet)
      for (name <- before.keySet if name != "changed.txt") {
        val (b, n) = (before(name), after(name))
        assertEquals(name, b.name, n.name)
        assertEquals(name, b.data, n.data)
        assertEquals(name, b.method, n.method)
        assertEquals(name, b.crc, n.crc)
        assertEquals(name, b.size, n.size)
        assertEquals(name, b.dosTime, n.dosTime)
        assertEquals(name, b.comment, n.comment)
        assertEquals(
          name,
          b.flags & (Utf8Flag | 0x1),
          n.flags & (Utf8Flag | 0x1)
        )
        // JDK 21 rewrites the extra fields
        if (!executingInJVM) assertEquals(name, b.extra, n.extra)
      }
      update(archive) { fs =>
        assertEquals("new", readString(fs.getPath("/changed.txt")))
        assertEquals("cafe", readString(fs.getPath("/caf\u00e9.txt")))
        assertEquals("descriptor", readString(fs.getPath("/described.txt")))
      }
    }
  }

  private def checkPrefixKept(offsetsCountPrefix: Boolean): Unit =
    withTempDir { dir =>
      val prefix = "#!/bin/sh\necho self-extracting\nexit 0\n".getBytes(UTF_8)
      val archive = dir.resolve("sfx.zip")
      val base = if (offsetsCountPrefix) prefix.length.toLong else 0L
      Files.write(
        archive,
        prefix ++ bytes(standardEntries, recordedBase = base)
      )
      update(archive)(fs => writeString(fs.getPath("/new.txt"), "new"))
      val written = Files.readAllBytes(archive)
      // JDK 21 drops the prefix
      if (!executingInJVM)
        assertTrue(Arrays.equals(prefix, Arrays.copyOf(written, prefix.length)))
      assertEquals(
        javaList("a/b/c.txt=hello", "dir/=", "new.txt=new", "top.txt=top"),
        zipFileContents(archive)
      )
      update(archive) { fs =>
        assertEquals("new", readString(fs.getPath("/new.txt")))
        assertEquals("top", readString(fs.getPath("/top.txt")))
      }
    }

  @Test def prefixIsKept(): Unit = checkPrefixKept(offsetsCountPrefix = true)

  @Test def prefixNotCountedByOffsetsIsKept(): Unit = {
    // JDK 21 does not finish writing such an archive
    assumeFalse("JDK 21 hangs", executingInJVM)
    checkPrefixKept(offsetsCountPrefix = false)
  }

  @Test def manyEntries(): Unit = withTempDir { dir =>
    val archive = dir.resolve("many.zip")
    val count = 70000
    val fs = create(archive)
    try {
      Files.createDirectory(fs.getPath("/d"))
      var i = 0
      while (i < count) {
        Files.createFile(fs.getPath("/d/" + i))
        i += 1
      }
    } finally fs.close()
    update(archive) { fs =>
      val s = Files.list(fs.getPath("/d"))
      try assertEquals(count.toLong, s.count())
      finally s.close()
    }
    val in = new java.util.zip.ZipInputStream(Files.newInputStream(archive))
    try {
      var n = 0
      while (in.getNextEntry() != null) n += 1
      assertEquals(count + 1, n)
    } finally in.close()
    // The ZipFile of javalib does not read ZIP64 archives
    if (executingInJVM) {
      val zf = new java.util.zip.ZipFile(archive.toFile())
      try assertEquals(count + 1, zf.size())
      finally zf.close()
    }
  }

  @Test def entriesOver4GiB(): Unit = withTempDir { dir =>
    val archive = dir.resolve("big.zip")
    val size = (1L << 32) + 1000L
    val chunk = new Array[Byte](1 << 20)
    val fs = create(archive)
    try {
      val out = Files.newOutputStream(fs.getPath("/big"))
      try {
        var written = 0L
        while (written < size) {
          val n = Math.min(chunk.length.toLong, size - written).toInt
          out.write(chunk, 0, n)
          written += n
        }
        out.write('!')
      } finally out.close()
      writeString(fs.getPath("/after"), "after")
    } finally fs.close()
    update(archive) { fs =>
      val big = fs.getPath("/big")
      assertEquals(size + 1, Files.size(big))
      assertEquals("after", readString(fs.getPath("/after")))
      val in = Files.newInputStream(big)
      try {
        val buf = new Array[Byte](1 << 20)
        var total = 0L
        var last = -1
        var n = in.read(buf)
        while (n >= 0) {
          if (n > 0) last = buf(n - 1)
          total += n
          n = in.read(buf)
        }
        assertEquals(size + 1, total)
        assertEquals('!'.toInt, last)
      } finally in.close()
    }
  }

  @Test def archivePermissionsAreKept(): Unit = withArchive(standardEntries) {
    archive =>
      assumeFalse("POSIX permissions", isWindows)
      val perms = PosixFilePermissions.fromString("rw-r-----")
      Files.setPosixFilePermissions(archive, perms)
      update(archive)(fs => writeString(fs.getPath("/new.txt"), "n"))
      assertEquals(perms, Files.getPosixFilePermissions(archive))
  }

  @Test def failedWriteKeepsTheArchive(): Unit = withTempDir { dir =>
    assumeFalse("directory permissions", isWindows)
    val sub = Files.createDirectory(dir.resolve("sub"))
    val archive = write(sub.resolve("test.zip"), standardEntries)
    val before = Files.readAllBytes(archive)
    val fs = open(archive)
    writeString(fs.getPath("/new.txt"), "n")
    sub.toFile().setWritable(false)
    try {
      assumeFalse("running as root?", Files.isWritable(sub))
      assertThrows(classOf[IOException], fs.close())
      assertTrue(Arrays.equals(before, Files.readAllBytes(archive)))
      assertEquals(javaList(archive.toString), list(sub))
    } finally sub.toFile().setWritable(true)
  }

}
