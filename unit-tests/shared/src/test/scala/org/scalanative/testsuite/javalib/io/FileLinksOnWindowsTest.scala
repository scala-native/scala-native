package org.scalanative.testsuite.javalib.io

import java.io.File
import java.nio.file.attribute.DosFileAttributeView
import java.nio.file.{Files, LinkOption, Path}

import org.junit.Assert._
import org.junit.Assume.assumeTrue
import org.junit.{Before, Test}

import org.scalanative.testsuite.utils.Platform.isWindows

import IoTestHelpers._

class FileLinksOnWindowsTest {
  private val targetTime = 1000000000000L

  @Before def windowsOnly(): Unit = assumeTrue("Windows only", isWindows)

  private def attributesOfLink(link: Path): DosFileAttributeView =
    Files.getFileAttributeView(
      link,
      classOf[DosFileAttributeView],
      LinkOption.NOFOLLOW_LINKS
    )

  private def assertReadOnly(expected: Boolean, path: Path): Unit =
    assertEquals(
      s"read-only: ${path.getFileName()}",
      expected,
      attributesOfLink(path).readAttributes().isReadOnly()
    )

  private def assertMissing(file: File): Unit = {
    assertFalse("exists", file.exists())
    assertFalse("isDirectory", file.isDirectory())
    assertFalse("isFile", file.isFile())
    assertFalse("isHidden", file.isHidden())
    assertFalse("canRead", file.canRead())
    assertFalse("canWrite", file.canWrite())
    assertFalse("canExecute", file.canExecute())
    assertEquals("length", 0L, file.length())
    assertEquals("lastModified", 0L, file.lastModified())
    assertNull("list", file.list())
    assertFalse("setReadOnly", file.setReadOnly())
    assertFalse("setWritable", file.setWritable(true))
    assertFalse("setLastModified", file.setLastModified(targetTime))
  }

  private def checkAttributesOfTarget(link: Path, target: Path): Unit = {
    val file = link.toFile()
    assertTrue(target.toFile().setLastModified(targetTime))
    assertEquals("lastModified", targetTime, file.lastModified())
    assertEquals("length", target.toFile().length(), file.length())

    attributesOfLink(link).setHidden(true)
    assertFalse("hidden link", file.isHidden())
    assertFalse("hidden link", Files.isHidden(link))
    attributesOfLink(link).setHidden(false)
    attributesOfLink(target).setHidden(true)
    assertTrue("hidden target", file.isHidden())
    assertTrue("hidden target", Files.isHidden(link))
    attributesOfLink(target).setHidden(false)
  }

  private def createLargeDirectory(path: Path): Path = {
    Files.createDirectory(path)
    for (i <- 0 until 100)
      Files.createFile(path.resolve(s"a-file-with-quite-a-long-name-$i"))
    path
  }

  @Test def lengthOfDirectory(): Unit = withTemporaryDirectory { dir =>
    val large = createLargeDirectory(dir.toPath().resolve("large"))
    assumeTrue(
      "NTFS reports the size of a directory index",
      Files.getFileStore(large).`type`() == "NTFS"
    )
    val length = large.toFile().length()
    assertTrue(s"length: $length", length > 0)
  }

  @Test def junctionHasAttributesOfTarget(): Unit =
    withTemporaryDirectory { dir =>
      val target = createLargeDirectory(dir.toPath().resolve("target"))
      val link = dir.toPath().resolve("junction")
      createJunction(link, target)
      checkAttributesOfTarget(link, target)
    }

  @Test def danglingJunctionIsMissing(): Unit =
    withTemporaryDirectory { dir =>
      val target = Files.createDirectory(dir.toPath().resolve("target"))
      val link = dir.toPath().resolve("junction")
      createJunction(link, target)
      Files.delete(target)
      try assertMissing(link.toFile())
      finally Files.delete(link)
    }

  @Test def symbolicLinkHasAttributesOfTarget(): Unit = {
    assumeSymbolicLinks()
    withTemporaryDirectory { dir =>
      val base = dir.toPath()
      val file = Files.write(base.resolve("file"), Array[Byte](1, 2, 3))
      val directory = createLargeDirectory(base.resolve("directory"))
      val fileLink = Files.createSymbolicLink(base.resolve("link"), file)
      val linkToLink = Files.createSymbolicLink(base.resolve("link2"), fileLink)
      val dirLink = Files.createSymbolicLink(base.resolve("dir"), directory)
      checkAttributesOfTarget(fileLink, file)
      checkAttributesOfTarget(linkToLink, file)
      checkAttributesOfTarget(dirLink, directory)
    }
  }

  @Test def danglingSymbolicLinkIsMissing(): Unit = {
    assumeSymbolicLinks()
    withTemporaryDirectory { dir =>
      val base = dir.toPath()
      val link =
        Files.createSymbolicLink(base.resolve("link"), base.resolve("none"))
      assertMissing(link.toFile())
      val loop = base.resolve("loop")
      Files.createSymbolicLink(loop, loop)
      assertMissing(loop.toFile())
    }
  }

  @Test def readOnlyAttributeOfSymbolicLinkTarget(): Unit = {
    assumeSymbolicLinks()
    withTemporaryDirectory { dir =>
      val base = dir.toPath()
      val target = Files.createFile(base.resolve("target"))
      val link = Files.createSymbolicLink(base.resolve("link"), target)
      val linkToLink = Files.createSymbolicLink(base.resolve("link2"), link)
      for (file <- Seq(link.toFile(), linkToLink.toFile())) {
        def check(readOnly: Boolean): Unit = {
          assertReadOnly(readOnly, target)
          assertReadOnly(false, file.toPath())
          assertEquals("canWrite", !readOnly, file.canWrite())
        }
        assertTrue(file.setReadOnly())
        check(readOnly = true)
        assertTrue(file.setWritable(true))
        check(readOnly = false)
        assertTrue(file.setWritable(false))
        check(readOnly = true)
        assertTrue(file.setWritable(true))
      }

      attributesOfLink(link).setReadOnly(true)
      assertTrue("canWrite", link.toFile().canWrite())
      assertTrue(link.toFile().setWritable(true))
      assertReadOnly(true, link)
      attributesOfLink(link).setReadOnly(false)
    }
  }

  @Test def readOnlyAttributeOfFileInJunction(): Unit =
    withTemporaryDirectory { dir =>
      val directory = Files.createDirectory(dir.toPath().resolve("target"))
      val target = Files.createFile(directory.resolve("file"))
      val link = dir.toPath().resolve("junction")
      createJunction(link, directory)
      val file = link.resolve("file").toFile()
      assertTrue(file.setReadOnly())
      assertReadOnly(true, target)
      assertTrue(file.setWritable(true))
      assertReadOnly(false, target)
      assertFalse(link.toFile().setReadOnly())
      assertReadOnly(false, directory)
    }

  @Test def readOnlyAttributeOfDirectoryBehindLink(): Unit = {
    assumeSymbolicLinks()
    withTemporaryDirectory { dir =>
      val target = Files.createDirectory(dir.toPath().resolve("target"))
      val link =
        Files.createSymbolicLink(dir.toPath().resolve("link"), target)
      assertFalse(link.toFile().setReadOnly())
      assertFalse(link.toFile().setWritable(true))
      attributesOfLink(link).setReadOnly(true)
      assertTrue("canWrite", link.toFile().canWrite())
      attributesOfLink(link).setReadOnly(false)
    }
  }

  @Test def deletingLinkKeepsTargetReadOnly(): Unit = {
    assumeSymbolicLinks()
    withTemporaryDirectory { dir =>
      val target = Files.createFile(dir.toPath().resolve("target"))
      val link =
        Files.createSymbolicLink(dir.toPath().resolve("link"), target)
      assertTrue(target.toFile().setReadOnly())
      try {
        assertTrue(link.toFile().delete())
        assertReadOnly(true, target)
      } finally target.toFile().setWritable(true)
    }
  }
}
