package org.scalanative.testsuite.javalib.nio.file

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file._
import java.nio.file.attribute.{
  BasicFileAttributeView, BasicFileAttributes, FileTime, PosixFilePermissions
}
import java.util.Arrays
import java.util.zip.{ZipEntry, ZipFile, ZipInputStream}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform.{executingInJVM, isWindows}

import ZipTestArchive._

/* Changing attributes, and writing the changes to the archive. */
class ZipFileSystemPersistenceTest {
  // Whole seconds: the extended timestamp keeps seconds only
  private val m = FileTime.fromMillis(1600000000000L)
  private val a = FileTime.fromMillis(1500000000000L)
  private val c = FileTime.fromMillis(1400000000000L)
  private val old = FileTime.fromMillis(1300000000000L)

  private val perms = PosixFilePermissions.fromString("rwxr-x---")

  private def checkAttributes(fs: FileSystem): Unit = {
    val top = fs.getPath("/top.txt")
    assertEquals(m, Files.getLastModifiedTime(top))
    assertEquals(a, Files.getAttribute(top, "lastAccessTime"))
    assertEquals(perms, Files.getAttribute(top, "zip:permissions"))
    val attrs =
      Files.readAttributes(fs.getPath("/new.txt"), classOf[BasicFileAttributes])
    assertEquals(m, attrs.lastModifiedTime())
    assertEquals(a, attrs.lastAccessTime())
    assertEquals(c, attrs.creationTime())
  }

  @Test def attributesSurviveReopening(): Unit = withArchive(standardEntries) {
    archive =>
      withFs(archive) { fs =>
        val top = fs.getPath("/top.txt")
        Files.setLastModifiedTime(top, m)
        Files.setAttribute(top, "lastAccessTime", a)
        Files.setAttribute(top, "basic:creationTime", c)
        Files.setAttribute(top, "zip:permissions", perms)
        Files.setAttribute(fs.getPath("/dir"), "basic:lastModifiedTime", old)
        Files.setAttribute(fs.getPath("/a/b/c.txt"), "zip:lastModifiedTime", m)
        val view = Files.getFileAttributeView(
          writeString(fs.getPath("/new.txt"), "n"),
          classOf[BasicFileAttributeView]
        )
        view.setTimes(m, a, c)
        // null leaves a time as it is
        view.setTimes(null, null, null)
        checkAttributes(fs)
        assertEquals(c, Files.getAttribute(top, "creationTime"))

        val badValue = java.lang.Long.valueOf(3)
        assertThrows(
          classOf[ClassCastException],
          Files.setAttribute(top, "lastModifiedTime", badValue)
        )
        // JDK 21 throws UnsupportedOperationException
        val unknown =
          if (executingInJVM) classOf[UnsupportedOperationException]
          else classOf[IllegalArgumentException]
        throwsOneOf(classOf[IllegalArgumentException], unknown) {
          Files.setAttribute(top, "basic:foo", m)
        }
        unsupported(Files.setAttribute(top, "posix:permissions", perms))
        noSuchFile(Files.setLastModifiedTime(fs.getPath("/missing"), m))
      }
      withFs(archive) { fs =>
        checkAttributes(fs)
        assertEquals(old, Files.getLastModifiedTime(fs.getPath("/dir")))
        assertEquals(m, Files.getLastModifiedTime(fs.getPath("/a/b/c.txt")))
        assertEquals("top", readString(fs.getPath("/top.txt")))
      }
      // Readers of the MS-DOS time see it too (to the 2 seconds it keeps)
      val zf = new ZipFile(archive.toFile())
      try {
        val dosTime = zf.getEntry("top.txt").getTime()
        assertTrue(Math.abs(m.toMillis() - dosTime) <= 2000L)
      } finally zf.close()
  }

  @Test def changesAreWrittenWhenClosed(): Unit =
    withArchive(standardEntries) { archive =>
      Files.setLastModifiedTime(archive, old)
      val before = Files.readAllBytes(archive)
      def unchanged() = {
        assertTrue(Arrays.equals(before, Files.readAllBytes(archive)))
        assertEquals(old, Files.getLastModifiedTime(archive))
      }
      withFs(archive) { fs =>
        assertEquals("hello", readString(fs.getPath("/a/b/c.txt")))
        Files.readAttributes(fs.getPath("/top.txt"), "zip:*")
        assertEquals(javaList("/a", "/dir", "/top.txt"), list(fs.getPath("/")))
        // Failed changes are no changes
        alreadyExists(Files.createDirectory(fs.getPath("/dir")))
      }
      unchanged()
      withFs(archive) { fs =>
        writeString(fs.getPath("/new.txt"), "new")
        Files.delete(fs.getPath("/top.txt"))
        unchanged()
      }
      val expected = javaList("a/b/c.txt=hello", "dir/=", "new.txt=new")
      assertEquals(expected, zipFileContents(archive))
      assertEquals(expected, zipInputStreamContents(archive))
      assertEquals(ZipEntry.DEFLATED, zipFileMethod(archive, "new.txt"))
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
        .copy(extra = extra),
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
      withFs(archive)(fs => writeString(fs.getPath("/changed.txt"), "new"))
      val after = rawEntries(archive)
      assertEquals(before.keySet, after.keySet)
      // JDK 21 rewrites the extra fields
      def kept(e: RawEntry) = e.copy(
        flags = e.flags & (Utf8Flag | 0x1),
        extra = if (executingInJVM) Nil else e.extra
      )
      for (name <- before.keySet if name != "changed.txt")
        assertEquals(name, kept(before(name)), kept(after(name)))
      withFs(archive) { fs =>
        assertEquals("new", readString(fs.getPath("/changed.txt")))
        assertEquals("cafe", readString(fs.getPath("/caf\u00e9.txt")))
        assertEquals("descriptor", readString(fs.getPath("/described.txt")))
      }
    }
  }

  private def checkPrefixKept(offsetsCountPrefix: Boolean): Unit = {
    val prefix = "#!/bin/sh\necho self-extracting\nexit 0\n".getBytes(UTF_8)
    val base = if (offsetsCountPrefix) prefix.length.toLong else 0L
    withArchiveBytes(prefix ++ bytes(standardEntries, recordedBase = base)) {
      archive =>
        withFs(archive)(fs => writeString(fs.getPath("/new.txt"), "new"))
        val written = Files.readAllBytes(archive)
        // JDK 21 drops the prefix
        if (!executingInJVM)
          assertTrue(
            Arrays.equals(prefix, Arrays.copyOf(written, prefix.length))
          )
        assertEquals(
          javaList("a/b/c.txt=hello", "dir/=", "new.txt=new", "top.txt=top"),
          zipFileContents(archive)
        )
        withFs(archive) { fs =>
          assertEquals("new", readString(fs.getPath("/new.txt")))
          assertEquals("top", readString(fs.getPath("/top.txt")))
        }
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
    withFs(archive)(fs => assertEquals(count, list(fs.getPath("/d")).size()))
    val in = new ZipInputStream(Files.newInputStream(archive))
    try {
      var n = 0
      while (in.getNextEntry() != null) n += 1
      assertEquals(count + 1, n)
    } finally in.close()
    val zf = new ZipFile(archive.toFile())
    try assertEquals(count + 1, zf.size())
    finally zf.close()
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
    withFs(archive) { fs =>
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
      withFs(archive)(fs => writeString(fs.getPath("/new.txt"), "n"))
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
      ioException(fs.close())
      assertTrue(Arrays.equals(before, Files.readAllBytes(archive)))
      assertEquals(javaList(archive.toString), list(sub))
    } finally sub.toFile().setWritable(true)
  }

}
