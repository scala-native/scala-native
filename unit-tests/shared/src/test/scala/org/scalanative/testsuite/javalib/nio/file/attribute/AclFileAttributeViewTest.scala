package org.scalanative.testsuite.javalib.nio.file.attribute

import java.nio.file._
import java.nio.file.attribute._
import java.{util => ju}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{Before, Test}

import org.scalanative.testsuite.javalib.io.IoTestHelpers
import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform

import scala.scalanative.junit.utils.CollectionConverters._

class AclFileAttributeViewTest {

  @Before def onlyWindows(): Unit =
    assumeTrue("ACL views are tested only on Windows", Platform.isWindows)

  private def lookupService =
    FileSystems.getDefault().getUserPrincipalLookupService()

  private def withTempFile[T](fn: Path => T): T = {
    val file = Files.createTempFile("acl-view", ".txt")
    try {
      Files.write(file, "content".getBytes())
      fn(file)
    } finally Files.deleteIfExists(file)
  }

  private def aclView(path: Path, options: LinkOption*) =
    Files.getFileAttributeView(path, classOf[AclFileAttributeView], options: _*)

  private def entries(path: Path): Seq[AclEntry] =
    aclView(path).getAcl().toScalaSeq

  @Test def getAclContainsOwnerWithReadData(): Unit = withTempFile { file =>
    val owner = Files.getOwner(file)
    assertTrue(
      entries(file).exists { e =>
        e.principal() == owner &&
        e.`type`() == AclEntryType.ALLOW &&
        e.permissions().contains(AclEntryPermission.READ_DATA)
      }
    )
  }

  // Elevated processes create files owned by BUILTIN\Administrators, a group.
  private def currentUser =
    lookupService.lookupPrincipalByName(System.getProperty("user.name"))

  @Test def accountNamesIncludeDomain(): Unit = withTempFile { file =>
    val owner = Files.getOwner(file)
    assertTrue(owner.getName(), owner.getName().contains("\\"))
    val user = currentUser
    assertTrue(user.getName(), user.getName().contains("\\"))
    assertFalse(user.isInstanceOf[GroupPrincipal])
  }

  @Test def groupsAreGroupPrincipals(): Unit = withTempFile { file =>
    val groups = entries(file).map(_.principal()).collect {
      case g: GroupPrincipal => g
    }
    assertTrue("expected a group in the ACL", groups.nonEmpty)
    val group = groups.head
    assertEquals(
      group,
      lookupService.lookupPrincipalByGroupName(group.getName())
    )
    assertEquals(group, lookupService.lookupPrincipalByName(group.getName()))
    assertThrows(
      classOf[UserPrincipalNotFoundException],
      lookupService.lookupPrincipalByGroupName(currentUser.getName())
    )
  }

  @Test def lookupPrincipalByName(): Unit = withTempFile { file =>
    val owner = Files.getOwner(file)
    val found = lookupService.lookupPrincipalByName(owner.getName())
    assertEquals(owner, found)
    assertEquals(owner.hashCode(), found.hashCode())
    assertEquals(owner.getName(), found.getName())

    val shortName = owner.getName().substring(owner.getName().indexOf('\\') + 1)
    assertEquals(owner, lookupService.lookupPrincipalByName(shortName))

    val missing = "no-such-user-" + System.nanoTime()
    val ex = assertThrows(
      classOf[UserPrincipalNotFoundException],
      lookupService.lookupPrincipalByName(missing)
    )
    assertEquals(missing, ex.getName())
  }

  @Test def setAclDenyReadRoundTrip(): Unit = withTempFile { file =>
    val view = aclView(file)
    val original = view.getAcl()
    val deny = AclEntry
      .newBuilder()
      .setType(AclEntryType.DENY)
      .setPrincipal(Files.getOwner(file))
      .setPermissions(AclEntryPermission.READ_DATA)
      .build()
    val denied = new ju.ArrayList[AclEntry]()
    denied.add(deny)
    denied.addAll(original)

    view.setAcl(denied)
    try {
      assertEquals(deny, view.getAcl().get(0))
      assertThrows(classOf[AccessDeniedException], Files.readAllBytes(file))
    } finally view.setAcl(original)

    assertEquals("content", new String(Files.readAllBytes(file)))
    assertEquals(original.size(), view.getAcl().size())
  }

  @Test def setAclIgnoresAuditAndAlarmEntries(): Unit = withTempFile { file =>
    val view = aclView(file)
    val original = view.getAcl()
    def entry(tpe: AclEntryType) = AclEntry
      .newBuilder()
      .setType(tpe)
      .setPrincipal(currentUser)
      .setPermissions(
        AclEntryPermission.READ_DATA,
        AclEntryPermission.READ_ACL,
        AclEntryPermission.WRITE_ACL
      )
      .build()
    val allow = entry(AclEntryType.ALLOW)
    val acl = new ju.ArrayList[AclEntry]()
    acl.add(entry(AclEntryType.AUDIT))
    acl.add(allow)
    acl.add(entry(AclEntryType.ALARM))

    view.setAcl(acl)
    try assertEquals(ju.Collections.singletonList(allow), view.getAcl())
    finally view.setAcl(original)
  }

  private def allow(permissions: AclEntryPermission*): ju.List[AclEntry] =
    ju.Collections.singletonList(
      AclEntry
        .newBuilder()
        .setType(AclEntryType.ALLOW)
        .setPrincipal(currentUser)
        .setPermissions(permissions: _*)
        .build()
    )

  private val everything = AclEntryPermission.values().toSeq

  // A file and a free path for a link to it, in separate directories
  private def withTempTree(fn: (Path, Path) => Unit): Unit =
    IoTestHelpers.withTemporaryDirectory { root =>
      val fileDir = Files.createDirectory(root.toPath().resolve("files"))
      val linkDir = Files.createDirectory(root.toPath().resolve("links"))
      val file = Files.createFile(fileDir.resolve("file"))
      val link = linkDir.resolve("link")
      try fn(file, link)
      finally {
        Seq(fileDir, linkDir, file).foreach(
          aclView(_, LinkOption.NOFOLLOW_LINKS).setAcl(allow(everything: _*))
        )
        Files.deleteIfExists(link)
      }
    }

  // Without listing, attributes of the children need their own permission
  private def denyListing(dir: Path): Unit =
    aclView(dir).setAcl(
      allow(everything.filter(_ != AclEntryPermission.LIST_DIRECTORY): _*)
    )

  @Test def noFollowLinksNeedsOnlyAclPermissions(): Unit = withTempTree {
    (file, _) =>
      val view = aclView(file, LinkOption.NOFOLLOW_LINKS)
      val owner = Files.getOwner(file)
      val acl = allow(AclEntryPermission.READ_ACL)

      def check(): Unit = {
        view.setAcl(acl)
        assertEquals(acl, view.getAcl())
        assertEquals(owner, view.getOwner())
      }

      check()
      assertEquals(acl, aclView(file).getAcl())
      denyListing(file.getParent())
      check()
      view.setAcl(
        allow(AclEntryPermission.READ_ACL, AclEntryPermission.WRITE_OWNER)
      )
      view.setOwner(currentUser)
  }

  @Test def followLinksNeedsReadAttributes(): Unit = withTempTree { (file, _) =>
    denyListing(file.getParent())
    val view = aclView(file)
    val acl = allow(AclEntryPermission.READ_ACL)
    aclView(file, LinkOption.NOFOLLOW_LINKS).setAcl(acl)

    assertThrows(classOf[AccessDeniedException], view.getAcl())
    assertThrows(classOf[AccessDeniedException], view.setAcl(acl))
    assertThrows(classOf[AccessDeniedException], view.getOwner())
  }

  private def withTempLink(fn: (Path, Path) => Unit): Unit = {
    assumeTrue(
      "Symbolic link creation requires admin privileges or Developer Mode",
      Platform.canCreateSymbolicLinks
    )
    withTempTree { (file, link) =>
      Files.createSymbolicLink(link, file)
      fn(file, link)
    }
  }

  @Test def symbolicLinkToRestrictedFile(): Unit = withTempLink {
    (file, link) =>
      val view = aclView(link)
      val targetView = aclView(file, LinkOption.NOFOLLOW_LINKS)

      val denied = allow(AclEntryPermission.READ_ACL)
      targetView.setAcl(denied)
      for (hidden <- Seq(false, true)) {
        if (hidden) denyListing(file.getParent())
        val ex = assertThrows(classOf[AccessDeniedException], view.getAcl())
        assertEquals(link.toString(), ex.getFile())
        assertThrows(classOf[AccessDeniedException], view.setAcl(denied))
        assertThrows(classOf[AccessDeniedException], Files.getOwner(link))
        assertNotEquals(
          denied,
          aclView(link, LinkOption.NOFOLLOW_LINKS).getAcl()
        )
      }

      val readable = allow(
        AclEntryPermission.READ_ACL,
        AclEntryPermission.READ_ATTRIBUTES,
        AclEntryPermission.SYNCHRONIZE
      )
      targetView.setAcl(readable)
      assertEquals(readable, view.getAcl())
  }

  @Test def followsSymbolicLinkInUnlistableDirectory(): Unit = withTempLink {
    (file, link) =>
      aclView(link, LinkOption.NOFOLLOW_LINKS).setAcl(allow(everything: _*))
      val acl = allow(everything.filter(_ != AclEntryPermission.EXECUTE): _*)
      aclView(file).setAcl(acl)
      denyListing(link.getParent())
      assertEquals(acl, aclView(link).getAcl())
  }

  @Test def setAclRejectsForeignPrincipal(): Unit = withTempFile { file =>
    val foreign = new UserPrincipal { def getName(): String = "foreign" }
    val entry = AclEntry
      .newBuilder()
      .setType(AclEntryType.ALLOW)
      .setPrincipal(foreign)
      .build()
    assertThrows(
      classOf[ProviderMismatchException],
      aclView(file).setAcl(ju.Collections.singletonList(entry))
    )
  }

  @Test def setOwnerWithoutPrivilegeFails(): Unit = withTempFile { file =>
    val owner = Files.getOwner(file)
    val group = entries(file).map(_.principal()).collectFirst {
      case g: GroupPrincipal => g
    }
    assumeTrue(group.isDefined)
    try Files.setOwner(file, group.get)
    catch { case _: FileSystemException => () }
    Files.setOwner(file, owner)
    assertEquals(owner, Files.getOwner(file))
  }

  @Test def attributeNames(): Unit = withTempFile { file =>
    val owner = Files.getOwner(file)
    val acl = aclView(file).getAcl()

    val all = Files.readAttributes(file, "acl:*")
    assertEquals(Set("acl", "owner").toJavaSet, all.keySet())
    assertEquals(acl, all.get("acl"))
    assertEquals(owner, all.get("owner"))
    assertEquals(
      Set("acl", "owner").toJavaSet,
      Files.readAttributes(file, "acl:acl,owner").keySet()
    )
    assertEquals(
      Set("owner").toJavaSet,
      Files.readAttributes(file, "owner:*").keySet()
    )

    assertEquals(owner, Files.getAttribute(file, "acl:owner"))
    assertEquals(owner, Files.getAttribute(file, "owner:owner"))
    assertEquals(acl, Files.getAttribute(file, "acl:acl"))
    assertThrows(
      classOf[IllegalArgumentException],
      Files.getAttribute(file, "acl:foo")
    )
    assertThrows(
      classOf[IllegalArgumentException],
      Files.getAttribute(file, "owner:acl")
    )
    for (attr <- Seq("acl:acl", "acl:owner", "owner:owner"))
      assertThrows(
        classOf[ClassCastException],
        Files.setAttribute(file, attr, "a string")
      )
    assertThrows(
      classOf[IllegalArgumentException],
      Files.setAttribute(file, "acl:foo", "a string")
    )

    Files.setAttribute(file, "acl:acl", acl)
    Files.setAttribute(file, "owner:owner", owner)
    assertEquals(acl, aclView(file).getAcl())
  }

  @Test def ownerViewName(): Unit = withTempFile { file =>
    assertEquals("acl", aclView(file).name())
    assertEquals(
      "owner",
      Files.getFileAttributeView(file, classOf[FileOwnerAttributeView]).name()
    )
  }

  @Test def getOwnerNoFollowLinksReadsLink(): Unit = {
    assumeTrue(
      "Symbolic link creation requires admin privileges or Developer Mode",
      Platform.canCreateSymbolicLinks
    )
    val dir = Files.createTempDirectory("acl-link")
    val link = dir.resolve("dangling")
    try {
      Files.createSymbolicLink(link, dir.resolve("missing"))
      assertThrows(classOf[NoSuchFileException], Files.getOwner(link))
      val owner = Files.getOwner(link, LinkOption.NOFOLLOW_LINKS)
      assertEquals(Files.getOwner(dir), owner)
      assertFalse(
        aclView(link, LinkOption.NOFOLLOW_LINKS).getAcl().isEmpty()
      )
    } finally {
      Files.deleteIfExists(link)
      Files.delete(dir)
    }
  }

  @Test def getOwnerNoFollowLinksReadsJunction(): Unit = {
    val dir = Files.createTempDirectory("acl-junction")
    val junction = dir.resolve("junction")
    try {
      IoTestHelpers.createJunction(junction, dir.resolve("missing"))
      assertEquals(
        Files.getOwner(dir),
        Files.getOwner(junction, LinkOption.NOFOLLOW_LINKS)
      )
      // Like the JDK, junctions are not followed.
      assertEquals(Files.getOwner(dir), Files.getOwner(junction))
      assertFalse(aclView(junction).getAcl().isEmpty())
      assertFalse(
        aclView(junction, LinkOption.NOFOLLOW_LINKS).getAcl().isEmpty()
      )
    } finally {
      Files.deleteIfExists(junction)
      Files.delete(dir)
    }
  }
}
