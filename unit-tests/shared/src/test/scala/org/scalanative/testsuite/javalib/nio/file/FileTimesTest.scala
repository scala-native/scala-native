package org.scalanative.testsuite.javalib.nio.file

import java.io.File
import java.nio.file.attribute.{BasicFileAttributeView, FileTime}
import java.nio.file.{Files, Path, StandardCopyOption}

import org.junit.Assert._
import org.junit.Test

class FileTimesTest {
  private val time1 = 1000000000000L
  private val time2 = 1100000000000L

  private def withTempDir(fn: Path => Unit): Unit = {
    val dir = Files.createTempDirectory("FileTimesTest")
    try fn(dir)
    finally {
      dir.toFile().listFiles().foreach { f =>
        f.setWritable(true)
        Files.delete(f.toPath())
      }
      Files.delete(dir)
    }
  }

  private def readOnlyFile(dir: Path, name: String): File = {
    val path = dir.resolve(name)
    Files.write(path, "content".getBytes())
    val file = path.toFile()
    assertTrue("setReadOnly", file.setReadOnly())
    file
  }

  @Test def directoryLastModified(): Unit = withTempDir { dir =>
    val file = dir.toFile()
    assertTrue("lastModified > 0", file.lastModified() > 0L)
    assertTrue("setLastModified", file.setLastModified(time1))
    assertEquals(time1, file.lastModified())
  }

  @Test def directorySetTimes(): Unit = withTempDir { dir =>
    Files.setLastModifiedTime(dir, FileTime.fromMillis(time1))
    assertEquals(time1, Files.getLastModifiedTime(dir).toMillis())
    assertEquals(time1, dir.toFile().lastModified())
  }

  @Test def readOnlyFileLastModified(): Unit = withTempDir { dir =>
    val file = readOnlyFile(dir, "ro")
    assertTrue("lastModified > 0", file.lastModified() > 0L)
    assertTrue("setLastModified", file.setLastModified(time1))
    assertEquals(time1, file.lastModified())
    assertFalse("still read-only", file.canWrite())
  }

  @Test def readOnlyFileSetTimes(): Unit = withTempDir { dir =>
    val path = readOnlyFile(dir, "ro").toPath()
    Files
      .getFileAttributeView(path, classOf[BasicFileAttributeView])
      .setTimes(FileTime.fromMillis(time1), null, null)
    assertEquals(time1, Files.getLastModifiedTime(path).toMillis())
    Files.setLastModifiedTime(path, FileTime.fromMillis(time2))
    assertEquals(time2, Files.getLastModifiedTime(path).toMillis())
  }

  @Test def copyAttributesOfReadOnlyFile(): Unit = withTempDir { dir =>
    val source = readOnlyFile(dir, "source")
    assertTrue("setLastModified", source.setLastModified(time1))
    val target = dir.resolve("target")
    Files.copy(source.toPath(), target, StandardCopyOption.COPY_ATTRIBUTES)
    assertEquals(time1, Files.getLastModifiedTime(target).toMillis())
    assertFalse("target read-only", target.toFile().canWrite())
    assertArrayEquals(
      Files.readAllBytes(source.toPath()),
      Files.readAllBytes(target)
    )
  }

  @Test def missingFile(): Unit = withTempDir { dir =>
    val file = dir.resolve("missing").toFile()
    assertEquals(0L, file.lastModified())
    assertFalse("setLastModified", file.setLastModified(time1))
  }
}
