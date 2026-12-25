package org.scalanative.testsuite.javalib.nio.file

import java.nio.ByteBuffer
import java.nio.file.StandardCopyOption._
import java.nio.file._
import java.nio.file.attribute._

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{BeforeClass, Test}

import org.scalanative.testsuite.javalib.io.IoTestHelpers
import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform

import scala.scalanative.junit.utils.CollectionConverters._

object FilesCopyWindowsAttributesTest {
  @BeforeClass def assumeIsWindows(): Unit =
    assumeTrue("Windows-specific behaviour", Platform.isWindows)
}

class FilesCopyWindowsAttributesTest {
  private val time = FileTime.fromMillis(1000000000000L)

  private def withTempDir(fn: Path => Unit): Unit =
    IoTestHelpers.withTemporaryDirectory { file =>
      val dir = file.toPath()
      assumeTrue(
        "user-defined attributes are not supported",
        Files.getFileStore(dir).supportsFileAttributeView("user")
      )
      fn(dir)
    }

  private def setUser(path: Path, name: String, value: String): Unit =
    Files.setAttribute(path, s"user:$name", ByteBuffer.wrap(value.getBytes()))

  private def userAttributes(path: Path): Map[String, String] =
    Files
      .getFileAttributeView(path, classOf[UserDefinedFileAttributeView])
      .list()
      .toScalaSeq
      .map { name =>
        val value = Files.getAttribute(path, s"user:$name")
        name -> new String(value.asInstanceOf[Array[Byte]])
      }
      .toMap

  private def createEntry(path: Path, isDirectory: Boolean): Path = {
    if (isDirectory) Files.createDirectory(path)
    else Files.write(path, path.getFileName().toString().getBytes())
    setUser(path, path.getFileName().toString(), "value")
    path
  }

  // The existing target, Some(isDirectory), and the options
  private val copyCases: Seq[(Option[Boolean], Array[CopyOption])] =
    Seq(
      None -> Array[CopyOption](),
      None -> Array[CopyOption](COPY_ATTRIBUTES),
      None -> Array[CopyOption](LinkOption.NOFOLLOW_LINKS),
      Some(false) -> Array[CopyOption](REPLACE_EXISTING),
      Some(true) -> Array[CopyOption](REPLACE_EXISTING),
      Some(false) -> Array[CopyOption](REPLACE_EXISTING, COPY_ATTRIBUTES),
      Some(true) -> Array[CopyOption](REPLACE_EXISTING, COPY_ATTRIBUTES)
    )

  private def forAllCopies(sourceIsDirectory: Boolean)(
      check: (Path, Array[CopyOption]) => Unit
  ): Unit = copyCases.foreach {
    case (targetIsDirectory, options) =>
      withTempDir { dir =>
        val source = createEntry(dir.resolve("source"), sourceIsDirectory)
        val target = dir.resolve("target")
        targetIsDirectory.foreach(createEntry(target, _))
        Files.setAttribute(source, "dos:hidden", true)
        Files.setLastModifiedTime(source, time)
        Files.copy(source, target, options: _*)
        check(target, options)
      }
  }

  @Test def fileCopyKeepsAttributes(): Unit =
    forAllCopies(sourceIsDirectory = false) { (target, _) =>
      assertEquals(Map("source" -> "value"), userAttributes(target))
      assertEquals("source", new String(Files.readAllBytes(target)))
      assertEquals(true, Files.getAttribute(target, "dos:hidden"))
      assertEquals(time, Files.getLastModifiedTime(target))
    }

  @Test def directoryCopyHasNoUserAttributes(): Unit =
    forAllCopies(sourceIsDirectory = true) { (target, options) =>
      val copyAttributes = options.contains(COPY_ATTRIBUTES)
      assertTrue(Files.isDirectory(target))
      assertEquals(Map.empty, userAttributes(target))
      assertEquals(copyAttributes, Files.getAttribute(target, "dos:hidden"))
      // The JDK does not always keep the time of a directory
      if (!Platform.executingInJVM)
        assertEquals(copyAttributes, Files.getLastModifiedTime(target) == time)
    }

  @Test def emptyAndLargeUserAttributes(): Unit = withTempDir { dir =>
    val source = Files.createFile(dir.resolve("source"))
    val expected = Map("empty" -> "", "large" -> "x" * 200000)
    expected.foreach { case (name, value) => setUser(source, name, value) }
    val target = Files.copy(source, dir.resolve("target"))
    val copied = userAttributes(target)
    assertEquals(expected.keySet, copied.keySet)
    assertTrue("values differ", expected == copied) // too long to be printed
    assertEquals(0L, Files.size(target))
  }

  @Test def copyThroughSymbolicLink(): Unit = {
    assumeTrue(Platform.canCreateSymbolicLinks)
    withTempDir { dir =>
      val source = createEntry(dir.resolve("source"), isDirectory = false)
      val link = Files.createSymbolicLink(dir.resolve("link"), source)
      val target = Files.copy(link, dir.resolve("target"))
      assertFalse(Files.isSymbolicLink(target))
      assertEquals(Map("source" -> "value"), userAttributes(target))
    }
  }

  @Test def longPaths(): Unit = withTempDir { root =>
    val dir = (1 to 6).foldLeft(root)((d, _) => d.resolve("d" * 50))
    Files.createDirectories(dir)
    val source = createEntry(dir.resolve("source"), isDirectory = false)
    val target = Files.copy(source, dir.resolve("target"))
    assertEquals(Map("source" -> "value"), userAttributes(target))
  }

  @Test def missingTargetParent(): Unit = withTempDir { dir =>
    val source = createEntry(dir.resolve("source"), isDirectory = false)
    val target = dir.resolve("missing").resolve("target")
    val ex =
      assertThrows(classOf[NoSuchFileException], Files.copy(source, target))
    assertEquals(source.toString(), ex.getFile())
    assertEquals(target.toString(), ex.getOtherFile())
  }

  @Test def createFileOnExistingDirectory(): Unit = withTempDir { dir =>
    def check(path: Path): Unit = {
      val ex =
        assertThrows(classOf[AccessDeniedException], Files.createFile(path))
      assertEquals(path.toString(), ex.getFile())
    }
    check(dir)
    check(Paths.get("."))
    if (Platform.canCreateSymbolicLinks)
      check(Files.createSymbolicLink(dir.resolve("link"), dir))
    val file = Files.createFile(dir.resolve("file"))
    assertThrows(classOf[FileAlreadyExistsException], Files.createFile(file))
  }
}
