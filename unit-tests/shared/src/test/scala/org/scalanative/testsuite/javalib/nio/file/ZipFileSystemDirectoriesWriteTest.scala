package org.scalanative.testsuite.javalib.nio.file

import java.io.IOException
import java.nio.file._

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform.executingInJVM

import ZipTestArchive._
import ZipTestWriting._

/* W3: directories and deletion. */
class ZipFileSystemDirectoriesWriteTest {

  @Test def createDirectory(): Unit = withNewArchive { (archive, fs) =>
    val d = fs.getPath("/d")
    assertEquals(d, Files.createDirectory(d))
    assertTrue(Files.isDirectory(d))
    assertThrows(classOf[FileAlreadyExistsException], Files.createDirectory(d))
    assertThrows(
      classOf[FileAlreadyExistsException],
      Files.createDirectory(fs.getPath("/"))
    )
    assertThrows(
      classOf[NoSuchFileException],
      Files.createDirectory(fs.getPath("/p/q"))
    )
    val f = writeString(fs.getPath("/f.txt"), "f")
    assertThrows(classOf[FileAlreadyExistsException], Files.createDirectory(f))
    assertTrue(Files.isRegularFile(f))

    Files.createDirectories(fs.getPath("/x/y/z"))
    assertTrue(Files.isDirectory(fs.getPath("/x/y/z")))
    assertEquals(fs.getPath("/x"), Files.createDirectories(fs.getPath("/x")))
    assertThrows(
      classOf[FileAlreadyExistsException],
      Files.createDirectories(f)
    )
    // JDK 21 creates a directory below the file
    try {
      Files.createDirectories(fs.getPath("/f.txt/sub"))
      if (!executingInJVM) fail("expected an IOException")
    } catch { case _: IOException => () }

    // Relative paths are relative to the root
    Files.createDirectory(fs.getPath("rel"))
    assertTrue(Files.isDirectory(fs.getPath("/rel")))
  }

  @Test def directoriesArePersisted(): Unit = withTempDir { dir =>
    val archive = dir.resolve("dirs.zip")
    val fs = create(archive)
    try {
      Files.createDirectories(fs.getPath("/x/y"))
      writeString(fs.getPath("/x/f"), "f")
    } finally fs.close()
    assertEquals(javaList("x/=", "x/f=f", "x/y/="), zipFileContents(archive))
    assertEquals(java.util.zip.ZipEntry.STORED, zipFileMethod(archive, "x/y/"))
    update(archive) { fs =>
      assertEquals(
        javaList("/", "/x", "/x/f", "/x/y"),
        walk(fs.getPath("/"))
      )
      assertTrue(Files.isDirectory(fs.getPath("/x/y")))
    }
  }

  @Test def delete(): Unit = withArchive(standardEntries) { archive =>
    update(archive) { fs =>
      val top = fs.getPath("/top.txt")
      Files.delete(top)
      assertFalse(Files.exists(top))
      assertThrows(classOf[NoSuchFileException], Files.delete(top))
      assertFalse(Files.deleteIfExists(top))
      assertTrue(Files.deleteIfExists(fs.getPath("/dir")))
      assertFalse(Files.exists(fs.getPath("/dir")))

      // "/a" and "/a/b" exist only because of "/a/b/c.txt"
      assertThrows(
        classOf[DirectoryNotEmptyException],
        Files.delete(fs.getPath("/a"))
      )
      assertThrows(
        classOf[DirectoryNotEmptyException],
        Files.delete(fs.getPath("/"))
      )
      Files.delete(fs.getPath("/a/b/c.txt"))
      assertTrue(Files.isDirectory(fs.getPath("/a/b")))
      Files.delete(fs.getPath("/a/b"))
      assertFalse(Files.exists(fs.getPath("/a/b")))
      assertTrue(Files.isDirectory(fs.getPath("/a")))
    }
    update(archive)(fs => assertEquals(javaList(), list(fs.getPath("/"))))
  }

  @Test def deletingEveryEntry(): Unit = withArchive(standardEntries) {
    archive =>
      update(archive) { fs =>
        Files.delete(fs.getPath("/top.txt"))
        Files.delete(fs.getPath("/dir"))
        Files.delete(fs.getPath("/a/b/c.txt"))
      }
      // Directories without entries are not written
      assertEquals(22L, Files.size(archive))
      assertEquals(javaList(), zipFileContents(archive))
  }

  @Test def deleteAndRecreate(): Unit = withArchive(standardEntries) {
    archive =>
      update(archive) { fs =>
        Files.delete(fs.getPath("/top.txt"))
        writeString(fs.getPath("/top.txt"), "again")
        Files.delete(fs.getPath("/dir"))
        Files.createDirectory(fs.getPath("/dir"))
        writeString(fs.getPath("/dir/in"), "in")
      }
      assertEquals(
        javaList("a/b/c.txt=hello", "dir/=", "dir/in=in", "top.txt=again"),
        zipFileContents(archive)
      )
  }
}
