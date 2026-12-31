package org.scalanative.testsuite.javalib.nio.file

import java.nio.ByteBuffer
import java.nio.channels.{
  NonReadableChannelException, NonWritableChannelException
}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.StandardOpenOption._
import java.nio.file._
import java.nio.file.attribute.PosixFilePermissions
import java.util.zip.ZipEntry

import org.junit.Assert._
import org.junit.Assume.assumeFalse
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform.{executingInJVM, isWindows}

import ZipTestArchive._

/* Creating archives and writing entries. */
class ZipFileSystemWriteTest {

  private def buf(s: String) = ByteBuffer.wrap(s.getBytes(UTF_8))

  private def put(p: Path, s: String, opts: OpenOption*): Path =
    Files.write(p, s.getBytes(UTF_8), opts: _*)

  @Test def createAnArchive(): Unit = withTempDir { dir =>
    val archive = dir.resolve("new.zip")
    Seq(env("create" -> "false"), env()).foreach { e =>
      noSuchFile(FileSystems.newFileSystem(jarUri(archive), e))
    }
    assertFalse(Files.exists(archive))
    val fs = create(archive)
    try {
      assertFalse(fs.isReadOnly())
      // The archive exists as an empty one at once
      assertEquals(22L, Files.size(archive))
      assertEquals(javaList(), list(fs.getPath("/")))
    } finally fs.close()
    assertEquals(22L, Files.size(archive))
    assertEquals(javaList(), zipFileContents(archive))
    withFs(archive)(fs => assertEquals(javaList(), list(fs.getPath("/"))))

    val byBoolean = dir.resolve("boolean.zip")
    val created = env("create" -> java.lang.Boolean.TRUE)
    FileSystems.newFileSystem(jarUri(byBoolean), created).close()
    assertEquals(22L, Files.size(byBoolean))
    // "create" opens an existing archive
    val existing = write(dir.resolve("test.zip"), standardEntries)
    val again = create(existing)
    try assertEquals("hello", readString(again.getPath("/a/b/c.txt")))
    finally again.close()
  }

  @Test def compressionOfNewEntries(): Unit = withTempDir { dir =>
    val content = "a" * 32
    Seq[(Seq[(String, Any)], Int)](
      (Nil, ZipEntry.DEFLATED),
      (Seq("noCompression" -> "true"), ZipEntry.STORED),
      (Seq("noCompression" -> java.lang.Boolean.TRUE), ZipEntry.STORED),
      (Seq("noCompression" -> "false"), ZipEntry.DEFLATED),
      (Seq("compressionMethod" -> "STORED"), ZipEntry.STORED),
      (Seq("compressionMethod" -> "DEFLATED"), ZipEntry.DEFLATED)
    ).zipWithIndex.foreach {
      case ((props, method), i) =>
        val archive = dir.resolve(s"m$i.zip")
        val fs = create(archive, props: _*)
        try writeString(fs.getPath("/f.txt"), content)
        finally fs.close()
        assertEquals(javaList("f.txt=" + content), zipFileContents(archive))
        assertEquals(props.toString, method, zipFileMethod(archive, "f.txt"))
    }
    val bzip2 = "compressionMethod" -> "BZIP2"
    illegalArgument(create(dir.resolve("bad.zip"), bzip2).close())
  }

  @Test def outputStreamsAndWriteHelpers(): Unit = withNewArchive { (_, fs) =>
    val path = fs.getPath("/a.txt")
    val out = Files.newOutputStream(path)
    out.write("hello".getBytes(UTF_8))
    // The entry exists once its stream is closed
    assertFalse(Files.exists(path))
    out.close()
    assertTrue(Files.isRegularFile(path))
    assertEquals(5L, Files.size(path))
    out.close()
    assertEquals("hello", readString(path))

    Files.write(fs.getPath("/lines"), javaList("x", "y"))
    assertEquals(javaList("x", "y"), Files.readAllLines(fs.getPath("/lines")))
    val w = Files.newBufferedWriter(fs.getPath("/writer"))
    try w.write("writer")
    finally w.close()
    assertEquals("writer", readString(fs.getPath("/writer")))
    val empty = Files.createFile(fs.getPath("/empty"))
    assertEquals(0L, Files.size(empty))
    alreadyExists(Files.createFile(empty))
    // JDK 21 throws a NullPointerException
    if (!executingInJVM) alreadyExists(Files.createFile(fs.getPath("/")))
  }

  @Test def outputStreamOptions(): Unit = withNewArchive { (_, fs) =>
    val a = writeString(fs.getPath("/a.txt"), "hello")
    val d = Files.createDirectory(fs.getPath("/d"))
    alreadyExists(Files.newOutputStream(a, CREATE_NEW))
    noSuchFile(Files.newOutputStream(fs.getPath("/nope"), WRITE))
    noSuchFile(Files.newOutputStream(fs.getPath("/no/such/x.txt")))
    illegalArgument(Files.newOutputStream(a, READ))
    alreadyExists(Files.newOutputStream(d))
    assertFalse(Files.exists(fs.getPath("/nope")))
    assertFalse(Files.exists(fs.getPath("/no")))
    assertTrue(Files.isDirectory(d))
    assertThrows(classOf[FileSystemException], Files.newInputStream(d))

    // Without TRUNCATE_EXISTING bytes are written over the existing ones;
    // JDK 21 replaces the content
    put(a, "HE", WRITE)
    val overwritten = readString(a)
    if (!(executingInJVM && overwritten == "HE"))
      assertEquals("HEllo", overwritten)
    put(a, "++", APPEND)
    assertEquals(overwritten + "++", readString(a))
    put(a, "t", WRITE, TRUNCATE_EXISTING)
    assertEquals("t", readString(a))
    assertEquals("x", readString(put(fs.getPath("/x"), "x", CREATE, APPEND)))
    assertEquals("y", readString(put(fs.getPath("/y"), "y", CREATE_NEW)))
  }

  @Test def largeEntries(): Unit = withTempDir { dir =>
    val archive = dir.resolve("large.zip")
    val data = new Array[Byte](3 * 1024 * 1024 + 17)
    new java.util.Random(42).nextBytes(data)
    // Compressible as well as incompressible data
    java.util.Arrays.fill(data, 0, 1024 * 1024, 'z'.toByte)
    val fs = create(archive)
    try {
      val out = Files.newOutputStream(fs.getPath("/large.bin"))
      try
        for (i <- 0 until data.length by 7919)
          out.write(data, i, Math.min(7919, data.length - i))
      finally out.close()
      assertArrayEquals(data, Files.readAllBytes(fs.getPath("/large.bin")))
    } finally fs.close()
    withFs(archive) { fs =>
      assertArrayEquals(data, Files.readAllBytes(fs.getPath("/large.bin")))
    }
  }

  @Test def byteChannels(): Unit = withNewArchive { (_, fs) =>
    val p = fs.getPath("/ch.bin")
    val ch = Files.newByteChannel(p, CREATE_NEW, WRITE)
    try {
      assertEquals(6, ch.write(buf("abcdef")))
      assertEquals(6L, ch.position())
      assertEquals(6L, ch.size())
      ch.position(2)
      ch.write(buf("Z"))
      assertEquals(3L, ch.position())
      assertEquals(6L, ch.size())
      // Writing past the end; JDK 21 writes at the end instead
      ch.position(8)
      ch.write(buf("!"))
      if (!executingInJVM) assertEquals(9L, ch.size())
    } finally ch.close()
    assertFalse(ch.isOpen())
    if (!executingInJVM) assertEquals("abZdef\u0000\u0000!", readString(p))

    alreadyExists(Files.newByteChannel(p, CREATE_NEW, WRITE))
    noSuchFile(Files.newByteChannel(fs.getPath("/missing"), WRITE))
    noSuchFile(Files.newByteChannel(fs.getPath("/no/such"), CREATE, WRITE))
    val ro = Files.newByteChannel(p)
    try
      assertThrows(
        classOf[NonWritableChannelException],
        ro.write(ByteBuffer.allocate(1))
      )
    finally ro.close()

    val created = Files.newByteChannel(fs.getPath("/new"), CREATE, WRITE)
    try {
      created.write(buf("x"))
      // JDK 21 returns -1 instead of throwing
      try {
        val n = created.read(ByteBuffer.allocate(4))
        if (!executingInJVM) fail("expected NonReadableChannelException")
        assertEquals(-1, n)
      } catch { case _: NonReadableChannelException => () }
    } finally created.close()
    assertEquals("x", readString(fs.getPath("/new")))
  }

  @Test def byteChannelOnExistingEntry(): Unit = withZipFs(standardEntries) {
    fs =>
      val c = fs.getPath("/a/b/c.txt")
      val ch = Files.newByteChannel(c, READ, WRITE)
      try {
        // JDK 21 drops the content of the entry (a bug)
        if (!executingInJVM || ch.size() != 0L) {
          assertEquals(5L, ch.size())
          val read = ByteBuffer.allocate(64)
          while (ch.read(read) > 0) ()
          assertEquals("hello", new String(read.array(), 0, 5, UTF_8))
        }
        ch.position(0)
        ch.write(buf("J"))
      } finally ch.close()
      val content = readString(c)
      if (!(executingInJVM && content == "J")) assertEquals("Jello", content)

      val top = fs.getPath("/top.txt")
      val app = Files.newByteChannel(top, APPEND)
      try {
        assertEquals(3L, app.position())
        app.write(buf("!"))
      } finally app.close()
      // JDK 21 loses what is appended through a channel (a bug)
      if (!executingInJVM) assertEquals("top!", readString(top))

      val tr = Files.newByteChannel(top, WRITE)
      try {
        tr.truncate(1)
        assertEquals(1L, tr.size())
      } catch {
        // JDK 21 does not truncate entries
        case e: UnsupportedOperationException => if (!executingInJVM) throw e
      } finally tr.close()
      if (!executingInJVM) assertEquals("t", readString(top))

      Files.newByteChannel(fs.getPath("/dir/x"), CREATE, WRITE).close()
      assertEquals(0L, Files.size(fs.getPath("/dir/x")))
  }

  @Test def channelsPastTheEnd(): Unit = withArchive(Nil) { archive =>
    assumeFalse("JDK 21 does not truncate entry channels", executingInJVM)
    withFs(archive) { fs =>
      val ch = Files.newByteChannel(fs.getPath("/gap.bin"), CREATE, WRITE)
      try {
        ch.write(buf("ABCDEF"))
        ch.truncate(2)
        ch.position(4)
        ch.write(buf("X"))
      } finally ch.close()
    }
    val expected = javaList("gap.bin=AB\u0000\u0000X")
    assertEquals(expected, zipInputStreamContents(archive))
    withFs(archive) { fs =>
      // JDK 21 throws IllegalArgumentException
      val far = Files.newByteChannel(fs.getPath("/far.bin"), CREATE, WRITE)
      try {
        far.position(Long.MaxValue - 1)
        ioException(far.write(buf("XY")))
      } finally far.close()
    }
  }

  @Test def closingTheFileSystemClosesWhatIsOpen(): Unit =
    withArchive(standardEntries) { archive =>
      assumeFalse("JDK 21 leaves the channels open", executingInJVM)
      val fs = open(archive)
      val file = fs.getPath("/a/b/c.txt")
      val writer = Files.newByteChannel(fs.getPath("/new"), CREATE, WRITE)
      writer.write(buf("new"))
      val reader = Files.newByteChannel(file)
      val in = Files.newInputStream(file)
      val dirs = Files.newDirectoryStream(fs.getPath("/"))
      fs.close()
      assertFalse(writer.isOpen())
      assertFalse(reader.isOpen())
      ioException(in.read())
      assertThrows(classOf[ClosedDirectoryStreamException], dirs.iterator())
      // The entry being written is given up
      assertFalse(zipFileContents(archive).contains("new=new"))
    }

  @Test def createNewAttributesAndDeleteOnClose(): Unit = withNewArchive {
    (_, fs) =>
      assumeFalse("JDK 21 accepts all three", executingInJVM)
      val path = fs.getPath("/new.txt")
      // A second CREATE_NEW while the first is open
      val first = Files.newOutputStream(path, CREATE_NEW, WRITE)
      alreadyExists(Files.newByteChannel(path, CREATE_NEW, WRITE))
      first.write('a')
      first.close()
      assertEquals("a", readString(path))

      val other = fs.getPath("/other.txt")
      val perms = PosixFilePermissions.fromString("rw-r--r--")
      val attr = PosixFilePermissions.asFileAttribute(perms)
      unsupported(Files.createFile(other, attr))
      assertFalse(Files.exists(other))
      unsupported(Files.newByteChannel(path, READ, DELETE_ON_CLOSE))
      unsupported(Files.newByteChannel(path, WRITE, DELETE_ON_CLOSE))
      unsupported(Files.newOutputStream(path, DELETE_ON_CLOSE))
      assertEquals("a", readString(path))
  }

  @Test def entriesOfRepeatedNamesAreKept(): Unit = {
    val twice = Seq(
      file("twice.txt", "first"),
      file("twice.txt", "second"),
      file("other.txt", "other")
    )
    withArchive(twice) { archive =>
      assumeFalse("JDK 21 keeps one entry of a name", executingInJVM)
      withFs(archive)(fs => writeString(fs.getPath("/new.txt"), "new"))
      val all = "new.txt=new other.txt=other twice.txt=first twice.txt=second"
      assertEquals(
        words(all),
        zipInputStreamContents(archive)
      )
      // Writing an entry of that name replaces both
      withFs(archive)(fs => writeString(fs.getPath("/twice.txt"), "third"))
      val replaced = "new.txt=new other.txt=other twice.txt=third"
      assertEquals(
        words(replaced),
        zipInputStreamContents(archive)
      )
    }
  }

  // An archive of a file "a" and of an entry "a/b" below it
  private def checkEntriesBelowAFile(
      change: FileSystem => Any,
      expected: String*
  ): Unit =
    withArchive(Seq(file("a", "file"), file("a/b", "below"))) { archive =>
      withFs(archive)(change)
      assertEquals(javaList(expected: _*), zipInputStreamContents(archive))
    }

  @Test def writingAFileKeepsEntriesBelowIt(): Unit =
    checkEntriesBelowAFile(
      fs => writeString(fs.getPath("/a"), "new"),
      "a/b=below",
      "a=new"
    )

  @Test def deletingOrMovingAFileKeepsEntriesBelowIt(): Unit = {
    assumeFalse("JDK 21 drops the entries below", executingInJVM)
    checkEntriesBelowAFile(fs => Files.delete(fs.getPath("/a")), "a/b=below")
    checkEntriesBelowAFile(
      fs => Files.move(fs.getPath("/a"), fs.getPath("/c")),
      "a/b=below",
      "c=file"
    )
  }

  @Test def archiveBehindASymbolicLink(): Unit = withTempDir { dir =>
    assumeFalse("symbolic links need privileges on Windows", isWindows)
    assumeFalse("JDK 21 replaces the link with the archive", executingInJVM)
    val real = write(dir.resolve("real.zip"), standardEntries)
    val link = Files.createSymbolicLink(dir.resolve("link.zip"), real)
    withFs(link)(fs => writeString(fs.getPath("/new.txt"), "new"))
    assertTrue(Files.isSymbolicLink(link))
    assertTrue(zipFileContents(real).contains("new.txt=new"))
  }
}
