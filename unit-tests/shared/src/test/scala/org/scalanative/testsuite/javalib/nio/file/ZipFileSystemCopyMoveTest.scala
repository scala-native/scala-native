package org.scalanative.testsuite.javalib.nio.file

import java.io.ByteArrayOutputStream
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

/* Copy and move. */
class ZipFileSystemCopyMoveTest {
  private val old = FileTime.fromMillis(1600000000000L)

  /* Runs `body` with "one.zip", opened by `one`, and a new "two.zip" in a
   * new directory, closes both, then runs `after` with that directory.
   */
  private def withTwoArchives(one: Path => FileSystem)(
      body: (FileSystem, FileSystem) => Unit
  )(after: Path => Unit): Unit = withTempDir { dir =>
    val fs1 = one(dir.resolve("one.zip"))
    val fs2 = create(dir.resolve("two.zip"))
    try body(fs1, fs2)
    finally {
      fs1.close()
      fs2.close()
    }
    after(dir)
  }

  @Test def copyInsideAnArchive(): Unit = withNewArchive { (_, fs) =>
    val a = writeString(fs.getPath("/a.txt"), "a")
    Files.setLastModifiedTime(a, old)
    val b = fs.getPath("/b.txt")
    assertEquals(b, Files.copy(a, b))
    assertEquals("a", readString(b))
    assertNotEquals(old, Files.getLastModifiedTime(b))
    alreadyExists(Files.copy(a, b))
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
    noSuchFile(Files.copy(fs.getPath("/missing"), fs.getPath("/m")))
    noSuchFile(Files.copy(a, fs.getPath("/zz/a.txt")))
    // The copy is independent of the original
    Files.delete(a)
    assertEquals("A", readString(b))
  }

  @Test def copyDirectories(): Unit = withNewArchive { (_, fs) =>
    val d = Files.createDirectory(fs.getPath("/d"))
    val f = writeString(fs.getPath("/d/f"), "f")
    val d2 = fs.getPath("/d2")
    Files.copy(d, d2)
    assertTrue(Files.isDirectory(d2))
    assertEquals(javaList(), list(d2))
    // A file replaces an empty directory
    Files.copy(f, d2, REPLACE_EXISTING)
    assertEquals("f", readString(d2))
    // But not a non-empty one; JDK 21 replaces it or throws
    // FileAlreadyExistsException
    val e = Files.createDirectory(fs.getPath("/e"))
    try {
      Files.copy(e, d, REPLACE_EXISTING)
      if (!executingInJVM) fail("expected DirectoryNotEmptyException")
    } catch {
      case _: DirectoryNotEmptyException => ()
      case e: FileAlreadyExistsException => if (!executingInJVM) throw e
    }
    if (!executingInJVM) assertEquals("f", readString(f))
  }

  @Test def moveInsideAnArchive(): Unit = withNewArchive { (_, fs) =>
    val a = writeString(fs.getPath("/a.txt"), "a")
    Files.setLastModifiedTime(a, old)
    val m = fs.getPath("/moved.txt")
    assertEquals(m, Files.move(a, m))
    assertFalse(Files.exists(a))
    assertEquals("a", readString(m))
    // JDK 21 gives the moved entry the current time
    if (!executingInJVM) assertEquals(old, Files.getLastModifiedTime(m))

    val other = writeString(fs.getPath("/other.txt"), "o")
    alreadyExists(Files.move(other, m))
    Files.move(other, m, REPLACE_EXISTING)
    assertEquals("o", readString(m))
    val atomic = Files.move(m, fs.getPath("/atomic.txt"), ATOMIC_MOVE)
    assertEquals("o", readString(atomic))
    assertFalse(Files.exists(m))
    noSuchFile(Files.move(m, fs.getPath("/again.txt")))

    // Into a directory, and an empty directory
    Files.createDirectory(fs.getPath("/d"))
    Files.move(atomic, fs.getPath("/d/in.txt"))
    assertEquals("o", readString(fs.getPath("/d/in.txt")))
    val e = Files.createDirectory(fs.getPath("/e"))
    Files.move(e, fs.getPath("/e2"))
    // JDK 21 keeps the source directory (a bug)
    if (!executingInJVM) assertFalse(Files.exists(e))
    assertTrue(Files.isDirectory(fs.getPath("/e2")))
  }

  @Test def moveNonEmptyDirectory(): Unit =
    withZipFs(Seq(dir("x/"), file("x/f.txt", "f"))) { fs =>
      // JDK 21 creates an empty directory and keeps the source
      throwsUnlessJdk(classOf[DirectoryNotEmptyException]) {
        Files.move(fs.getPath("/x"), fs.getPath("/moved"))
      }
      assertEquals("f", readString(fs.getPath("/x/f.txt")))
    }

  @Test def betweenTheDefaultFileSystemAndAnArchive(): Unit = withTempDir {
    dir =>
      val local = writeString(dir.resolve("local.txt"), "local")
      val archive = dir.resolve("new.zip")
      val fs = create(archive)
      try {
        val inZip = fs.getPath("/fromlocal.txt")
        Files.copy(local, inZip)
        assertEquals("local", readString(inZip))
        alreadyExists(Files.copy(local, inZip))
        Files.copy(local, inZip, REPLACE_EXISTING)

        val back = dir.resolve("back.txt")
        Files.copy(inZip, back)
        assertEquals("local", readString(back))
        alreadyExists(Files.copy(inZip, back))

        val moved = Files.move(local, fs.getPath("/moved.txt"))
        assertFalse(Files.exists(local))
        assertEquals("local", readString(moved))
        Files.move(moved, dir.resolve("out.txt"))
        assertFalse(Files.exists(moved))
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

  @Test def betweenTwoArchives(): Unit =
    withTwoArchives(create(_)) { (fs1, fs2) =>
      val a = writeString(fs1.getPath("/a.txt"), "a")
      Files.copy(a, fs2.getPath("/copied.txt"))
      Files.move(a, fs2.getPath("/moved.txt"))
      assertFalse(Files.exists(a))
      assertEquals("a", readString(fs2.getPath("/copied.txt")))
      assertEquals("a", readString(fs2.getPath("/moved.txt")))
    } { dir =>
      assertEquals(javaList(), zipFileContents(dir.resolve("one.zip")))
      assertEquals(
        javaList("copied.txt=a", "moved.txt=a"),
        zipFileContents(dir.resolve("two.zip"))
      )
    }

  @Test def failuresBetweenTwoArchives(): Unit = {
    assumeFalse(
      "JDK 21 deletes the target first and copies data with a bad CRC",
      executingInJVM
    )
    withTwoArchives(create(_)) { (fs1, fs2) =>
      writeString(Files.createDirectory(fs1.getPath("/d")).resolve("x"), "x")
      writeString(fs2.getPath("/d"), "old")
      assertThrows(
        classOf[DirectoryNotEmptyException],
        Files.move(fs1.getPath("/d"), fs2.getPath("/d"), REPLACE_EXISTING)
      )
      // The target was left as it was
      assertEquals("old", readString(fs2.getPath("/d")))
    }(_ => ())

    val bad = file("bad.txt", "data").copy(recordedCrc = 1L)
    withTwoArchives(p => open(write(p, Seq(bad)))) { (fs1, fs2) =>
      ioException(Files.copy(fs1.getPath("/bad.txt"), fs2.getPath("/bad.txt")))
      // Data which fails its CRC check is not written
      assertFalse(Files.exists(fs2.getPath("/bad.txt")))
    } { dir =>
      assertEquals(javaList(), zipFileContents(dir.resolve("two.zip")))
    }

    // A source which cannot be read does not replace the target
    val bzip2 = Entry("x.bin", "data".getBytes(UTF_8), method = 12)
    withTwoArchives(p => open(write(p, Seq(bzip2)))) { (fs1, fs2) =>
      val target = writeString(fs2.getPath("/x.bin"), "old")
      ioException(Files.copy(fs1.getPath("/x.bin"), target, REPLACE_EXISTING))
      ioException(Files.move(fs1.getPath("/x.bin"), target, REPLACE_EXISTING))
      assertEquals("old", readString(target))
    }(_ => ())

    // The root cannot be moved
    withTwoArchives(create(_)) { (fs1, fs2) =>
      val target = writeString(fs2.getPath("/root"), "old")
      ioException(Files.move(fs1.getPath("/"), target, REPLACE_EXISTING))
      assertEquals("old", readString(target))
    }(_ => ())
  }

  @Test def failuresWithTheDefaultFileSystem(): Unit = {
    assumeFalse(
      "JDK 21 replaces the target first and keeps what a failed copy wrote",
      executingInJVM
    )
    withNewArchive { (archive, fs) =>
      val host = writeString(archive.resolveSibling("host.txt"), "old")
      // A directory with entries cannot be moved: the target stays
      writeString(Files.createDirectory(fs.getPath("/d")).resolve("x"), "x")
      assertThrows(
        classOf[DirectoryNotEmptyException],
        Files.move(fs.getPath("/d"), host, REPLACE_EXISTING)
      )
      assertEquals("old", readString(host))
      // Nor can the root be moved
      val other = create(archive.resolveSibling("empty.zip"))
      try
        Seq("/", "").foreach { root =>
          ioException(Files.move(other.getPath(root), host, REPLACE_EXISTING))
        }
      finally other.close()
      assertEquals("old", readString(host))

      // A read which fails leaves no entry of what was read before
      val failing = new java.io.InputStream {
        private var left = 3
        def read(): Int =
          if (left == 0) throw new java.io.IOException("read failed")
          else { left -= 1; 'x'.toInt }
      }
      ioException(Files.copy(failing, fs.getPath("/part.txt")))
      assertFalse(Files.exists(fs.getPath("/part.txt")))
    }

    // Data which fails its CRC check is not left in a file
    val bad = file("bad.txt", "data").copy(recordedCrc = 1L)
    withArchive(Seq(bad)) { archive =>
      withFs(archive) { fs =>
        val host = archive.resolveSibling("bad.txt")
        ioException(Files.copy(fs.getPath("/bad.txt"), host))
        assertFalse(Files.exists(host))
      }
    }

    // A read-only archive cannot lose an entry: the target stays
    withArchive(Seq(file("a.txt", "a"))) { archive =>
      val host = writeString(archive.resolveSibling("host.txt"), "old")
      val fs = FileSystems.newFileSystem(
        jarUri(archive),
        env("accessMode" -> "readOnly")
      )
      try
        assertThrows(
          classOf[ReadOnlyFileSystemException],
          Files.move(fs.getPath("/a.txt"), host, REPLACE_EXISTING)
        )
      finally fs.close()
      assertEquals("old", readString(host))
    }
  }

  @Test def streams(): Unit = withNewArchive { (_, fs) =>
    val p = fs.getPath("/s.txt")
    assertEquals(6L, Files.copy(stream("stream"), p))
    assertEquals("stream", readString(p))
    alreadyExists(Files.copy(stream("x"), p))
    Files.copy(stream("again"), p, REPLACE_EXISTING)
    assertEquals("again", readString(p))
    val out = new ByteArrayOutputStream()
    assertEquals(5L, Files.copy(p, out))
    assertEquals("again", new String(out.toByteArray(), UTF_8))
  }
}
