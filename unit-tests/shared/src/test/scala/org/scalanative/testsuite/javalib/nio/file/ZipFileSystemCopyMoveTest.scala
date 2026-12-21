package org.scalanative.testsuite.javalib.nio.file

import java.io.{ByteArrayOutputStream, IOException}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.StandardCopyOption._
import java.nio.file._
import java.nio.file.attribute.FileTime

import org.junit.Assert._
import org.junit.Assume.assumeFalse
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform.executingInJVM

import ZipTestArchive._
import ZipTestWriting._

/* W4: copy and move. */
class ZipFileSystemCopyMoveTest {
  private val old = FileTime.fromMillis(1600000000000L)

  @Test def copyInsideAnArchive(): Unit = withNewArchive { (archive, fs) =>
    val a = writeString(fs.getPath("/a.txt"), "a")
    Files.setLastModifiedTime(a, old)
    val b = fs.getPath("/b.txt")
    assertEquals(b, Files.copy(a, b))
    assertEquals("a", readString(b))
    assertNotEquals(old, Files.getLastModifiedTime(b))
    assertThrows(classOf[FileAlreadyExistsException], Files.copy(a, b))
    writeString(a, "A")
    Files.copy(a, b, REPLACE_EXISTING)
    assertEquals("A", readString(b))
    Files.setLastModifiedTime(a, old)
    Files.copy(a, fs.getPath("/c.txt"), COPY_ATTRIBUTES)
    assertEquals(old, Files.getLastModifiedTime(fs.getPath("/c.txt")))
    // Onto itself
    assertEquals(a, Files.copy(a, a))
    Files.copy(a, fs.getPath("/x/../a.txt"))
    assertEquals("A", readString(a))
    assertThrows(
      classOf[NoSuchFileException],
      Files.copy(fs.getPath("/missing"), fs.getPath("/m"))
    )
    assertThrows(
      classOf[NoSuchFileException],
      Files.copy(a, fs.getPath("/zz/a.txt"))
    )
    // The copy is independent of the original
    Files.delete(a)
    assertEquals("A", readString(b))
  }

  @Test def copyDirectories(): Unit = withNewArchive { (archive, fs) =>
    val d = Files.createDirectory(fs.getPath("/d"))
    writeString(fs.getPath("/d/f"), "f")
    Files.copy(d, fs.getPath("/d2"))
    assertTrue(Files.isDirectory(fs.getPath("/d2")))
    assertEquals(javaList(), list(fs.getPath("/d2")))

    // A file replaces an empty directory
    Files.copy(fs.getPath("/d/f"), fs.getPath("/d2"), REPLACE_EXISTING)
    assertTrue(Files.isRegularFile(fs.getPath("/d2")))
    assertEquals("f", readString(fs.getPath("/d2")))

    // But not a non-empty one; JDK 21 replaces it or throws
    // FileAlreadyExistsException
    Files.createDirectory(fs.getPath("/e"))
    try {
      Files.copy(fs.getPath("/e"), d, REPLACE_EXISTING)
      if (!executingInJVM) fail("expected DirectoryNotEmptyException")
    } catch {
      case _: DirectoryNotEmptyException => ()
      case e: FileAlreadyExistsException => if (!executingInJVM) throw e
    }
    if (!executingInJVM) assertEquals("f", readString(fs.getPath("/d/f")))
  }

  @Test def moveInsideAnArchive(): Unit = withNewArchive { (archive, fs) =>
    val a = writeString(fs.getPath("/a.txt"), "a")
    Files.setLastModifiedTime(a, old)
    val m = fs.getPath("/moved.txt")
    assertEquals(m, Files.move(a, m))
    assertFalse(Files.exists(a))
    assertEquals("a", readString(m))
    // JDK 21 gives the moved entry the current time
    if (!executingInJVM) assertEquals(old, Files.getLastModifiedTime(m))

    val other = writeString(fs.getPath("/other.txt"), "o")
    assertThrows(classOf[FileAlreadyExistsException], Files.move(other, m))
    Files.move(other, m, REPLACE_EXISTING)
    assertEquals("o", readString(m))
    Files.move(m, fs.getPath("/atomic.txt"), ATOMIC_MOVE)
    assertEquals("o", readString(fs.getPath("/atomic.txt")))
    assertFalse(Files.exists(m))
    assertThrows(
      classOf[NoSuchFileException],
      Files.move(m, fs.getPath("/again.txt"))
    )

    // Into a directory, and an empty directory
    Files.createDirectory(fs.getPath("/d"))
    Files.move(fs.getPath("/atomic.txt"), fs.getPath("/d/in.txt"))
    assertEquals("o", readString(fs.getPath("/d/in.txt")))
    val e = Files.createDirectory(fs.getPath("/e"))
    Files.move(e, fs.getPath("/e2"))
    // JDK 21 keeps the source directory (a bug)
    if (!executingInJVM) assertFalse(Files.exists(e))
    assertTrue(Files.isDirectory(fs.getPath("/e2")))
  }

  @Test def moveNonEmptyDirectory(): Unit =
    withArchive(Seq(dir("x/"), file("x/f.txt", "f"))) { archive =>
      update(archive) { fs =>
        try {
          Files.move(fs.getPath("/x"), fs.getPath("/moved"))
          // JDK 21 creates an empty directory and keeps the source
          if (!executingInJVM) fail("expected DirectoryNotEmptyException")
        } catch {
          case _: DirectoryNotEmptyException => ()
        }
        assertEquals("f", readString(fs.getPath("/x/f.txt")))
      }
    }

  @Test def betweenTheDefaultFileSystemAndAnArchive(): Unit = withTempDir {
    dir =>
      val local = Files.write(dir.resolve("local.txt"), "local".getBytes(UTF_8))
      val archive = dir.resolve("new.zip")
      val fs = create(archive)
      try {
        val inZip = fs.getPath("/fromlocal.txt")
        Files.copy(local, inZip)
        assertEquals("local", readString(inZip))
        assertThrows(
          classOf[FileAlreadyExistsException],
          Files.copy(local, inZip)
        )
        Files.copy(local, inZip, REPLACE_EXISTING)

        val back = dir.resolve("back.txt")
        Files.copy(inZip, back)
        assertEquals("local", readString(back))
        assertThrows(
          classOf[FileAlreadyExistsException],
          Files.copy(inZip, back)
        )

        Files.move(local, fs.getPath("/moved.txt"))
        assertFalse(Files.exists(local))
        assertEquals("local", readString(fs.getPath("/moved.txt")))

        Files.move(fs.getPath("/moved.txt"), dir.resolve("out.txt"))
        assertFalse(Files.exists(fs.getPath("/moved.txt")))
        assertEquals("local", readString(dir.resolve("out.txt")))

        Files.createDirectory(fs.getPath("/d"))
        Files.copy(fs.getPath("/d"), dir.resolve("d"))
        assertTrue(Files.isDirectory(dir.resolve("d")))
        Files.copy(dir.resolve("d"), fs.getPath("/d2"))
        assertTrue(Files.isDirectory(fs.getPath("/d2")))
      } finally fs.close()
      assertEquals(
        javaList("d/=", "d2/=", "fromlocal.txt=local"),
        zipFileContents(archive)
      )
  }

  @Test def betweenTwoArchives(): Unit = withTempDir { dir =>
    val fs1 = create(dir.resolve("one.zip"))
    val fs2 = create(dir.resolve("two.zip"))
    try {
      val a = writeString(fs1.getPath("/a.txt"), "a")
      Files.copy(a, fs2.getPath("/copied.txt"))
      Files.move(a, fs2.getPath("/moved.txt"))
      assertFalse(Files.exists(a))
      assertEquals("a", readString(fs2.getPath("/copied.txt")))
      assertEquals("a", readString(fs2.getPath("/moved.txt")))
    } finally {
      fs1.close()
      fs2.close()
    }
    assertEquals(javaList(), zipFileContents(dir.resolve("one.zip")))
    assertEquals(
      javaList("copied.txt=a", "moved.txt=a"),
      zipFileContents(dir.resolve("two.zip"))
    )
  }

  @Test def nonEmptyDirectoryBetweenTwoArchives(): Unit = withTempDir { dir =>
    assumeFalse("JDK 21 deletes the target first", executingInJVM)
    val fs1 = create(dir.resolve("one.zip"))
    val fs2 = create(dir.resolve("two.zip"))
    try {
      writeString(Files.createDirectory(fs1.getPath("/d")).resolve("x"), "x")
      writeString(fs2.getPath("/d"), "old")
      assertThrows(
        classOf[DirectoryNotEmptyException],
        Files.move(fs1.getPath("/d"), fs2.getPath("/d"), REPLACE_EXISTING)
      )
      // The target was left as it was
      assertEquals("old", readString(fs2.getPath("/d")))
    } finally {
      fs1.close()
      fs2.close()
    }
  }

  @Test def betweenTwoArchivesWithABadCrc(): Unit = withTempDir { dir =>
    assumeFalse("JDK 21 copies the data without an error", executingInJVM)
    val bad = file("bad.txt", "data").copy(recordedCrc = 1L)
    val source = write(dir.resolve("one.zip"), Seq(bad))
    val fs1 = open(source)
    val fs2 = create(dir.resolve("two.zip"))
    try {
      assertThrows(
        classOf[IOException],
        Files.copy(fs1.getPath("/bad.txt"), fs2.getPath("/bad.txt"))
      )
      // Data which fails its CRC check is not written
      assertFalse(Files.exists(fs2.getPath("/bad.txt")))
    } finally {
      fs1.close()
      fs2.close()
    }
    assertEquals(javaList(), zipFileContents(dir.resolve("two.zip")))
  }

  @Test def streams(): Unit = withNewArchive { (archive, fs) =>
    val p = fs.getPath("/s.txt")
    assertEquals(6L, Files.copy(stream("stream"), p))
    assertEquals("stream", readString(p))
    assertThrows(
      classOf[FileAlreadyExistsException],
      Files.copy(stream("x"), p)
    )
    Files.copy(stream("again"), p, REPLACE_EXISTING)
    assertEquals("again", readString(p))
    val out = new ByteArrayOutputStream()
    assertEquals(5L, Files.copy(p, out))
    assertEquals("again", new String(out.toByteArray(), UTF_8))
  }
}
