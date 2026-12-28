package org.scalanative.testsuite.javalib.nio.file

import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file._

import org.junit.Assert._
import org.junit.Assume.{assumeFalse, assumeTrue}
import org.junit.{Before, Test}

import org.scalanative.testsuite.javalib.io.IoTestHelpers.withTemporaryDirectory
import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform

class FilesCopySymbolicLinkTest {

  @Before def assumeSymbolicLinks(): Unit =
    assumeTrue(
      "Symbolic link creation requires admin privileges or Developer Mode",
      Platform.canCreateSymbolicLinks
    )

  private val content = Array[Byte](1, 2, 3)

  private class Fixture(dir: Path) {
    val file = Files.write(dir.resolve("file"), content)
    val full = Files.createDirectory(dir.resolve("full"))
    Files.write(full.resolve("entry"), content)
    val empty = Files.createDirectory(dir.resolve("empty"))

    private def link(name: String, target: Path): Path =
      Files.createSymbolicLink(dir.resolve(name), target)
    val toFile = link("toFile", file)
    val toFile2 = link("toFile2", file)
    val toFull = link("toFull", full)
    val toEmpty = link("toEmpty", empty)
    val dangling = link("dangling", dir.resolve("missing"))

    def assertTargetsIntact(): Unit = {
      assertContent(file)
      assertContent(full.resolve("entry"))
      assertTrue(Files.isDirectory(empty, NOFOLLOW_LINKS))
    }
  }

  private def withLinks(f: Fixture => Unit): Unit =
    withTemporaryDirectory { dir => f(new Fixture(dir.toPath())) }

  private def assertContent(file: Path): Unit = {
    assertTrue(s"$file", Files.isRegularFile(file, NOFOLLOW_LINKS))
    assertArrayEquals(content, Files.readAllBytes(file))
  }

  private def assertEmptyDirectory(dir: Path): Unit = {
    assertTrue(s"$dir", Files.isDirectory(dir, NOFOLLOW_LINKS))
    assertEquals(0, dir.toFile().list().length)
  }

  @Test def withoutReplaceExisting(): Unit = withLinks { f =>
    import f._
    Seq(
      toFile -> toFile,
      file -> toFile,
      toFile -> toFile2,
      toFull -> toFull,
      full -> toFull,
      file -> dangling
    ).foreach {
      case (source, target) =>
        assertThrows(
          s"$source, $target",
          classOf[FileAlreadyExistsException],
          Files.copy(source, target)
        )
        assertTrue(Files.isSymbolicLink(target))
    }
    assertThrows(
      classOf[NoSuchFileException],
      Files.copy(dangling, dangling)
    )
    assertTargetsIntact()
  }

  @Test def fileLinkOntoItself(): Unit = withLinks { f =>
    import f._
    // The link is deleted before the source is opened
    assertThrows(
      classOf[NoSuchFileException],
      Files.copy(toFile, toFile, REPLACE_EXISTING)
    )
    assertFalse(Files.exists(toFile, NOFOLLOW_LINKS))
    assertTargetsIntact()
  }

  @Test def fileOntoLinkToIt(): Unit = withLinks { f =>
    import f._
    Files.copy(file, toFile, REPLACE_EXISTING)
    assertContent(toFile)
    Files.copy(toFile2, dangling, REPLACE_EXISTING)
    assertContent(dangling)
    assertTargetsIntact()
  }

  @Test def otherFileOntoLink(): Unit = withLinks { f =>
    import f._
    val other = Files.write(full.resolve("other"), Array[Byte](4))
    Files.copy(other, toFile, REPLACE_EXISTING)
    assertFalse(Files.isSymbolicLink(toFile))
    assertArrayEquals(Array[Byte](4), Files.readAllBytes(toFile))
    assertTargetsIntact()
  }

  @Test def otherFileOntoHardLink(): Unit = withLinks { f =>
    import f._
    val other = Files.write(full.resolve("other"), Array[Byte](4))
    val hardLink = Files.createLink(full.resolve("hardLink"), file)
    Files.copy(other, hardLink, REPLACE_EXISTING)
    assertArrayEquals(Array[Byte](4), Files.readAllBytes(hardLink))
    assertTargetsIntact()
  }

  @Test def linkOntoItsTarget(): Unit = withLinks { f =>
    import f._
    Seq(toFile -> file, toFull -> full, toEmpty -> empty).foreach {
      case (link, target) =>
        Files.copy(link, target)
        Files.copy(link, target, REPLACE_EXISTING)
        assertTrue(Files.isSymbolicLink(link))
    }
    assertTargetsIntact()
  }

  @Test def directoryLinks(): Unit = {
    withLinks { f =>
      import f._
      Files.copy(toFull, toFull, REPLACE_EXISTING)
      assertEmptyDirectory(toFull)
      Files.copy(empty, toEmpty, REPLACE_EXISTING)
      assertEmptyDirectory(toEmpty)
      assertTargetsIntact()
    }
    withLinks { f =>
      import f._
      Files.copy(full, toFull, REPLACE_EXISTING)
      assertEmptyDirectory(toFull)
      assertTargetsIntact()
    }
  }

  @Test def danglingSource(): Unit = withLinks { f =>
    import f._
    Seq(dangling, file, empty).foreach { target =>
      assertThrows(
        s"$target",
        classOf[NoSuchFileException],
        Files.copy(dangling, target, REPLACE_EXISTING)
      )
    }
    assertTrue(Files.isSymbolicLink(dangling))
    assertTargetsIntact()
  }

  @Test def unreadableSource(): Unit = {
    assumeFalse("POSIX permissions", Platform.isWindows)
    withLinks { f =>
      import f._
      val source = Files.write(empty.resolve("source"), Array[Byte](4))
      source.toFile().setReadable(false)
      assumeFalse("root reads any file", Files.isReadable(source))
      def assertDenied(target: Path): Unit =
        assertThrows(
          classOf[AccessDeniedException],
          Files.copy(source, target, REPLACE_EXISTING)
        )

      assertDenied(file)
      assertDenied(toFile)
      assertTrue(Files.isSymbolicLink(toFile))
      val missing = empty.resolve("missing")
      assertDenied(missing)
      assertFalse(Files.exists(missing))
      assertTargetsIntact()
    }
  }

  @Test def noFollowLinks(): Unit = withLinks { f =>
    import f._
    Seq(toFile, toFull, toEmpty, dangling).foreach { link =>
      Files.copy(link, link, NOFOLLOW_LINKS)
      Files.copy(link, link, NOFOLLOW_LINKS, REPLACE_EXISTING)
      assertTrue(Files.isSymbolicLink(link))
    }
    assertThrows(
      classOf[DirectoryNotEmptyException],
      Files.copy(toFull, full, NOFOLLOW_LINKS, REPLACE_EXISTING)
    )
    assertTargetsIntact()
  }

  @Test def moveOverLinks(): Unit = withLinks { f =>
    import f._
    assertThrows(
      classOf[FileAlreadyExistsException],
      Files.move(file, dangling)
    )
    assertThrows(
      classOf[DirectoryNotEmptyException],
      Files.move(toFull, full, REPLACE_EXISTING)
    )
    assertTargetsIntact()

    Files.move(file, dangling, REPLACE_EXISTING)
    assertContent(dangling)
    Files.move(full, toFull, REPLACE_EXISTING)
    assertContent(toFull.resolve("entry"))
    assertFalse(Files.isSymbolicLink(toFull))
    Files.move(toEmpty, empty, REPLACE_EXISTING)
    assertTrue(Files.isSymbolicLink(empty))
  }
}
