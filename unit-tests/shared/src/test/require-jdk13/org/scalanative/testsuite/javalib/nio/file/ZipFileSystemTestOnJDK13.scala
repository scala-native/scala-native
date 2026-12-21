package org.scalanative.testsuite.javalib.nio.file

import java.net.URI
import java.nio.file._
import java.util.HashMap

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform.{
  executingInJVMOnLowerThanJDK,
  isWindows
}

import ZipTestArchive._

/* R1, R5, R9 through the API of JDK 11 and 13. */
class ZipFileSystemTestOnJDK13 {

  @Test def newFileSystemOfPathOnly(): Unit = withArchive(standardEntries) {
    archive =>
      val fs = FileSystems.newFileSystem(archive)
      try assertEquals("hello", Files.readString(fs.getPath("/a/b/c.txt")))
      finally fs.close()
  }

  @Test def newFileSystemOfPathAndEnv(): Unit =
    withArchive(standardEntries) { archive =>
      val fs = FileSystems.newFileSystem(archive, new HashMap[String, Object]())
      try {
        assertEquals("top", Files.readString(fs.getPath("top.txt")))
        // Opened by path: not registered for its URI
        assertThrows(
          classOf[FileSystemNotFoundException],
          FileSystems.getFileSystem(jarUri(archive))
        )
      } finally fs.close()
    }

  @Test def pathOfUri(): Unit = withArchive(standardEntries) { archive =>
    val uri = jarUri(archive)
    val fs = FileSystems.newFileSystem(uri, new HashMap[String, Object]())
    try {
      val p = Path.of(URI.create(uri.toString + "!/a/b/c.txt"))
      assertSame(fs, p.getFileSystem())
      assertEquals("hello", Files.readString(p))
      assertEquals(p, Path.of(p.toUri()))
    } finally fs.close()
  }

  // The "accessMode" property exists since JDK 25
  @Test def accessModeReadOnly(): Unit = {
    assumeFalse(executingInJVMOnLowerThanJDK(25))
    withArchive(standardEntries) { archive =>
      val env = new HashMap[String, Object]()
      env.put("accessMode", "readOnly")
      val fs = FileSystems.newFileSystem(archive, env)
      try {
        assertTrue(fs.isReadOnly())
        new ZipFileSystemReadOnlyTest().assertReadOnly(fs)
      } finally fs.close()
    }
  }

  @Test def accessModeOther(): Unit = {
    assumeFalse(executingInJVMOnLowerThanJDK(25))
    withArchive(standardEntries) { archive =>
      val env = new HashMap[String, Object]()
      env.put("accessMode", "bogus")
      assertThrows(
        classOf[IllegalArgumentException],
        FileSystems.newFileSystem(archive, env)
      )
      env.put("accessMode", "readOnly")
      env.put("create", "true")
      assertThrows(
        classOf[IllegalArgumentException],
        FileSystems.newFileSystem(archive, env)
      )
    }
  }

  @Test def createByPath(): Unit = withTempDir { dir =>
    val archive = dir.resolve("new.zip")
    val env = new HashMap[String, Object]()
    env.put("create", "true")
    val fs = FileSystems.newFileSystem(archive, env)
    try Files.writeString(fs.getPath("/a.txt"), "a")
    finally fs.close()
    val reopened = FileSystems.newFileSystem(archive)
    try assertEquals("a", Files.readString(reopened.getPath("/a.txt")))
    finally reopened.close()
  }

  @Test def accessModeReadWrite(): Unit = {
    assumeFalse(executingInJVMOnLowerThanJDK(25))
    withArchive(standardEntries) { archive =>
      val env = new HashMap[String, Object]()
      env.put("accessMode", "readWrite")
      val fs = FileSystems.newFileSystem(archive, env)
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
          assertThrows(
            classOf[java.io.IOException],
            FileSystems.newFileSystem(archive, env)
          )
        } finally archive.toFile().setWritable(true)
      }
    }
  }
}
