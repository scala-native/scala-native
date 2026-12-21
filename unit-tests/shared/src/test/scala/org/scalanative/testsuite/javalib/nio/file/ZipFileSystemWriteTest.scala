package org.scalanative.testsuite.javalib.nio.file

import java.io.{BufferedWriter, IOException}
import java.nio.ByteBuffer
import java.nio.channels.{
  NonReadableChannelException, NonWritableChannelException, SeekableByteChannel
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
import ZipTestWriting._

/* W1: creating archives, W2: writing entries. */
class ZipFileSystemWriteTest {

  // W1 -----------------------------------------------------------------------

  @Test def createMakesAnEmptyArchive(): Unit = withTempDir { dir =>
    val archive = dir.resolve("new.zip")
    val fs = create(archive)
    try {
      assertFalse(fs.isReadOnly())
      // The archive exists as an empty one at once
      assertTrue(Files.exists(archive))
      assertEquals(22L, Files.size(archive))
      assertEquals(javaList(), list(fs.getPath("/")))
    } finally fs.close()
    assertEquals(22L, Files.size(archive))
    assertEquals(javaList(), zipFileContents(archive))
    update(archive)(fs => assertEquals(javaList(), list(fs.getPath("/"))))
  }

  @Test def createAcceptsBooleanTrue(): Unit = withTempDir { dir =>
    val archive = dir.resolve("new.zip")
    val fs = FileSystems.newFileSystem(
      jarUri(archive),
      env("create" -> java.lang.Boolean.TRUE)
    )
    fs.close()
    assertEquals(22L, Files.size(archive))
  }

  @Test def missingArchiveWithoutCreate(): Unit = withTempDir { dir =>
    val archive = dir.resolve("new.zip")
    assertThrows(
      classOf[NoSuchFileException],
      FileSystems.newFileSystem(jarUri(archive), env("create" -> "false"))
    )
    assertThrows(
      classOf[NoSuchFileException],
      FileSystems.newFileSystem(jarUri(archive), env())
    )
    assertFalse(Files.exists(archive))
  }

  @Test def createOpensAnExistingArchive(): Unit =
    withArchive(standardEntries) { archive =>
      val fs = create(archive)
      try assertEquals("hello", readString(fs.getPath("/a/b/c.txt")))
      finally fs.close()
    }

  @Test def compressionOfNewEntries(): Unit = withTempDir { dir =>
    def methodWith(props: (String, Any)*): Int = {
      val archive = dir.resolve("m" + props.hashCode() + ".zip")
      val fs = create(archive, props: _*)
      try writeString(fs.getPath("/f.txt"), "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
      finally fs.close()
      assertEquals(
        javaList("f.txt=aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"),
        zipFileContents(archive)
      )
      zipFileMethod(archive, "f.txt")
    }
    assertEquals(ZipEntry.DEFLATED, methodWith())
    assertEquals(ZipEntry.STORED, methodWith("noCompression" -> "true"))
    assertEquals(
      ZipEntry.STORED,
      methodWith("noCompression" -> java.lang.Boolean.TRUE)
    )
    assertEquals(ZipEntry.DEFLATED, methodWith("noCompression" -> "false"))
    assertEquals(ZipEntry.STORED, methodWith("compressionMethod" -> "STORED"))
    assertEquals(
      ZipEntry.DEFLATED,
      methodWith("compressionMethod" -> "DEFLATED")
    )
    assertThrows(
      classOf[IllegalArgumentException],
      create(dir.resolve("bad.zip"), "compressionMethod" -> "BZIP2").close()
    )
  }

  // W2 -----------------------------------------------------------------------

  @Test def outputStreamEntryVisibleWhenClosed(): Unit =
    withNewArchive { (archive, fs) =>
      val path = fs.getPath("/a.txt")
      val out = Files.newOutputStream(path)
      out.write("hello".getBytes(UTF_8))
      assertFalse(Files.exists(path))
      out.close()
      assertTrue(Files.exists(path))
      assertTrue(Files.isRegularFile(path))
      assertEquals(5L, Files.size(path))
      assertEquals("hello", readString(path))
      // Closing again changes nothing
      out.close()
      assertEquals("hello", readString(path))
    }

  @Test def writeHelpers(): Unit = withNewArchive { (archive, fs) =>
    Files.write(fs.getPath("/bytes"), "bytes".getBytes(UTF_8))
    Files.write(fs.getPath("/lines"), java.util.Arrays.asList("x", "y"))
    val w: BufferedWriter = Files.newBufferedWriter(fs.getPath("/writer"))
    try w.write("writer")
    finally w.close()
    Files.createFile(fs.getPath("/empty"))
    assertEquals("bytes", readString(fs.getPath("/bytes")))
    assertEquals(
      java.util.Arrays.asList("x", "y"),
      Files.readAllLines(fs.getPath("/lines"))
    )
    assertEquals("writer", readString(fs.getPath("/writer")))
    assertEquals(0L, Files.size(fs.getPath("/empty")))
    assertThrows(
      classOf[FileAlreadyExistsException],
      Files.createFile(fs.getPath("/empty"))
    )
    // JDK 21 throws a NullPointerException
    if (!executingInJVM)
      assertThrows(
        classOf[FileAlreadyExistsException],
        Files.createFile(fs.getPath("/"))
      )
  }

  @Test def outputStreamOptions(): Unit = withNewArchive { (archive, fs) =>
    val a = writeString(fs.getPath("/a.txt"), "hello")
    Files.createDirectory(fs.getPath("/d"))

    assertThrows(
      classOf[FileAlreadyExistsException],
      Files.newOutputStream(a, CREATE_NEW)
    )
    assertThrows(
      classOf[NoSuchFileException],
      Files.newOutputStream(fs.getPath("/nope"), WRITE)
    )
    assertFalse(Files.exists(fs.getPath("/nope")))
    assertThrows(
      classOf[NoSuchFileException],
      Files.newOutputStream(fs.getPath("/no/such/x.txt"))
    )
    assertFalse(Files.exists(fs.getPath("/no")))
    assertThrows(
      classOf[IllegalArgumentException],
      Files.newOutputStream(a, READ)
    )
    assertThrows(
      classOf[FileAlreadyExistsException],
      Files.newOutputStream(fs.getPath("/d"))
    )
    assertTrue(Files.isDirectory(fs.getPath("/d")))

    /* Without TRUNCATE_EXISTING bytes are written over the existing ones;
     * JDK 21 replaces the content
     */
    Files.write(a, "HE".getBytes(UTF_8), WRITE)
    val overwritten = readString(a)
    if (!(executingInJVM && overwritten == "HE"))
      assertEquals("HEllo", overwritten)
    Files.write(a, "++".getBytes(UTF_8), APPEND)
    assertEquals(overwritten + "++", readString(a))
    Files.write(a, "t".getBytes(UTF_8), WRITE, TRUNCATE_EXISTING)
    assertEquals("t", readString(a))
    Files.write(fs.getPath("/new.txt"), "x".getBytes(UTF_8), CREATE, APPEND)
    assertEquals("x", readString(fs.getPath("/new.txt")))
    Files.write(fs.getPath("/new2.txt"), "y".getBytes(UTF_8), CREATE_NEW)
    assertEquals("y", readString(fs.getPath("/new2.txt")))
    assertThrows(
      classOf[FileSystemException],
      Files.newInputStream(fs.getPath("/d"))
    )
  }

  @Test def largeEntries(): Unit = withTempDir { dir =>
    val archive = dir.resolve("large.zip")
    val random = new java.util.Random(42)
    val data = new Array[Byte](3 * 1024 * 1024 + 17)
    random.nextBytes(data)
    // Compressible as well as incompressible data
    java.util.Arrays.fill(data, 0, 1024 * 1024, 'z'.toByte)
    val fs = create(archive)
    try {
      val out = Files.newOutputStream(fs.getPath("/large.bin"))
      try {
        var i = 0
        while (i < data.length) {
          val n = Math.min(7919, data.length - i)
          out.write(data, i, n)
          i += n
        }
      } finally out.close()
      assertTrue(
        java.util.Arrays
          .equals(data, Files.readAllBytes(fs.getPath("/large.bin")))
      )
    } finally fs.close()
    update(archive) { fs =>
      assertTrue(
        java.util.Arrays
          .equals(data, Files.readAllBytes(fs.getPath("/large.bin")))
      )
    }
  }

  private def readAll(ch: SeekableByteChannel): String = {
    val buf = ByteBuffer.allocate(64)
    ch.position(0)
    while (ch.read(buf) > 0) ()
    new String(buf.array(), 0, buf.position(), UTF_8)
  }

  @Test def byteChannels(): Unit = withNewArchive { (archive, fs) =>
    val p = fs.getPath("/ch.bin")
    val ch = Files.newByteChannel(p, CREATE_NEW, WRITE)
    try {
      assertEquals(6, ch.write(ByteBuffer.wrap("abcdef".getBytes(UTF_8))))
      assertEquals(6L, ch.position())
      assertEquals(6L, ch.size())
      ch.position(2)
      ch.write(ByteBuffer.wrap("Z".getBytes(UTF_8)))
      assertEquals(3L, ch.position())
      assertEquals(6L, ch.size())
      // Writing past the end; JDK 21 writes at the end instead
      ch.position(8)
      ch.write(ByteBuffer.wrap("!".getBytes(UTF_8)))
      if (!executingInJVM) assertEquals(9L, ch.size())
    } finally ch.close()
    assertFalse(ch.isOpen())
    if (!executingInJVM) assertEquals("abZdef\u0000\u0000!", readString(p))

    assertThrows(
      classOf[FileAlreadyExistsException],
      Files.newByteChannel(p, CREATE_NEW, WRITE)
    )
    assertThrows(
      classOf[NoSuchFileException],
      Files.newByteChannel(fs.getPath("/missing"), WRITE)
    )
    assertThrows(
      classOf[NoSuchFileException],
      Files.newByteChannel(fs.getPath("/no/such"), CREATE, WRITE)
    )

    val ro = Files.newByteChannel(p)
    try
      assertThrows(
        classOf[NonWritableChannelException],
        ro.write(ByteBuffer.allocate(1))
      )
    finally ro.close()

    val created = Files.newByteChannel(fs.getPath("/new"), CREATE, WRITE)
    try {
      created.write(ByteBuffer.wrap("x".getBytes(UTF_8)))
      // JDK 21 returns -1 instead of throwing
      try {
        val n = created.read(ByteBuffer.allocate(4))
        if (!executingInJVM) fail("expected NonReadableChannelException")
        assertEquals(-1, n)
      } catch { case _: NonReadableChannelException => () }
    } finally created.close()
    assertEquals("x", readString(fs.getPath("/new")))
  }

  @Test def byteChannelOnExistingEntry(): Unit =
    withArchive(standardEntries) { archive =>
      update(archive) { fs =>
        val c = fs.getPath("/a/b/c.txt")
        val ch = Files.newByteChannel(c, READ, WRITE)
        try {
          // JDK 21 drops the content of the entry (a bug)
          if (!executingInJVM || ch.size() != 0L) {
            assertEquals(5L, ch.size())
            assertEquals("hello", readAll(ch))
          }
          ch.position(0)
          ch.write(ByteBuffer.wrap("J".getBytes(UTF_8)))
        } finally ch.close()
        val content = readString(c)
        if (!(executingInJVM && content == "J")) assertEquals("Jello", content)

        val app = Files.newByteChannel(fs.getPath("/top.txt"), APPEND)
        try {
          assertEquals(3L, app.position())
          app.write(ByteBuffer.wrap("!".getBytes(UTF_8)))
        } finally app.close()
        // JDK 21 loses what is appended through a channel (a bug)
        if (!executingInJVM)
          assertEquals("top!", readString(fs.getPath("/top.txt")))

        val tr = Files.newByteChannel(fs.getPath("/top.txt"), WRITE)
        try {
          tr.truncate(1)
          assertEquals(1L, tr.size())
        } catch {
          // JDK 21 does not truncate entries
          case e: UnsupportedOperationException => if (!executingInJVM) throw e
        } finally tr.close()
        if (!executingInJVM)
          assertEquals("t", readString(fs.getPath("/top.txt")))

        val trunc =
          Files.newByteChannel(fs.getPath("/dir/x"), CREATE, WRITE)
        trunc.close()
        assertEquals(0L, Files.size(fs.getPath("/dir/x")))
      }
    }

  @Test def closedFileSystem(): Unit = withTempDir { dir =>
    val archive = dir.resolve("new.zip")
    val fs = create(archive)
    val dangling = Files.newOutputStream(fs.getPath("/dangling"))
    val path = fs.getPath("/later")
    fs.close()
    assertThrows(
      classOf[ClosedFileSystemException],
      Files.newOutputStream(path)
    )
    assertThrows(
      classOf[ClosedFileSystemException],
      Files.createDirectory(path)
    )
    // JDK 21 throws a NullPointerException
    if (!executingInJVM)
      assertThrows(classOf[ClosedFileSystemException], Files.delete(path))
    def writeToDangling(): Unit = {
      dangling.write(1)
      dangling.close()
    }
    // The JDK throws a NullPointerException
    if (executingInJVM)
      assertThrows(classOf[RuntimeException], writeToDangling())
    // The file system closed the stream
    else assertThrows(classOf[IOException], writeToDangling())
    assertEquals(javaList(), zipFileContents(archive))
  }

  @Test def closingTheFileSystemClosesWhatIsOpen(): Unit = withTempDir { dir =>
    assumeFalse("JDK 21 leaves the channels open", executingInJVM)
    val archive = write(dir.resolve("test.zip"), standardEntries)
    val fs = open(archive)
    val file = fs.getPath("/a/b/c.txt")
    val writer = Files.newByteChannel(fs.getPath("/new"), CREATE, WRITE)
    writer.write(ByteBuffer.wrap("new".getBytes(UTF_8)))
    val reader = Files.newByteChannel(file)
    val in = Files.newInputStream(file)
    val dirs = Files.newDirectoryStream(fs.getPath("/"))
    fs.close()
    assertFalse(writer.isOpen())
    assertFalse(reader.isOpen())
    assertThrows(classOf[IOException], in.read())
    assertThrows(classOf[ClosedDirectoryStreamException], dirs.iterator())
    // The entry being written is given up
    assertFalse(zipFileContents(archive).contains("new=new"))
  }

  @Test def createNewReservesTheName(): Unit = withNewArchive { (_, fs) =>
    assumeFalse("JDK 21 opens a second CREATE_NEW channel", executingInJVM)
    val path = fs.getPath("/new.txt")
    val first = Files.newOutputStream(path, CREATE_NEW, WRITE)
    assertThrows(
      classOf[FileAlreadyExistsException],
      Files.newByteChannel(path, CREATE_NEW, WRITE)
    )
    first.write('a')
    first.close()
    assertEquals("a", readString(path))
  }

  @Test def createFileWithAttributes(): Unit = withNewArchive { (_, fs) =>
    assumeFalse("JDK 21 accepts the attributes", executingInJVM)
    val path = fs.getPath("/new.txt")
    val perms = PosixFilePermissions.asFileAttribute(
      PosixFilePermissions.fromString("rw-r--r--")
    )
    assertThrows(
      classOf[UnsupportedOperationException],
      Files.createFile(path, perms)
    )
    assertFalse(Files.exists(path))
  }

  @Test def readChannelWithDeleteOnClose(): Unit = withNewArchive { (_, fs) =>
    assumeFalse("JDK 21 accepts DELETE_ON_CLOSE", executingInJVM)
    val path = writeString(fs.getPath("/kept.txt"), "kept")
    assertThrows(
      classOf[UnsupportedOperationException],
      Files.newByteChannel(path, READ, DELETE_ON_CLOSE)
    )
    assertEquals("kept", readString(path))
  }

  @Test def entriesOfRepeatedNamesAreKept(): Unit = withTempDir { dir =>
    assumeFalse("JDK 21 keeps one entry of a name", executingInJVM)
    val archive = Files.write(
      dir.resolve("test.zip"),
      bytes(
        Seq(
          file("twice.txt", "first"),
          file("twice.txt", "second"),
          file("other.txt", "other")
        )
      )
    )
    update(archive)(fs => writeString(fs.getPath("/new.txt"), "new"))
    assertEquals(
      javaList(
        "new.txt=new",
        "other.txt=other",
        "twice.txt=first",
        "twice.txt=second"
      ),
      zipInputStreamContents(archive)
    )
    // Writing an entry of that name replaces both
    update(archive)(fs => writeString(fs.getPath("/twice.txt"), "third"))
    assertEquals(
      javaList("new.txt=new", "other.txt=other", "twice.txt=third"),
      zipInputStreamContents(archive)
    )
  }

  @Test def writingPastTheEndAfterTruncating(): Unit = withArchive(Nil) {
    archive =>
      assumeFalse("JDK 21 does not truncate entry channels", executingInJVM)
      update(archive) { fs =>
        val ch = Files.newByteChannel(fs.getPath("/gap.bin"), CREATE, WRITE)
        try {
          ch.write(ByteBuffer.wrap("ABCDEF".getBytes(UTF_8)))
          ch.truncate(2)
          ch.position(4)
          ch.write(ByteBuffer.wrap("X".getBytes(UTF_8)))
        } finally ch.close()
      }
      assertEquals(
        javaList("gap.bin=AB\u0000\u0000X"),
        zipInputStreamContents(archive)
      )
  }

  @Test def writingAtAPositionTooLarge(): Unit = withArchive(Nil) { archive =>
    assumeFalse("JDK 21 throws IllegalArgumentException", executingInJVM)
    update(archive) { fs =>
      val ch = Files.newByteChannel(fs.getPath("/far.bin"), CREATE, WRITE)
      try {
        ch.position(Long.MaxValue - 1)
        assertThrows(
          classOf[IOException],
          ch.write(ByteBuffer.wrap("XY".getBytes(UTF_8)))
        )
      } finally ch.close()
    }
  }

  private def fileBesideEntriesBelowIt(dir: Path): Path = Files.write(
    dir.resolve("test.zip"),
    bytes(Seq(file("a", "file"), file("a/b", "below")))
  )

  @Test def writingAFileKeepsEntriesBelowIt(): Unit = withTempDir { dir =>
    val archive = fileBesideEntriesBelowIt(dir)
    update(archive)(fs => writeString(fs.getPath("/a"), "new"))
    assertEquals(
      javaList("a/b=below", "a=new"),
      zipInputStreamContents(archive)
    )
  }

  @Test def deletingAFileKeepsEntriesBelowIt(): Unit = withTempDir { dir =>
    assumeFalse("JDK 21 drops the entries below", executingInJVM)
    val archive = fileBesideEntriesBelowIt(dir)
    update(archive)(fs => Files.delete(fs.getPath("/a")))
    assertEquals(javaList("a/b=below"), zipInputStreamContents(archive))
  }

  @Test def movingAFileKeepsEntriesBelowIt(): Unit = withTempDir { dir =>
    assumeFalse("JDK 21 drops the entries below", executingInJVM)
    val archive = fileBesideEntriesBelowIt(dir)
    update(archive)(fs => Files.move(fs.getPath("/a"), fs.getPath("/c")))
    assertEquals(
      javaList("a/b=below", "c=file"),
      zipInputStreamContents(archive)
    )
  }

  @Test def archiveBehindASymbolicLink(): Unit = withTempDir { dir =>
    assumeFalse("symbolic links need privileges on Windows", isWindows)
    assumeFalse("JDK 21 replaces the link with the archive", executingInJVM)
    val real = write(dir.resolve("real.zip"), standardEntries)
    val link = Files.createSymbolicLink(dir.resolve("link.zip"), real)
    update(link)(fs => writeString(fs.getPath("/new.txt"), "new"))
    assertTrue(Files.isSymbolicLink(link))
    assertTrue(zipFileContents(real).contains("new.txt=new"))
  }
}
