package org.scalanative.testsuite.javalib.nio.file.attribute

import java.nio.file._
import java.nio.file.attribute._
import java.{util => ju}

import org.junit.Assume._

import org.scalanative.testsuite.javalib.io.IoTestHelpers
import org.scalanative.testsuite.utils.Platform

/** Windows only. Temporary files with restricted access. */
object RestrictedFiles {
  def lookupService =
    FileSystems.getDefault().getUserPrincipalLookupService()

  def aclView(path: Path, options: LinkOption*) =
    Files.getFileAttributeView(path, classOf[AclFileAttributeView], options: _*)

  // Elevated processes create files owned by BUILTIN\Administrators, a group.
  def currentUser =
    lookupService.lookupPrincipalByName(System.getProperty("user.name"))

  def allow(permissions: AclEntryPermission*): ju.List[AclEntry] =
    ju.Collections.singletonList(
      AclEntry
        .newBuilder()
        .setType(AclEntryType.ALLOW)
        .setPrincipal(currentUser)
        .setPermissions(permissions: _*)
        .build()
    )

  val everything = AclEntryPermission.values().toSeq

  def allExcept(permission: AclEntryPermission): Seq[AclEntryPermission] =
    everything.filter(_ != permission)

  def restrict(file: Path, permissions: AclEntryPermission*): Unit =
    aclView(file, LinkOption.NOFOLLOW_LINKS).setAcl(allow(permissions: _*))

  // A file and a free path for a link to it, in separate directories
  def withTempTree(fn: (Path, Path) => Unit): Unit =
    IoTestHelpers.withTemporaryDirectory { root =>
      val fileDir = Files.createDirectory(root.toPath().resolve("files"))
      val linkDir = Files.createDirectory(root.toPath().resolve("links"))
      val file = Files.createFile(fileDir.resolve("file"))
      val link = linkDir.resolve("link")
      try fn(file, link)
      finally {
        Seq(fileDir, linkDir, file).foreach(restrict(_, everything: _*))
        Files.deleteIfExists(link)
      }
    }

  // Without listing, attributes of the children need their own permission
  def denyListing(dir: Path): Unit =
    restrict(dir, allExcept(AclEntryPermission.LIST_DIRECTORY): _*)

  def withTempLink(fn: (Path, Path) => Unit): Unit = {
    assumeTrue(
      "Symbolic link creation requires admin privileges or Developer Mode",
      Platform.canCreateSymbolicLinks
    )
    withTempTree { (file, link) =>
      Files.createSymbolicLink(link, file)
      fn(file, link)
    }
  }
}
