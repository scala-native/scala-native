package org.scalanative.testsuite.javalib.nio.file.attribute

import java.nio.ByteBuffer
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file._
import java.nio.file.attribute._

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{Before, Test}

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform

class RestrictedFilesTest {
  import RestrictedFiles._

  @Before def onlyWindows(): Unit =
    assumeTrue("Restricts access using Windows ACLs", Platform.isWindows)

  private def restrict(file: Path, permissions: AclEntryPermission*): Unit =
    aclView(file, NOFOLLOW_LINKS).setAcl(allow(permissions: _*))

  private def userView(path: Path, options: LinkOption*) =
    Files.getFileAttributeView(
      path,
      classOf[UserDefinedFileAttributeView],
      options: _*
    )

  private def assertDenied(file: Path)(code: => Any): Unit = {
    val e = assertThrows(classOf[AccessDeniedException], code)
    assertEquals(file.toString(), e.getFile())
  }

  @Test def toRealPathNeedsListableDirectories(): Unit = withTempTree {
    (file, _) =>
      val dir = file.getParent()
      val real = file.toRealPath()
      restrict(file)
      assertEquals(real, file.toRealPath())
      assertEquals(real, file.toRealPath(NOFOLLOW_LINKS))

      denyListing(dir)
      restrict(file, everything: _*)
      for (path <- Seq(file, dir.resolve("missing"), file.resolve("child"))) {
        assertDenied(path)(path.toRealPath())
        assertDenied(path)(path.toRealPath(NOFOLLOW_LINKS))
      }
  }

  @Test def toRealPathOfLinkToRestrictedFile(): Unit = withTempLink {
    (file, link) =>
      val real = file.toRealPath()
      denyListing(file.getParent())
      restrict(file, everything: _*)
      assertEquals(real, link.toRealPath())
      restrict(file)
      assertDenied(link)(link.toRealPath())
      assertEquals(
        link.getParent().toRealPath().resolve("link"),
        link.toRealPath(NOFOLLOW_LINKS)
      )
  }

  @Test def fileStoreNeedsOnlyFileAttributes(): Unit = withTempTree {
    (file, _) =>
      val store = Files.getFileStore(file)
      denyListing(file.getParent())
      restrict(file, AclEntryPermission.READ_ATTRIBUTES)
      assertEquals(store, Files.getFileStore(file))
      restrict(file)
      assertDenied(file)(Files.getFileStore(file))
  }

  @Test def accessThroughLinkInUnlistableDirectory(): Unit = withTempLink {
    (file, link) =>
      restrict(link, everything: _*)
      denyListing(link.getParent())
      def check(writable: Boolean, executable: Boolean): Unit = {
        assertEquals("writable", writable, Files.isWritable(link))
        assertEquals("executable", executable, Files.isExecutable(link))
      }
      check(writable = true, executable = true)
      restrict(file, everything.filter(_ != AclEntryPermission.EXECUTE): _*)
      check(writable = true, executable = false)
      restrict(file, everything.filter(_ != AclEntryPermission.WRITE_DATA): _*)
      check(writable = false, executable = true)
  }

  @Test def deleteAttributeThroughLinkInUnlistableDirectory(): Unit =
    withTempLink { (file, link) =>
      restrict(link, everything: _*)
      for (view <- Seq(userView(file), userView(link, NOFOLLOW_LINKS)))
        view.write("name", ByteBuffer.wrap(Array[Byte](1)))
      denyListing(link.getParent())
      userView(link).delete("name")
      assertTrue(userView(file).list().isEmpty())
      assertEquals(1, userView(link, NOFOLLOW_LINKS).size("name"))
    }
}
