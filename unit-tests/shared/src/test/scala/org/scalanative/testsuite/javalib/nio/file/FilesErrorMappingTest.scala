package org.scalanative.testsuite.javalib.nio.file

import java.io.ByteArrayInputStream
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file._
import java.nio.file.attribute.{DosFileAttributeView, PosixFilePermissions}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.javalib.io.IoTestHelpers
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

  // Any other class of FileSystemException is a different error
  private def assertUnspecified(file: Path)(code: => Any): Unit = {
    val e = assertThrows(classOf[FileSystemException], code)
    assertEquals(classOf[FileSystemException], e.getClass())
    assertEquals(file.toString, e.getFile())
    assertNotNull("reason", e.getReason())
  }

  @Test def toRealPathOfMissingFileWithoutFollowingLinks(): Unit =
    withTempDirectory { dir =>
      assertThrows(
        classOf[NoSuchFileException],
        dir.resolve("missing").toRealPath(LinkOption.NOFOLLOW_LINKS)
      )
    }

  @Test def toRealPathOfDanglingLinkWithoutFollowingLinks(): Unit = {
    assumeTrue("symbolic links", Platform.canCreateSymbolicLinks)
    withTempDirectory { dir =>
      val real = dir.toRealPath()
      val link =
        Files.createSymbolicLink(real.resolve("link"), real.resolve("missing"))
      try {
        assertThrows(classOf[NoSuchFileException], link.toRealPath())
        assertEquals(link, link.toRealPath(LinkOption.NOFOLLOW_LINKS))
      } finally Files.delete(link)
    }
  }

  private def assertRealPath(path: Path, expected: Path): Unit =
    assertEquals(
      path.toString,
      expected,
      path.toRealPath(LinkOption.NOFOLLOW_LINKS)
    )

  @Test def toRealPathWithoutFollowingLinksRemovesDots(): Unit =
    withTempDirectory { tmp =>
      val dir = tmp.toRealPath()
      val file = Files.createFile(dir.resolve("file"))
      val existing = Files.createFile(dir.resolve("existing"))
      val sub = Files.createDirectory(dir.resolve("sub"))
      Files.createDirectory(sub.resolve("deep"))
      val root = dir.getRoot()
      Seq(
        dir.resolve("file/../existing") -> existing,
        dir.resolve("sub/../existing") -> existing,
        dir.resolve("./existing") -> existing,
        dir.resolve("file/.") -> file,
        dir.resolve("sub/.") -> sub,
        dir.resolve("sub/..") -> dir,
        dir.resolve("sub/deep/../../existing") -> existing,
        root.resolve("..").resolve(root.relativize(existing)) -> existing,
        root.resolve("..") -> root
      ).foreach {
        case (path, expected) => assertRealPath(path, expected)
      }
    }

  // Windows removes these names without looking at them
  @Test def toRealPathWithoutFollowingLinksKeepsDotsAfterLinksOnUnix(): Unit = {
    assumeFalse(isWindows)
    withTempDirectory { tmp =>
      val dir = tmp.toRealPath()
      val deep = Files.createDirectories(dir.resolve("sub/deep"))
      Files.createFile(dir.resolve("sub/in"))
      Files.createFile(dir.resolve("existing"))
      Files.createSymbolicLink(dir.resolve("link"), deep)
      Files.createSymbolicLink(dir.resolve("dangling"), dir.resolve("gone"))

      Seq(
        "link/.." -> "link/..",
        "link/../in" -> "link/../in",
        "link/../deep/../in" -> "link/../in",
        "sub/../link/./../in" -> "link/../in",
        "dangling/." -> "dangling"
      ).foreach {
        case (path, expected) =>
          assertRealPath(dir.resolve(path), dir.resolve(expected))
      }

      Seq(
        "missing/.." -> "missing",
        "missing/../existing" -> "missing",
        "link/../existing" -> "link/../existing",
        "dangling/../existing" -> "dangling/../existing"
      ).foreach {
        case (path, missing) =>
          val e = assertThrows(
            classOf[NoSuchFileException],
            dir.resolve(path).toRealPath(LinkOption.NOFOLLOW_LINKS)
          )
          assertEquals(path, dir.resolve(missing).toString, e.getFile())
      }
    }
  }

  @Test def toRealPathInUntraversableDirectoryThrowsAccessDenied(): Unit =
    withUntraversableDirectory { link =>
      val e = assertThrows(
        classOf[AccessDeniedException],
        link.toRealPath(LinkOption.NOFOLLOW_LINKS)
      )
      assertEquals(link.toString, e.getFile())
    }

  @Test def toRealPathOfChildOfFileOnWindows(): Unit = {
    assumeTrue(isWindows)
    withTempDirectory { dir =>
      val child = Files.createFile(dir.resolve("file")).resolve("child")
      assertUnspecified(child)(child.toRealPath())
      assertUnspecified(child)(child.toRealPath(LinkOption.NOFOLLOW_LINKS))
    }
  }

  @Test def toRealPathOfJunctionToFileOnWindows(): Unit = {
    assumeTrue(isWindows)
    withTempDirectory { dir =>
      val junction = dir.resolve("junction")
      IoTestHelpers.createJunction(
        junction,
        Files.createFile(dir.resolve("file"))
      )
      try assertUnspecified(junction)(junction.toRealPath())
      finally Files.delete(junction)
    }
  }

  @Test def toRealPathOfLinkLoopOnWindows(): Unit = {
    assumeTrue(isWindows)
    assumeTrue("symbolic links", Platform.canCreateSymbolicLinks)
    withTempDirectory { dir =>
      val link = dir.resolve("link")
      Files.createSymbolicLink(link, link)
      try {
        assertUnspecified(link)(link.toRealPath())
        assertEquals(
          dir.toRealPath().resolve("link"),
          link.toRealPath(LinkOption.NOFOLLOW_LINKS)
        )
      } finally Files.delete(link)
    }
  }

  @Test def toRealPathWithoutFollowingLinksCorrectsNamesOnWindows(): Unit = {
    assumeTrue(isWindows)
    withTempDirectory { dir =>
      Files.createFile(dir.resolve("File"))
      val path = dir.resolve("x\\..\\fILE")
      val real = dir.toRealPath().resolve("File").toString
      assertEquals(real, path.toRealPath().toString)
      assertEquals(
        real,
        path.toRealPath(LinkOption.NOFOLLOW_LINKS).toString
      )
    }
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

  @Test def readSymbolicLinkInUntraversableDirectoryThrowsAccessDenied(): Unit =
    withUntraversableDirectory { link =>
      assertThrows(
        classOf[AccessDeniedException],
        Files.readSymbolicLink(link)
      )
    }

  private def withUntraversableDirectory(use: Path => Unit): Unit = {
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
        use(link)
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
