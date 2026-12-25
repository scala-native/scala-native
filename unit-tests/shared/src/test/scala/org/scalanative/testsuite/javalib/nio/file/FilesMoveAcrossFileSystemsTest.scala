package org.scalanative.testsuite.javalib.nio.file

import java.nio.file.StandardCopyOption._
import java.nio.file._
import java.nio.file.attribute._

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.javalib.io.IoTestHelpers.withTemporaryDirectory
import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform

import scala.scalanative.junit.utils.AssumesHelper.assumeSupportsSubprocesses
import scala.scalanative.junit.utils.CollectionConverters._

class FilesMoveAcrossFileSystemsTest {
  private val time = FileTime.fromMillis(1000000000000L)

  private def permissions(path: Path): String =
    PosixFilePermissions.toString(Files.getPosixFilePermissions(path))

  private def setPermissions(path: Path, permissions: String): Unit =
    Files.setPosixFilePermissions(
      path,
      PosixFilePermissions.fromString(permissions)
    )

  private def names(dir: Path): Set[String] = {
    val entries = Files.list(dir)
    try entries.iterator().toScalaSeq.map(_.getFileName().toString()).toSet
    finally entries.close()
  }

  private def write(path: Path, content: String): Path =
    Files.write(path, content.getBytes())

  private def read(path: Path): String = new String(Files.readAllBytes(path))

  // Runs with a source and a target in directories of two file systems
  private def withPaths(fn: (Path, Path) => Unit): Unit = {
    val shm = Paths.get("/dev/shm")
    assumeTrue("no second file system", Files.isWritable(shm))
    withTemporaryDirectory { dirFile =>
      val source = dirFile.toPath().resolve("source")
      val other = Files.createTempDirectory(shm, "FilesMoveTest")
      val target = other.resolve("target")
      try {
        val sameFileSystem =
          try {
            Files.move(write(source, ""), target, ATOMIC_MOVE)
            true
          } catch { case _: AtomicMoveNotSupportedException => false }
        assumeFalse("no second file system", sameFileSystem)
        Files.delete(source)
        fn(source, target)
      } finally {
        if (Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS))
          names(target).foreach(name => Files.delete(target.resolve(name)))
        Files.deleteIfExists(target)
        Files.delete(other)
      }
    }
  }

  private def assertMoved(source: Path, target: Path): Unit = {
    assertFalse(Files.exists(source, LinkOption.NOFOLLOW_LINKS))
    assertEquals(Set("target"), names(target.getParent()))
  }

  // The JVM deletes the target first
  private def assertTargetKept(target: Path): Unit =
    if (!Platform.executingInJVM) {
      assertEquals("old", read(target))
      assertEquals(Set("target"), names(target.getParent()))
    }

  @Test def file(): Unit = withPaths { (source, target) =>
    val content = "0123456789" * 5000
    write(source, content)
    setPermissions(source, "rwxrwxrwx") // more than umask allows
    Files.setLastModifiedTime(source, time)

    Files.move(source, target)
    assertMoved(source, target)
    assertEquals(content, read(target))
    assertEquals("rwxrwxrwx", permissions(target))
    assertEquals(time, Files.getLastModifiedTime(target))
  }

  @Test def readOnlyFile(): Unit = withPaths { (source, target) =>
    write(source, "new")
    setPermissions(source, "r--------")
    Files.move(source, target)
    assertMoved(source, target)
    assertEquals("new", read(target))
    assertEquals("r--------", permissions(target))
  }

  @Test def symbolicLinks(): Unit = withPaths { (source, target) =>
    Seq("missing", "/", "/etc/passwd").foreach { destination =>
      Files.createSymbolicLink(source, Paths.get(destination))
      Files.move(source, target, REPLACE_EXISTING)
      assertMoved(source, target)
      assertEquals(Paths.get(destination), Files.readSymbolicLink(target))
    }
  }

  @Test def emptyDirectory(): Unit = withPaths { (source, target) =>
    Files.createDirectory(source)
    setPermissions(source, "rwxrwxrwx")
    Files.setLastModifiedTime(source, time)
    Files.move(source, target)
    assertMoved(source, target)
    assertTrue(Files.isDirectory(target))
    assertEquals("rwxrwxrwx", permissions(target))
    assertEquals(time, Files.getLastModifiedTime(target))
  }

  @Test def namedPipe(): Unit = withPaths { (source, target) =>
    assumeSupportsSubprocesses()
    val mkfifo = new ProcessBuilder("mkfifo", source.toString()).start()
    assumeTrue("mkfifo failed", mkfifo.waitFor() == 0)
    setPermissions(source, "rw-r-----")
    Files.move(source, target)
    assertMoved(source, target)
    assertTrue(
      Files.readAttributes(target, classOf[BasicFileAttributes]).isOther()
    )
    assertEquals("rw-r-----", permissions(target))
  }

  @Test def existingTarget(): Unit = withPaths { (source, target) =>
    def refused(): Unit =
      assertThrows(
        classOf[FileAlreadyExistsException],
        Files.move(source, target)
      )

    write(target, "old")
    write(source, "new")
    refused()
    assertEquals("old", read(target))
    Files.move(source, target, REPLACE_EXISTING)
    assertMoved(source, target)
    assertEquals("new", read(target))

    Files.createDirectory(source)
    refused()
    Files.move(source, target, REPLACE_EXISTING)
    assertMoved(source, target)
    assertTrue(Files.isDirectory(target))

    Files.createDirectory(source)
    Files.move(source, target, REPLACE_EXISTING)
    assertMoved(source, target)

    write(source, "file")
    Files.move(source, target, REPLACE_EXISTING)
    assertMoved(source, target)
    assertEquals("file", read(target))
  }

  @Test def replacesLinkNotItsTarget(): Unit = withPaths { (source, target) =>
    val other = write(source.resolveSibling("other"), "other")
    Files.createSymbolicLink(target, other)
    write(source, "new")
    Files.move(source, target, REPLACE_EXISTING)
    assertMoved(source, target)
    assertFalse(Files.isSymbolicLink(target))
    assertEquals("new", read(target))
    assertEquals("other", read(other))
  }

  @Test def nonEmptySourceDirectory(): Unit = withPaths { (source, target) =>
    Files.createDirectory(source)
    write(source.resolve("child"), "child")
    def refused(options: CopyOption*): Unit = {
      val ex = assertThrows(
        classOf[DirectoryNotEmptyException],
        Files.move(source, target, options: _*)
      )
      assertEquals(source.toString(), ex.getFile())
      assertEquals("child", read(source.resolve("child")))
    }
    refused()
    assertFalse(Files.exists(target))
    write(target, "old")
    refused(REPLACE_EXISTING)
    assertTargetKept(target)
  }

  @Test def nonEmptyTargetDirectory(): Unit = withPaths { (source, target) =>
    Files.createDirectory(target)
    write(target.resolve("child"), "child")
    def refused(): Unit = {
      val ex = assertThrows(
        classOf[DirectoryNotEmptyException],
        Files.move(source, target, REPLACE_EXISTING)
      )
      assertEquals(target.toString(), ex.getFile())
      assertTrue(Files.exists(source))
      assertEquals("child", read(target.resolve("child")))
      assertEquals(Set("target"), names(target.getParent()))
    }
    write(source, "new")
    refused()
    Files.delete(source)
    Files.createDirectory(source)
    refused()
  }

  @Test def atomicMove(): Unit = withPaths { (source, target) =>
    write(source, "new")
    write(target, "old")
    assertThrows(
      classOf[AtomicMoveNotSupportedException],
      Files.move(source, target, ATOMIC_MOVE, REPLACE_EXISTING)
    )
    assertEquals("new", read(source))
    assertEquals("old", read(target))
  }

  @Test def missingTargetParent(): Unit = withPaths { (source, target) =>
    write(source, "new")
    assertThrows(
      classOf[NoSuchFileException],
      Files.move(source, target.resolve("child"))
    )
    assertEquals("new", read(source))
  }

  @Test def unreadableSource(): Unit = withPaths { (source, target) =>
    write(source, "new")
    write(target, "old")
    setPermissions(source, "---------")
    assumeFalse("permissions are ignored", Files.isReadable(source))
    assertThrows(
      classOf[AccessDeniedException],
      Files.move(source, target, REPLACE_EXISTING)
    )
    assertTrue(Files.exists(source))
    assertTargetKept(target)
  }

  @Test def sourceWhichCanNotBeDeleted(): Unit = withPaths { (_, target) =>
    withTemporaryDirectory { dirFile =>
      val dir = dirFile.toPath()
      val source = write(dir.resolve("source"), "new")
      setPermissions(dir, "r-xr-xr-x")
      try {
        assumeFalse("permissions are ignored", Files.isWritable(dir))
        assertThrows(
          classOf[AccessDeniedException],
          Files.move(source, target)
        )
        assertEquals("new", read(source))
        assertFalse(Files.exists(target))

        write(target, "old")
        assertThrows(
          classOf[AccessDeniedException],
          Files.move(source, target, REPLACE_EXISTING)
        )
        assertEquals("new", read(source))
        assertTargetKept(target)
      } finally setPermissions(dir, "rwx------")
    }
  }
}
