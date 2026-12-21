package org.scalanative.testsuite.javalib.nio.file

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file._
import java.nio.file.attribute.{BasicFileAttributeView, FileTime}
import java.util.Arrays

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform.executingInJVM

import ZipTestArchive._

/* R9: a zip file system of an archive the process may not write is
 * read-only.
 */
class ZipFileSystemReadOnlyTest {

  private def withReadOnlyArchive[T](body: Path => T): T =
    withArchive(standardEntries) { archive =>
      archive.toFile().setWritable(false)
      try {
        assumeFalse(
          "the archive is still writable (running as root?)",
          Files.isWritable(archive)
        )
        body(archive)
      } finally archive.toFile().setWritable(true)
    }

  @Test def modifyingOperationsThrow(): Unit = withReadOnlyArchive { archive =>
    val before = Files.readAllBytes(archive)
    val beforeTime = Files.getLastModifiedTime(archive)
    val fs = open(archive)
    try {
      assertTrue(fs.isReadOnly())
      assertReadOnly(fs)
    } finally fs.close()
    assertTrue(Arrays.equals(before, Files.readAllBytes(archive)))
    assertEquals(beforeTime, Files.getLastModifiedTime(archive))
  }

  @Test def readingStillWorks(): Unit = withReadOnlyArchive { archive =>
    val fs = open(archive)
    try {
      assertEquals("hello", readString(fs.getPath("/a/b/c.txt")))
      assertEquals(javaList("/a", "/dir", "/top.txt"), list(fs.getPath("/")))
    } finally fs.close()
  }

  /* This branch of Scala Native reads archives only: writable archives are
   * read-only too. The JVM writes them.
   */
  @Test def writableArchivesAreReadOnlyOnNative(): Unit = {
    assumeFalse("the JVM writes archives", executingInJVM)
    withArchive(standardEntries) { archive =>
      val before = Files.readAllBytes(archive)
      val fs = open(archive)
      try {
        assertTrue(fs.isReadOnly())
        assertReadOnly(fs)
      } finally fs.close()
      assertTrue(Arrays.equals(before, Files.readAllBytes(archive)))
    }
  }

  def assertReadOnly(fs: FileSystem): Unit = {
    val existing = fs.getPath("/a/b/c.txt")
    val created = fs.getPath("/new.txt")
    def ro(op: => Any): Unit =
      assertThrows(classOf[ReadOnlyFileSystemException], op)

    ro(Files.write(created, "x".getBytes(UTF_8)))
    ro(Files.newOutputStream(existing))
    ro(Files.newOutputStream(created, StandardOpenOption.CREATE_NEW))
    ro(Files.newByteChannel(existing, StandardOpenOption.WRITE))
    ro(Files.newByteChannel(existing, StandardOpenOption.APPEND))
    ro(
      Files.newByteChannel(
        created,
        StandardOpenOption.CREATE,
        StandardOpenOption.WRITE
      )
    )
    ro(Files.createFile(created))
    ro(Files.createDirectory(fs.getPath("/newdir")))
    ro(Files.createDirectories(fs.getPath("/x/y")))
    ro(Files.delete(existing))
    ro(Files.delete(fs.getPath("/dir")))
    ro(Files.deleteIfExists(existing))
    ro(Files.copy(existing, fs.getPath("/copy.txt")))
    ro(Files.move(existing, fs.getPath("/moved.txt")))
    ro(Files.setLastModifiedTime(existing, FileTime.fromMillis(0)))
    ro(Files.setAttribute(existing, "lastModifiedTime", FileTime.fromMillis(0)))
    ro(
      Files
        .getFileAttributeView(existing, classOf[BasicFileAttributeView])
        .setTimes(FileTime.fromMillis(0), null, null)
    )
    withTempDir { dir =>
      val local = Files.write(dir.resolve("local.txt"), "l".getBytes(UTF_8))
      ro(Files.copy(local, fs.getPath("/local.txt")))
      val in = Files.newInputStream(local)
      try ro(Files.copy(in, fs.getPath("/stream.txt")))
      finally in.close()
    }

    assertFalse(Files.isWritable(existing))
    assertFalse(Files.isWritable(fs.getPath("/")))
    assertTrue(Files.getFileStore(existing).isReadOnly())
    assertThrows(
      classOf[java.io.IOException],
      fs.provider().checkAccess(existing, AccessMode.WRITE)
    )
    // Nothing was changed
    assertTrue(Files.exists(existing))
    assertFalse(Files.exists(created))
    assertEquals("hello", readString(existing))
  }
}
