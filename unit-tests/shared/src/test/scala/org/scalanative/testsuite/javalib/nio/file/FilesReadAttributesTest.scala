package org.scalanative.testsuite.javalib.nio.file

import java.nio.file.{Files, LinkOption, NoSuchFileException, Path}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.javalib.io.IoTestHelpers.{
  withTemporaryDirectory, withTemporaryFile
}
import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform.isWindows

import scala.scalanative.junit.utils.CollectionConverters._

class FilesReadAttributesTest {
  private val basic = Seq(
    "creationTime",
    "fileKey",
    "isDirectory",
    "isOther",
    "isRegularFile",
    "isSymbolicLink",
    "lastAccessTime",
    "lastModifiedTime",
    "size"
  )

  private def checkNames(path: Path, attrs: String, names: Seq[String]): Unit =
    assertEquals(
      attrs,
      names.toJavaSet,
      Files.readAttributes(path, attrs).keySet()
    )

  private def checkNotRecognized(path: Path, attr: String): Unit = {
    assertThrows(
      attr,
      classOf[IllegalArgumentException],
      Files.readAttributes(path, attr)
    )
    assertThrows(
      attr,
      classOf[IllegalArgumentException],
      Files.getAttribute(path, attr)
    )
  }

  @Test def basicAndOwnerViews(): Unit = withTemporaryFile { file =>
    val path = file.toPath()
    checkNames(path, "*", basic)
    checkNames(path, "basic:*", basic)
    checkNames(path, "size,fileKey", Seq("size", "fileKey"))
    checkNames(path, "owner:*", Seq("owner"))
    val unknown = Seq("bogus", "basic:bogus", "basic:", "size,bogus") ++
      Seq("basic:owner", "basic:permissions", "basic:hidden") ++
      Seq("owner:size", "owner:fileKey", "owner:owner,fileKey")
    for (attr <- unknown) checkNotRecognized(path, attr)
  }

  @Test def settingAttributeOfOtherView(): Unit = withTemporaryFile { file =>
    val path = file.toPath()
    val (attr, value) =
      if (isWindows) ("hidden", Boolean.box(true))
      else ("permissions", Files.getPosixFilePermissions(path))
    assertThrows(
      classOf[IllegalArgumentException],
      Files.setAttribute(path, s"basic:$attr", value)
    )
    Files.setAttribute(
      path,
      s"${if (isWindows) "dos" else "posix"}:$attr",
      value
    )
  }

  @Test def settingOwner(): Unit = withTemporaryFile { file =>
    val path = file.toPath()
    val owner = Files.getOwner(path)
    val views = if (isWindows) Seq("owner", "acl") else Seq("owner", "posix")
    for (attr <- views.map(_ + ":owner")) {
      Files.setAttribute(path, attr, owner)
      assertEquals(attr, owner, Files.getAttribute(path, attr))
      assertThrows(
        attr,
        classOf[NullPointerException],
        Files.setAttribute(path, attr, null)
      )
    }
  }

  @Test def settingOwnerOfDanglingLink(): Unit = {
    assumeFalse("Links require privileges", isWindows)
    withTemporaryDirectory { dir =>
      val base = dir.toPath()
      val link =
        Files.createSymbolicLink(base.resolve("link"), base.resolve("no"))
      val owner = Files.getOwner(base)
      for (attr <- Seq("owner:owner", "posix:owner")) {
        Files.setAttribute(link, attr, owner, LinkOption.NOFOLLOW_LINKS)
        assertThrows(
          attr,
          classOf[NoSuchFileException],
          Files.setAttribute(link, attr, owner)
        )
      }
    }
  }

  @Test def posixView(): Unit = {
    assumeFalse("POSIX attributes", isWindows)
    withTemporaryFile { file =>
      val path = file.toPath()
      checkNames(path, "posix:*", basic ++ Seq("owner", "group", "permissions"))
      checkNotRecognized(path, "posix:bogus")
      checkNotRecognized(path, "posix:")
      assertEquals(
        Files.getOwner(path),
        Files.getAttribute(path, "posix:owner")
      )
    }
  }
}
