package org.scalanative.testsuite.javalib.nio.file

import java.io.{BufferedReader, IOException, InputStream}
import java.nio.ByteBuffer
import java.nio.channels.{NonWritableChannelException, SeekableByteChannel}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file._
import java.nio.file.attribute.BasicFileAttributes
import java.util.zip.{CRC32, ZipException}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform.executingInJVM

import ZipTestArchive._

/* R5 to R8: reading entries, listing directories, queries and path
 * matchers.
 */
class ZipFileSystemReadTest {

  private val pattern: Array[Byte] =
    (0 until 100000).map(i => (i * 31 % 251).toByte).toArray

  private val entries = standardEntries ++ Seq(
    Entry("pattern.bin", pattern),
    Entry("pattern-stored.bin", pattern, method = Stored),
    file("lines.txt", "first\nsecond\r\nthird"),
    file("dir/x.txt", "x"),
    file("dir/y.md", "y"),
    file("dir/sub/z.txt", "z")
  )

  // R5 ----------------------------------------------------------------------

  @Test def readAllBytesAndStreams(): Unit = withZipFs(entries) { fs =>
    assertArrayEquals(pattern, Files.readAllBytes(fs.getPath("/pattern.bin")))
    assertArrayEquals(
      pattern,
      Files.readAllBytes(fs.getPath("pattern-stored.bin"))
    )
    val in = Files.newInputStream(fs.getPath("/a/b/c.txt"))
    try {
      assertEquals('h'.toInt, in.read())
      val rest = new Array[Byte](10)
      assertEquals(4, readFully(in, rest))
      assertEquals("ello", new String(rest, 0, 4, UTF_8))
      assertEquals(-1, in.read())
      assertEquals(-1, in.read(rest, 0, rest.length))
    } finally in.close()
  }

  @Test def inputStreamSkipAndAvailable(): Unit = withZipFs(entries) { fs =>
    Seq("/pattern.bin", "/pattern-stored.bin").foreach { name =>
      val in = Files.newInputStream(fs.getPath(name))
      try {
        assertEquals(name, 99990L, skipFully(in, 99990L))
        val next = in.read()
        /* JDK 21 bug: skipping before the first read of a stored entry
         * returns the wrong bytes afterwards.
         */
        if (!(executingInJVM && name.contains("stored")))
          assertEquals(name, pattern(99990) & 0xff, next)
        val rest = new Array[Byte](100)
        assertEquals(name, 9, readFully(in, rest))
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

  @Test def readClosedInputStreamThrows(): Unit = withZipFs(entries) { fs =>
    val in = Files.newInputStream(fs.getPath("/a/b/c.txt"))
    in.close()
    in.close()
    assertThrows(classOf[IOException], in.read())
  }

  @Test def linesAndReaders(): Unit = withZipFs(entries) { fs =>
    val lines = Files.readAllLines(fs.getPath("/lines.txt"))
    assertEquals(javaList("first", "second", "third"), lines)

    val stream = Files.lines(fs.getPath("/lines.txt"))
    try assertEquals(3L, stream.count())
    finally stream.close()

    val reader: BufferedReader =
      Files.newBufferedReader(fs.getPath("/lines.txt"))
    try {
      assertEquals("first", reader.readLine())
      assertEquals("second", reader.readLine())
      assertEquals("third", reader.readLine())
      assertNull(reader.readLine())
    } finally reader.close()
  }

  @Test def largeEntryIsStreamed(): Unit = {
    // 64 MiB of data: compressed to little, streamed in small reads
    val chunk = (0 until 65536).map(i => (i % 13).toByte).toArray
    val repeats = 1024
    val data = {
      val all = new Array[Byte](chunk.length * repeats)
      var i = 0
      while (i < repeats) {
        System.arraycopy(chunk, 0, all, i * chunk.length, chunk.length)
        i += 1
      }
      all
    }
    val expectedCrc = crc32(data)
    val archive = bytes(Seq(Entry("big.bin", data)))
    withTempDir { dir =>
      val path = Files.write(dir.resolve("big.zip"), archive)
      val fs = open(path)
      try {
        val in = Files.newInputStream(fs.getPath("/big.bin"))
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
          assertEquals(data.length.toLong, total)
          assertEquals(expectedCrc, crc.getValue())
        } finally in.close()
      } finally fs.close()
    }
  }

  @Test def byteChannel(): Unit = withZipFs(entries) { fs =>
    Seq("/pattern.bin", "/pattern-stored.bin").foreach { name =>
      val ch: SeekableByteChannel = Files.newByteChannel(fs.getPath(name))
      try {
        assertTrue(ch.isOpen())
        assertEquals(name, pattern.length.toLong, ch.size())
        assertEquals(name, 0L, ch.position())
        val buf = ByteBuffer.allocate(4)

        ch.position(50000)
        assertEquals(name, 4, ch.read(buf))
        assertEquals(name, pattern(50000), buf.get(0))
        assertEquals(name, 50004L, ch.position())

        // Backwards
        buf.clear()
        ch.position(10)
        assertEquals(name, 4, ch.read(buf))
        assertEquals(name, pattern(10), buf.get(0))
        assertEquals(name, pattern(13), buf.get(3))

        // At and beyond the end
        buf.clear()
        ch.position(pattern.length.toLong - 2)
        assertEquals(name, 2, ch.read(buf))
        buf.clear()
        assertEquals(name, -1, ch.read(buf))
        ch.position(200000)
        buf.clear()
        assertEquals(name, -1, ch.read(buf))

        assertThrows(classOf[IllegalArgumentException], ch.position(-1))
        assertThrows(
          classOf[NonWritableChannelException],
          ch.write(ByteBuffer.allocate(1))
        )
        assertThrows(classOf[NonWritableChannelException], ch.truncate(0))
      } finally ch.close()
      assertFalse(ch.isOpen())
    }
  }

  @Test def byteChannelReadsEverything(): Unit = withZipFs(entries) { fs =>
    val ch = fs
      .provider()
      .newByteChannel(
        fs.getPath("/pattern.bin"),
        java.util.Collections.singleton(StandardOpenOption.READ)
      )
    try {
      val buf = ByteBuffer.allocate(pattern.length + 10)
      while (ch.read(buf) >= 0) ()
      buf.flip()
      val read = new Array[Byte](buf.remaining())
      buf.get(read)
      assertArrayEquals(pattern, read)
    } finally ch.close()
  }

  @Test def readingDirectoriesAndMissingEntriesThrows(): Unit =
    withZipFs(entries) { fs =>
      // NoSuchFileException or "is a directory", both FileSystemExceptions
      Seq("/a", "/dir", "/", "/nope").foreach { name =>
        val p = fs.getPath(name)
        assertThrows(classOf[FileSystemException], Files.readAllBytes(p))
        assertThrows(classOf[FileSystemException], Files.newInputStream(p))
        assertThrows(classOf[FileSystemException], Files.newByteChannel(p))
      }
      assertThrows(
        classOf[NoSuchFileException],
        Files.newInputStream(fs.getPath("/nope"))
      )
    }

  @Test def inputStreamWithWriteOptionThrows(): Unit = withZipFs(entries) {
    fs =>
      assertThrows(
        classOf[UnsupportedOperationException],
        Files.newInputStream(fs.getPath("/a/b/c.txt"), StandardOpenOption.WRITE)
      )
  }

  @Test def streamsOpenedBeforeCloseOfFileSystem(): Unit =
    withArchive(entries) { archive =>
      val fs = open(archive)
      val in = Files.newInputStream(fs.getPath("/pattern.bin"))
      val ch = Files.newByteChannel(fs.getPath("/pattern-stored.bin"))
      fs.close()
      // JDK 21 keeps the channel readable; here closing the file system
      // closes both
      if (!executingInJVM) assertFalse(ch.isOpen())
      try in.read()
      catch { case _: ClosedFileSystemException | _: IOException => () }
      try ch.read(ByteBuffer.allocate(4))
      catch { case _: ClosedFileSystemException | _: IOException => () }
      in.close()
      ch.close()
    }

  @Test def corruptedDataThrows(): Unit = {
    val broken = Entry(
      "bad.bin",
      "data".getBytes(UTF_8),
      rawData = Array[Byte](0xff.toByte, 0xff.toByte, 0xff.toByte, 1, 2)
    )
    val truncated = {
      val full = deflate(pattern)
      Entry("cut.bin", pattern, rawData = full.take(full.length / 2))
    }
    withZipFs(Seq(broken, truncated, file("ok.txt", "ok"))) { fs =>
      Seq("/bad.bin", "/cut.bin").foreach { name =>
        assertThrows(classOf[IOException], Files.readAllBytes(fs.getPath(name)))
        val in = Files.newInputStream(fs.getPath(name))
        try
          assertThrows(
            classOf[IOException], {
              val buf = new Array[Byte](4096)
              while (in.read(buf) >= 0) ()
            }
          )
        finally in.close()
      }
      assertEquals("ok", readString(fs.getPath("/ok.txt")))
    }
  }

  @Test def wrongCrcThrows(): Unit = {
    val wrong = file("crc.txt", "content").copy(recordedCrc = 12345L)
    withZipFs(Seq(wrong)) { fs =>
      try {
        Files.readAllBytes(fs.getPath("/crc.txt"))
        // JDK 21 does not check the CRC when reading
        if (!executingInJVM) fail("expected ZipException")
      } catch { case _: ZipException => () }
    }
  }

  // R6 ----------------------------------------------------------------------

  @Test def directoryStreams(): Unit = withZipFs(entries) { fs =>
    val all = new java.util.ArrayList[String]()
    val stream = Files.newDirectoryStream(fs.getPath("/dir"))
    try stream.forEach(p => all.add(p.toString))
    finally stream.close()
    java.util.Collections.sort(all)
    assertEquals(javaList("/dir/sub", "/dir/x.txt", "/dir/y.md"), all)

    val globbed = new java.util.ArrayList[String]()
    val globStream = Files.newDirectoryStream(fs.getPath("/dir"), "*.txt")
    try globStream.forEach(p => globbed.add(p.toString))
    finally globStream.close()
    assertEquals(javaList("/dir/x.txt"), globbed)

    val filtered = new java.util.ArrayList[String]()
    val filterStream = Files.newDirectoryStream(
      fs.getPath("dir"),
      new DirectoryStream.Filter[Path] {
        def accept(p: Path): Boolean = Files.isDirectory(p)
      }
    )
    try filterStream.forEach(p => filtered.add(p.toString))
    finally filterStream.close()
    assertEquals(javaList("dir/sub"), filtered)
  }

  @Test def directoryStreamIteratorRules(): Unit = withZipFs(entries) { fs =>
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
  }

  @Test def walkWithMaxDepth(): Unit = withZipFs(standardEntries) { fs =>
    assertEquals(
      javaList("/a", "/a/b"),
      sorted(Files.walk(fs.getPath("/a"), 1))
    )
    assertEquals(javaList("/"), sorted(Files.walk(fs.getPath("/"), 0)))
  }

  @Test def walkFileTree(): Unit = withZipFs(entries) { fs =>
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
    assertEquals(
      javaList("/dir/sub/z.txt=z", "/dir/x.txt=x", "/dir/y.md=y"),
      visited
    )
    assertEquals(2, dirs)
  }

  @Test def find(): Unit = withZipFs(entries) { fs =>
    val found = sorted(
      Files.find(
        fs.getPath("/"),
        Int.MaxValue,
        (p: Path, attrs: BasicFileAttributes) =>
          attrs.isRegularFile() && p.toString.endsWith(".txt")
      )
    )
    assertEquals(
      javaList(
        "/a/b/c.txt",
        "/dir/sub/z.txt",
        "/dir/x.txt",
        "/lines.txt",
        "/top.txt"
      ),
      found
    )
  }

  @Test def listingNonDirectoriesThrows(): Unit = withZipFs(entries) { fs =>
    assertThrows(
      classOf[NotDirectoryException],
      Files.list(fs.getPath("/top.txt"))
    )
    assertThrows(
      classOf[NotDirectoryException],
      Files.newDirectoryStream(fs.getPath("/a/b/c.txt"))
    )
    // JDK 21: NotDirectoryException for a missing directory too
    try {
      Files.list(fs.getPath("/nope")).close()
      fail("expected an exception")
    } catch {
      case _: NotDirectoryException => ()
      case _: NoSuchFileException   => ()
    }
  }

  // R7 ----------------------------------------------------------------------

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
  }

  @Test def isSameFile(): Unit = withZipFs(standardEntries) { fs =>
    val file = fs.getPath("/a/b/c.txt")
    assertTrue(Files.isSameFile(file, fs.getPath("a/b/./c.txt")))
    assertTrue(Files.isSameFile(file, file))
    assertFalse(Files.isSameFile(file, fs.getPath("/top.txt")))
    assertFalse(Files.isSameFile(file, Paths.get("/a/b/c.txt")))
    assertThrows(
      classOf[NoSuchFileException],
      Files.isSameFile(file, fs.getPath("/nope"))
    )
  }

  @Test def checkAccess(): Unit = withZipFs(standardEntries) { fs =>
    val provider = fs.provider()
    provider.checkAccess(fs.getPath("/a/b/c.txt"))
    provider.checkAccess(fs.getPath("/a"), AccessMode.READ)
    assertThrows(
      classOf[NoSuchFileException],
      provider.checkAccess(fs.getPath("/nope"))
    )
    assertThrows(
      classOf[IOException],
      provider.checkAccess(fs.getPath("/a/b/c.txt"), AccessMode.EXECUTE)
    )
  }

  @Test def fileStore(): Unit = withArchive(standardEntries) { archive =>
    val fs = open(archive)
    try {
      val store = Files.getFileStore(fs.getPath("/a/b/c.txt"))
      val stores = fs.getFileStores().iterator()
      assertEquals(store.name(), stores.next().name())
      assertEquals("zipfs", store.`type`())
      assertTrue(store.name(), store.name().contains("test.zip"))
      assertEquals(Files.size(archive), store.getTotalSpace())
      assertTrue(store.getUsableSpace() >= 0)
      assertTrue(store.getUnallocatedSpace() >= 0)
      assertEquals(
        Files.size(archive),
        store.getAttribute("totalSpace").asInstanceOf[Long]
      )
      assertTrue(store.supportsFileAttributeView("basic"))
      assertTrue(store.supportsFileAttributeView("zip"))
      assertFalse(store.supportsFileAttributeView("posix"))
      assertTrue(
        store.supportsFileAttributeView(
          classOf[java.nio.file.attribute.BasicFileAttributeView]
        )
      )
      assertFalse(
        store.supportsFileAttributeView(
          classOf[java.nio.file.attribute.PosixFileAttributeView]
        )
      )
      assertThrows(
        classOf[UnsupportedOperationException],
        store.getAttribute("foo")
      )
      assertThrows(
        classOf[NoSuchFileException],
        Files.getFileStore(fs.getPath("/nope"))
      )
    } finally fs.close()
  }

  // R8 ----------------------------------------------------------------------

  @Test def pathMatchers(): Unit = withZipFs(standardEntries) { fs =>
    val file = fs.getPath("/a/b/c.txt")
    assertTrue(fs.getPathMatcher("glob:**/*.txt").matches(file))
    assertFalse(fs.getPathMatcher("glob:*.txt").matches(file))
    assertTrue(fs.getPathMatcher("glob:*.txt").matches(file.getFileName()))
    assertTrue(fs.getPathMatcher("glob:/a/*/c.{txt,md}").matches(file))
    assertFalse(fs.getPathMatcher("glob:/a/*/C.TXT").matches(file))
    assertTrue(fs.getPathMatcher("glob:/a/?/[a-c].txt").matches(file))
    assertTrue(fs.getPathMatcher("glob:/a/**").matches(file))
    assertFalse(fs.getPathMatcher("glob:/a/*").matches(file))
    assertTrue(fs.getPathMatcher("regex:/a/.*").matches(file))
    assertFalse(fs.getPathMatcher("regex:a/.*").matches(file))
    assertTrue(fs.getPathMatcher("GLOB:*.txt").matches(fs.getPath("x.txt")))
    assertThrows(
      classOf[UnsupportedOperationException],
      fs.getPathMatcher("foo:bar")
    )
    assertThrows(
      classOf[IllegalArgumentException],
      fs.getPathMatcher("nocolon")
    )
  }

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
}
