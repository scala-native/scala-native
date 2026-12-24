package org.scalanative.testsuite.javalib.nio.file

import java.io.File
import java.nio.file.attribute.{
  DosFileAttributeView, DosFileAttributes, FileTime, PosixFilePermission
}
import java.nio.file.{Files, Path, StandardCopyOption}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.Platform.isWindows

class FileTimesTest {
  private val time1 = 1000000000000L
  private val time2 = 1100000000000L

  private def withTempDir(fn: Path => Unit): Unit = {
    val dir = Files.createTempDirectory("FileTimesTest")
    try fn(dir)
    finally {
      dir.toFile().listFiles().foreach { f =>
        if (isWindows)
          Files
            .getFileAttributeView(f.toPath(), classOf[DosFileAttributeView])
            .setReadOnly(false)
        Files.delete(f.toPath())
      }
      Files.delete(dir)
    }
  }

  private def readOnlyFile(dir: Path, name: String): File = {
    val path = dir.resolve(name)
    Files.createFile(path)
    val file = path.toFile()
    assertTrue("setReadOnly", file.setReadOnly())
    file
  }

  // canWrite() is always true for root on Unix
  private def isReadOnly(path: Path): Boolean =
    if (isWindows)
      Files.readAttributes(path, classOf[DosFileAttributes]).isReadOnly()
    else
      !Files
        .getPosixFilePermissions(path)
        .contains(PosixFilePermission.OWNER_WRITE)

  private def checkTimes(file: File): Unit = {
    assertTrue("lastModified > 0", file.lastModified() > 0L)
    assertTrue("setLastModified", file.setLastModified(time1))
    assertEquals(time1, file.lastModified())
    Files.setLastModifiedTime(file.toPath(), FileTime.fromMillis(time2))
    assertEquals(time2, Files.getLastModifiedTime(file.toPath()).toMillis())
    assertEquals(time2, file.lastModified())
  }

  @Test def directoryTimes(): Unit = withTempDir { dir =>
    checkTimes(dir.toFile())
    val missing = dir.resolve("missing").toFile()
    assertEquals(0L, missing.lastModified())
    assertFalse("setLastModified on missing", missing.setLastModified(time1))
  }

  @Test def readOnlyFileTimes(): Unit = withTempDir { dir =>
    val file = readOnlyFile(dir, "ro")
    checkTimes(file)
    assertTrue("still read-only", isReadOnly(file.toPath()))
  }

  @Test def copyAttributesOfReadOnlyFile(): Unit = withTempDir { dir =>
    val source = readOnlyFile(dir, "source")
    assertTrue("setLastModified", source.setLastModified(time1))
    val target = dir.resolve("target")
    Files.copy(source.toPath(), target, StandardCopyOption.COPY_ATTRIBUTES)
    assertEquals(time1, Files.getLastModifiedTime(target).toMillis())
    assertTrue("target read-only", isReadOnly(target))
  }
}
