package org.scalanative.testsuite.javalib.nio.file

import java.io.ByteArrayInputStream
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file._
import java.nio.file.attribute.{DosFileAttributeView, PosixFilePermissions}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform
import org.scalanative.testsuite.utils.Platform.isWindows

class FilesErrorMappingTest {

  @Test def newDirectoryStreamOnFileThrowsNotDirectory(): Unit =
    withTempDirectory { dir =>
      val file = Files.createFile(dir.resolve("file"))
      assertThrows(
        classOf[NotDirectoryException],
        Files.newDirectoryStream(file)
      )
    }

  @Test def deleteNonEmptyDirectoryThrowsDirectoryNotEmpty(): Unit =
    withTempDirectory { dir =>
      val sub = Files.createDirectory(dir.resolve("sub"))
      Files.createFile(sub.resolve("child"))
      val e = assertThrows(
        classOf[DirectoryNotEmptyException],
        Files.delete(sub)
      )
      assertEquals(sub.toString, e.getFile())
    }

  @Test def deleteReadOnlyFileThrowsAccessDeniedOnWindows(): Unit = {
    assumeTrue("read-only files can be unlinked on POSIX", isWindows)
    withTempDirectory { dir =>
      val file = Files.createFile(dir.resolve("ro"))
      assertTrue("setReadOnly", file.toFile().setReadOnly())
      val e = assertThrows(classOf[AccessDeniedException], Files.delete(file))
      assertEquals(file.toString, e.getFile())
      assertTrue("still exists", Files.exists(file))
    }
  }

  @Test def copyStreamOverReadOnlyFileThrowsAccessDeniedOnWindows(): Unit = {
    assumeTrue("read-only files can be replaced on POSIX", isWindows)
    withTempDirectory { dir =>
      val file = Files.createFile(dir.resolve("ro"))
      assertTrue("setReadOnly", file.toFile().setReadOnly())
      assertThrows(
        classOf[AccessDeniedException],
        Files.copy(
          new ByteArrayInputStream(Array[Byte](1)),
          file,
          REPLACE_EXISTING
        )
      )
    }
  }

  @Test def createLinkOverExistingFileThrowsFileAlreadyExists(): Unit =
    withTempDirectory { dir =>
      val file = Files.createFile(dir.resolve("file"))
      val link = Files.createFile(dir.resolve("link"))
      val e = assertThrows(
        classOf[FileAlreadyExistsException],
        Files.createLink(link, file)
      )
      assertEquals(link.toString, e.getFile())
    }

  @Test def createLinkToMissingFileThrowsNoSuchFile(): Unit =
    withTempDirectory { dir =>
      assertThrows(
        classOf[NoSuchFileException],
        Files.createLink(dir.resolve("link"), dir.resolve("missing"))
      )
    }

  @Test def createLinkInMissingDirectoryThrowsNoSuchFile(): Unit =
    withTempDirectory { dir =>
      val file = Files.createFile(dir.resolve("file"))
      assertThrows(
        classOf[NoSuchFileException],
        Files.createLink(dir.resolve("missing").resolve("link"), file)
      )
    }

  @Test def createLinkToDirectoryThrowsAccessDeniedOnWindows(): Unit = {
    assumeTrue(isWindows)
    withTempDirectory { dir =>
      val sub = Files.createDirectory(dir.resolve("sub"))
      assertThrows(
        classOf[AccessDeniedException],
        Files.createLink(dir.resolve("link"), sub)
      )
    }
  }

  @Test def createSymbolicLinkOverExistingFileThrowsFileAlreadyExists(): Unit =
    withTempDirectory { dir =>
      val target = Files.createFile(dir.resolve("target"))
      val link = Files.createFile(dir.resolve("link"))
      val e = assertThrows(
        classOf[FileAlreadyExistsException],
        Files.createSymbolicLink(link, target)
      )
      assertEquals(link.toString, e.getFile())
    }

  @Test def createSymbolicLinkWithoutPrivilegeThrowsFileSystemException()
      : Unit = {
    assumeFalse(
      "symbolic links can be created here",
      Platform.canCreateSymbolicLinks
    )
    withTempDirectory { dir =>
      val target = Files.createFile(dir.resolve("target"))
      val link = dir.resolve("link")
      val e = assertThrows(
        classOf[FileSystemException],
        Files.createSymbolicLink(link, target)
      )
      assertEquals(link.toString, e.getFile())
      assertNotNull("reason", e.getReason())
    }
  }

  @Test def toRealPathOfMissingFileKeepsShortNamesOnWindows(): Unit = {
    assumeTrue(isWindows)
    val missing = Paths.get("C:\\PROGRA~1\\missing-file")
    val e = assertThrows(classOf[NoSuchFileException], missing.toRealPath())
    assertEquals(missing.toString, e.getFile())
  }

  @Test def readSymbolicLinkOfRegularFileThrowsNotLink(): Unit =
    withTempDirectory { dir =>
      val file = Files.createFile(dir.resolve("file"))
      assertThrows(classOf[NotLinkException], Files.readSymbolicLink(file))
    }

  @Test def readSymbolicLinkOfMissingFileThrowsNoSuchFile(): Unit =
    withTempDirectory { dir =>
      assertThrows(
        classOf[NoSuchFileException],
        Files.readSymbolicLink(dir.resolve("missing"))
      )
    }

  @Test def readSymbolicLinkInMissingDirectoryThrowsNoSuchFile(): Unit =
    withTempDirectory { dir =>
      assertThrows(
        classOf[NoSuchFileException],
        Files.readSymbolicLink(dir.resolve("missing").resolve("link"))
      )
    }

  @Test def readSymbolicLinkInUntraversableDirectoryThrowsAccessDenied()
      : Unit = {
    assumeFalse(isWindows)
    withTempDirectory { dir =>
      val sub = Files.createDirectory(dir.resolve("sub"))
      val link = Files.createSymbolicLink(sub.resolve("link"), dir)
      Files.setPosixFilePermissions(
        sub,
        PosixFilePermissions.fromString("---------")
      )
      try {
        assumeTrue(
          "running with permission-bypassing privileges",
          sub.toFile().list() == null
        )
        assertThrows(
          classOf[AccessDeniedException],
          Files.readSymbolicLink(link)
        )
      } finally
        Files.setPosixFilePermissions(
          sub,
          PosixFilePermissions.fromString("rwx------")
        )
    }
  }

  private def withTempDirectory(use: Path => Unit): Unit = {
    val root = Files.createTempDirectory("files-error-mapping")
    try use(root)
    finally remove(root)
  }

  private def remove(path: Path): Unit = {
    if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
      val children = Files.list(path)
      try children.forEach(remove(_))
      finally children.close()
    }
    if (isWindows)
      Files
        .getFileAttributeView(path, classOf[DosFileAttributeView])
        .setReadOnly(false)
    Files.delete(path)
  }
}
