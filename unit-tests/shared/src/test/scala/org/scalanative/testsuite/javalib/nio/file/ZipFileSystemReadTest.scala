package org.scalanative.testsuite.javalib.nio.file

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.NonWritableChannelException
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file._
import java.nio.file.attribute.{
  BasicFileAttributeView, BasicFileAttributes, PosixFileAttributeView
}
import java.util.Collections.singleton
import java.util.zip.{CRC32, ZipException}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform.executingInJVM

import ZipTestArchive._

/* Reading entries, listing directories, queries and path matchers. */
class ZipFileSystemReadTest {

  private val pattern: Array[Byte] =
    (0 until 100000).map(i => (i * 31 % 251).toByte).toArray

  private val patterns = Seq("/pattern.bin", "/pattern-stored.bin")

  private val entries = standardEntries ++ Seq(
    Entry("pattern.bin", pattern),
    Entry("pattern-stored.bin", pattern, method = Stored),
    Entry("empty.bin"),
    Entry("empty-stored.bin", method = Stored),
    file("lines.txt", "first\nsecond\r\nthird"),
    file("dir/x.txt", "x"),
    file("dir/y.md", "y"),
    file("dir/sub/z.txt", "z")
  )

  private def readFully(in: InputStream, buf: Array[Byte]): Int = {
    var total = 0
    var n = 0
    while (total < buf.length && {
          n = in.read(buf, total, buf.length - total); n > 0
        })
      total += n
    total
  }

  private def skipFully(in: InputStream, count: Long): Long = {
    var total = 0L
    var n = 1L
    while (total < count && n > 0) {
      n = in.skip(count - total)
      total += n
    }
    total
  }

  /* Reads `in` to its end, then closes it: the count and CRC of the bytes. */
  private def drain(in: InputStream): (Long, Long) =
    try {
      val crc = new CRC32()
      val buf = new Array[Byte](4096)
      var total = 0L
      var n = in.read(buf)
      while (n >= 0) {
        crc.update(buf, 0, n)
        total += n
        n = in.read(buf)
      }
      (total, crc.getValue())
    } finally in.close()

  @Test def readAllBytesStreamsAndLines(): Unit = withZipFs(entries) { fs =>
    patterns.foreach { n =>
      assertArrayEquals(n, pattern, Files.readAllBytes(fs.getPath(n)))
    }
    Seq("/empty.bin", "/empty-stored.bin").foreach { n =>
      assertEquals(n, 0, Files.readAllBytes(fs.getPath(n)).length)
    }

    val lines = fs.getPath("/lines.txt")
    val expected = javaList("first", "second", "third")
    assertEquals(expected, Files.readAllLines(lines))
    val stream = Files.lines(lines)
    try assertEquals(3L, stream.count())
    finally stream.close()
    val reader = Files.newBufferedReader(lines)
    try {
      expected.forEach(l => assertEquals(l, reader.readLine()))
      assertNull(reader.readLine())
    } finally reader.close()

    // Last: on JDK 21 closing twice breaks the reading of other entries
    val in = Files.newInputStream(fs.getPath("/a/b/c.txt"))
    assertEquals('h'.toInt, in.read())
    val rest = new Array[Byte](10)
    assertEquals(4, readFully(in, rest))
    assertEquals("ello", new String(rest, 0, 4, UTF_8))
    assertEquals(-1, in.read())
    assertEquals(-1, in.read(rest, 0, rest.length))
    in.close()
    in.close()
    ioException(in.read())
  }

  @Test def inputStreamSkipAndAvailable(): Unit = withZipFs(entries) { fs =>
    patterns.foreach { name =>
      val in = Files.newInputStream(fs.getPath(name))
      try {
        assertEquals(name, 99990L, skipFully(in, 99990L))
        val next = in.read()
        // JDK 21 bug: skipping before the first read of a stored entry
        // returns the wrong bytes afterwards
        if (!(executingInJVM && name.contains("stored")))
          assertEquals(name, pattern(99990) & 0xff, next)
        assertEquals(name, 9, readFully(in, new Array[Byte](100)))
        assertEquals(name, -1, in.read())
        assertEquals(name, 0, in.available())
      } finally in.close()
      val again = Files.newInputStream(fs.getPath(name))
      try {
        assertEquals(name, pattern(0) & 0xff, again.read())
        assertEquals(name, 1000L, skipFully(again, 1000L))
        assertEquals(name, pattern(1001) & 0xff, again.read())
        assertEquals(name, pattern.length - 1002, again.available())
      } finally again.close()
    }
  }

  @Test def largeEntryIsStreamed(): Unit = {
    // 64 MiB of data: compressed to little, streamed in small reads
    val data = new Array[Byte](64 << 20)
    for (i <- 0 until data.length) data(i) = (i % 65536 % 13).toByte
    withZipFs(Seq(Entry("big.bin", data))) { fs =>
      val read = drain(Files.newInputStream(fs.getPath("/big.bin")))
      assertEquals((data.length.toLong, crc32(data)), read)
    }
  }

  @Test def byteChannel(): Unit = withZipFs(entries) { fs =>
    patterns.foreach { name =>
      val ch = Files.newByteChannel(fs.getPath(name))
      try {
        assertTrue(ch.isOpen())
        assertEquals(name, pattern.length.toLong, ch.size())
        assertEquals(name, 0L, ch.position())
        val buf = ByteBuffer.allocate(4)
        def readAt(pos: Long): Int = {
          buf.clear()
          ch.position(pos)
          ch.read(buf)
        }
        assertEquals(name, 4, readAt(50000))
        assertEquals(name, pattern(50000), buf.get(0))
        assertEquals(name, 50004L, ch.position())
        // Backwards
        assertEquals(name, 4, readAt(10))
        assertEquals(name, pattern(10), buf.get(0))
        assertEquals(name, pattern(13), buf.get(3))
        // At and beyond the end
        assertEquals(name, 2, readAt(pattern.length - 2L))
        assertEquals(name, -1, readAt(pattern.length))
        assertEquals(name, -1, readAt(200000))

        illegalArgument(ch.position(-1))
        val nonWritable = classOf[NonWritableChannelException]
        assertThrows(nonWritable, ch.write(ByteBuffer.allocate(1)))
        assertThrows(nonWritable, ch.truncate(0))
      } finally ch.close()
      assertFalse(ch.isOpen())
    }
    // Through the provider, read in one go
    val p = fs.getPath("/pattern.bin")
    val ch = fs.provider().newByteChannel(p, singleton(StandardOpenOption.READ))
    try {
      val buf = ByteBuffer.allocate(pattern.length + 10)
      while (ch.read(buf) >= 0) ()
      assertArrayEquals(pattern, buf.array().take(buf.position()))
    } finally ch.close()
  }

  @Test def readingDirectoriesAndMissingEntriesThrows(): Unit =
    withZipFs(entries) { fs =>
      // NoSuchFileException or "is a directory", both FileSystemExceptions
      Seq("/a", "/dir", "/", "/nope").foreach { name =>
        val p = fs.getPath(name)
        val e = classOf[FileSystemException]
        assertThrows(e, Files.readAllBytes(p))
        assertThrows(e, Files.newInputStream(p))
        assertThrows(e, Files.newByteChannel(p))
      }
      noSuchFile(Files.newInputStream(fs.getPath("/nope")))
      val c = fs.getPath("/a/b/c.txt")
      unsupported(Files.newInputStream(c, StandardOpenOption.WRITE))
    }

  @Test def corruptedDataThrows(): Unit = {
    val full = deflate(pattern)
    val archive = Seq(
      Entry("bad.bin", Array[Byte](1), rawData = Array[Byte](-1, -1, -1, 1)),
      Entry("cut.bin", pattern, rawData = full.take(full.length / 2)),
      file("crc.txt", "content").copy(recordedCrc = 12345L),
      file("ok.txt", "ok")
    )
    withZipFs(archive) { fs =>
      Seq("/bad.bin", "/cut.bin").foreach { name =>
        ioException(Files.readAllBytes(fs.getPath(name)))
        ioException(drain(Files.newInputStream(fs.getPath(name))))
      }
      // JDK 21 does not check the CRC when reading
      throwsUnlessJdk(classOf[ZipException]) {
        Files.readAllBytes(fs.getPath("/crc.txt"))
      }
      assertEquals("ok", readString(fs.getPath("/ok.txt")))
    }
  }

  @Test def channelRefusesAReadOnlyBuffer(): Unit = withZipFs(entries) { fs =>
    // JDK 21 does otherwise
    if (!executingInJVM) patterns.foreach { name =>
      val ch = Files.newByteChannel(fs.getPath(name))
      try {
        illegalArgument(ch.read(ByteBuffer.allocate(4).asReadOnlyBuffer()))
        // Nothing was consumed
        val buf = ByteBuffer.allocate(1)
        assertEquals(name, 1, ch.read(buf))
        assertEquals(name, pattern(0), buf.get(0))
      } finally ch.close()
    }
  }

  @Test def corruptedDataThrowsOnChannels(): Unit = {
    def readAll(p: Path): Unit = {
      val ch = Files.newByteChannel(p)
      try {
        val buf = ByteBuffer.allocate(64)
        while (ch.read(buf) >= 0) buf.clear()
      } finally ch.close()
    }
    val archive = Seq(
      file("crc.txt", "content").copy(recordedCrc = 12345L),
      file("stored.txt", "content", Stored).copy(recordedCrc = 12345L),
      // More bytes stored than the size of the entry
      file("sizes.txt", "content", Stored).copy(recordedSize = 3L),
      file("ok.txt", "ok", Stored)
    )
    // JDK 21 does not check the CRC when reading; the sizes it may refuse
    try
      withZipFs(archive) { fs =>
        Seq("/crc.txt", "/stored.txt").foreach { name =>
          throwsUnlessJdk(classOf[ZipException])(readAll(fs.getPath(name)))
        }
        if (!executingInJVM) {
          zipException(readAll(fs.getPath("/sizes.txt")))
          zipException(Files.readAllBytes(fs.getPath("/sizes.txt")))
        }
        readAll(fs.getPath("/ok.txt"))
      }
    catch { case _: ZipException if executingInJVM => () }
  }

  // Directories -------------------------------------------------------------

  @Test def directoryStreams(): Unit = withZipFs(entries) { fs =>
    val dir = fs.getPath("/dir")
    assertEquals(
      javaList("/dir/sub", "/dir/x.txt", "/dir/y.md"),
      sorted(Files.newDirectoryStream(dir))
    )
    val txt = sorted(Files.newDirectoryStream(dir, "*.txt"))
    assertEquals(javaList("/dir/x.txt"), txt)
    val onlyDirs = new DirectoryStream.Filter[Path] {
      def accept(p: Path): Boolean = Files.isDirectory(p)
    }
    val dirs = sorted(Files.newDirectoryStream(fs.getPath("dir"), onlyDirs))
    assertEquals(javaList("dir/sub"), dirs)

    val stream = Files.newDirectoryStream(fs.getPath("/"))
    val it = stream.iterator()
    assertThrows(classOf[IllegalStateException], stream.iterator())
    stream.close()
    stream.close()
    assertFalse(it.hasNext())
    assertThrows(classOf[NoSuchElementException], it.next())
    val closed = Files.newDirectoryStream(fs.getPath("/"))
    closed.close()
    // JDK 21: ClosedDirectoryStreamException, an IllegalStateException
    assertThrows(classOf[IllegalStateException], closed.iterator())

    val notDir = classOf[NotDirectoryException]
    assertThrows(notDir, Files.newDirectoryStream(fs.getPath("/a/b/c.txt")))
    assertThrows(notDir, Files.list(fs.getPath("/top.txt")))
    // JDK 21: NotDirectoryException for a missing directory too
    throwsOneOf(notDir, classOf[NoSuchFileException]) {
      Files.list(fs.getPath("/nope")).close()
    }
  }

  @Test def listAndWalk(): Unit = withZipFs(standardEntries) { fs =>
    assertEquals(javaList("/a", "/dir", "/top.txt"), list(fs.getPath("/")))
    assertEquals(javaList("a/b"), list(fs.getPath("a")))
    assertEquals(javaList("a", "dir", "top.txt"), list(fs.getPath("")))
    assertEquals(
      javaList("/", "/a", "/a/b", "/a/b/c.txt", "/dir", "/top.txt"),
      walk(fs.getPath("/"))
    )
    assertEquals(javaList("a", "a/b", "a/b/c.txt"), walk(fs.getPath("a")))
    val depth1 = sorted(Files.walk(fs.getPath("/a"), 1))
    assertEquals(javaList("/a", "/a/b"), depth1)
    assertEquals(javaList("/"), sorted(Files.walk(fs.getPath("/"), 0)))
  }

  @Test def walkFileTreeAndFind(): Unit = withZipFs(entries) { fs =>
    val visited = new java.util.ArrayList[String]()
    var dirs = 0
    Files.walkFileTree(
      fs.getPath("/dir"),
      new SimpleFileVisitor[Path] {
        override def preVisitDirectory(
            d: Path,
            attrs: BasicFileAttributes
        ): FileVisitResult = {
          assertTrue(attrs.isDirectory())
          dirs += 1
          FileVisitResult.CONTINUE
        }
        override def visitFile(
            f: Path,
            attrs: BasicFileAttributes
        ): FileVisitResult = {
          assertTrue(attrs.isRegularFile())
          visited.add(f.toString + "=" + readString(f))
          FileVisitResult.CONTINUE
        }
      }
    )
    java.util.Collections.sort(visited)
    val expected = javaList("/dir/sub/z.txt=z", "/dir/x.txt=x", "/dir/y.md=y")
    assertEquals(expected, visited)
    assertEquals(2, dirs)

    val found = Files.find(
      fs.getPath("/"),
      Int.MaxValue,
      (p: Path, attrs: BasicFileAttributes) =>
        attrs.isRegularFile() && p.toString.endsWith(".txt")
    )
    val txt = "/a/b/c.txt /dir/sub/z.txt /dir/x.txt /lines.txt /top.txt"
    assertEquals(words(txt), sorted(found))
  }

  // Queries -----------------------------------------------------------------

  @Test def queries(): Unit = withZipFs(standardEntries) { fs =>
    val file = fs.getPath("/a/b/c.txt")
    val missing = fs.getPath("/nope")
    assertTrue(Files.exists(file))
    assertFalse(Files.notExists(file))
    assertFalse(Files.exists(missing))
    assertTrue(Files.notExists(missing))
    assertTrue(Files.exists(fs.getPath("/a"), LinkOption.NOFOLLOW_LINKS))
    assertFalse(Files.exists(missing, LinkOption.NOFOLLOW_LINKS))
    assertTrue(Files.isReadable(file))
    assertTrue(Files.isReadable(fs.getPath("/a")))
    assertFalse(Files.isReadable(missing))
    assertFalse(Files.isExecutable(file))
    assertFalse(Files.isHidden(file))
    assertFalse(Files.isHidden(fs.getPath("/")))
    assertFalse(Files.isWritable(missing))

    assertTrue(Files.isSameFile(file, fs.getPath("a/b/./c.txt")))
    assertTrue(Files.isSameFile(file, file))
    assertFalse(Files.isSameFile(file, fs.getPath("/top.txt")))
    assertFalse(Files.isSameFile(file, Paths.get("/a/b/c.txt")))
    noSuchFile(Files.isSameFile(file, missing))

    val provider = fs.provider()
    provider.checkAccess(file)
    provider.checkAccess(fs.getPath("/a"), AccessMode.READ)
    noSuchFile(provider.checkAccess(missing))
    ioException(provider.checkAccess(file, AccessMode.EXECUTE))
  }

  @Test def fileStore(): Unit = withArchive(standardEntries) { archive =>
    withFs(archive) { fs =>
      val store = Files.getFileStore(fs.getPath("/a/b/c.txt"))
      assertEquals(store.name(), fs.getFileStores().iterator().next().name())
      assertEquals("zipfs", store.`type`())
      assertTrue(store.name(), store.name().contains("test.zip"))
      assertEquals(Files.size(archive), store.getTotalSpace())
      assertEquals(Files.size(archive), store.getAttribute("totalSpace"))
      assertTrue(store.getUsableSpace() >= 0)
      assertTrue(store.getUnallocatedSpace() >= 0)
      assertTrue(store.supportsFileAttributeView("basic"))
      assertTrue(store.supportsFileAttributeView("zip"))
      assertFalse(store.supportsFileAttributeView("posix"))
      val (basic, posix) =
        (classOf[BasicFileAttributeView], classOf[PosixFileAttributeView])
      assertTrue(store.supportsFileAttributeView(basic))
      assertFalse(store.supportsFileAttributeView(posix))
      unsupported(store.getAttribute("foo"))
      noSuchFile(Files.getFileStore(fs.getPath("/nope")))
    }
  }

  @Test def pathMatchers(): Unit = withZipFs(standardEntries) { fs =>
    val file = "/a/b/c.txt"
    Seq(
      ("glob:**/*.txt", file, true),
      ("glob:*.txt", file, false),
      ("glob:*.txt", "c.txt", true),
      ("glob:/a/*/c.{txt,md}", file, true),
      ("glob:/a/*/C.TXT", file, false),
      ("glob:/a/?/[a-c].txt", file, true),
      ("glob:/a/**", file, true),
      ("glob:/a/*", file, false),
      ("regex:/a/.*", file, true),
      ("regex:a/.*", file, false),
      ("GLOB:*.txt", "x.txt", true)
    ).foreach {
      case (pattern, path, expected) =>
        val matches = fs.getPathMatcher(pattern).matches(fs.getPath(path))
        assertEquals(pattern + " " + path, expected, matches)
    }
    unsupported(fs.getPathMatcher("foo:bar"))
    illegalArgument(fs.getPathMatcher("nocolon"))
  }
}
