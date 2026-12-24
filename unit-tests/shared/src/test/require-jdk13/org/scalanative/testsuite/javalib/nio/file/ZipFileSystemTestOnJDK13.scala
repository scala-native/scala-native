package org.scalanative.testsuite.javalib.nio.file

import java.net.URI
import java.nio.file._

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.utils.Platform.{
  executingInJVMOnLowerThanJDK, isWindows
}

import ZipTestArchive._

/* Opening archives through the API of JDK 11 and 13. */
class ZipFileSystemTestOnJDK13 {

  private def withAccessModeArchive(body: Path => Unit): Unit = {
    // The "accessMode" property exists since JDK 25
    assumeFalse(executingInJVMOnLowerThanJDK(25))
    withArchive(standardEntries)(body)
  }

  @Test def newFileSystemOfPath(): Unit = withArchive(standardEntries) {
    archive =>
      val fs = FileSystems.newFileSystem(archive)
      try assertEquals("hello", Files.readString(fs.getPath("/a/b/c.txt")))
      finally fs.close()
      val withEnv = FileSystems.newFileSystem(archive, env())
      try {
        assertEquals("top", Files.readString(withEnv.getPath("top.txt")))
        // Opened by path: not registered for its URI
        fsNotFound(FileSystems.getFileSystem(jarUri(archive)))
      } finally withEnv.close()
  }

  @Test def pathOfUri(): Unit = withArchive(standardEntries) { archive =>
    val uri = jarUri(archive)
    val fs = FileSystems.newFileSystem(uri, env())
    try {
      val p = Path.of(URI.create(uri.toString + "!/a/b/c.txt"))
      assertSame(fs, p.getFileSystem())
      assertEquals("hello", Files.readString(p))
      assertEquals(p, Path.of(p.toUri()))
    } finally fs.close()
  }

  @Test def createByPath(): Unit = withTempDir { dir =>
    val archive = dir.resolve("new.zip")
    val fs = FileSystems.newFileSystem(archive, env("create" -> "true"))
    try Files.writeString(fs.getPath("/a.txt"), "a")
    finally fs.close()
    val reopened = FileSystems.newFileSystem(archive)
    try assertEquals("a", Files.readString(reopened.getPath("/a.txt")))
    finally reopened.close()
  }

  @Test def accessModeReadOnly(): Unit = withAccessModeArchive { archive =>
    val fs = FileSystems.newFileSystem(archive, env("accessMode" -> "readOnly"))
    try {
      assertTrue(fs.isReadOnly())
      new ZipFileSystemReadOnlyTest().assertReadOnly(fs)
    } finally fs.close()
  }

  @Test def accessModeReadWrite(): Unit = withAccessModeArchive { archive =>
    val readWrite = env("accessMode" -> "readWrite")
    val fs = FileSystems.newFileSystem(archive, readWrite)
    try {
      assertFalse(fs.isReadOnly())
      Files.writeString(fs.getPath("/new.txt"), "new")
    } finally fs.close()
    val reopened = FileSystems.newFileSystem(archive)
    try assertEquals("new", Files.readString(reopened.getPath("/new.txt")))
    finally reopened.close()

    // On Windows the read-only file then fails to be deleted
    if (!isWindows) {
      archive.toFile().setWritable(false)
      try {
        assumeFalse("running as root?", Files.isWritable(archive))
        ioException(FileSystems.newFileSystem(archive, readWrite))
      } finally archive.toFile().setWritable(true)
    }
  }

  @Test def accessModeOther(): Unit = withAccessModeArchive { archive =>
    illegalArgument(
      FileSystems.newFileSystem(archive, env("accessMode" -> "bogus"))
    )
    illegalArgument(
      FileSystems.newFileSystem(
        archive,
        env("accessMode" -> "readOnly", "create" -> "true")
      )
    )
  }
}
