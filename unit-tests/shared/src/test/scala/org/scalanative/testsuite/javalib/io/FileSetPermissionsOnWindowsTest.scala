package org.scalanative.testsuite.javalib.io

import java.io.File
import java.nio.file._
import java.nio.file.attribute._
import java.util.{ArrayList, EnumSet}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{Before, Test}

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform.isWindows

import scala.scalanative.junit.utils.AssumesHelper.assumeSupportsSubprocesses

import IoTestHelpers.{assumeSymbolicLinks, withTemporaryDirectory}

/* On Windows the setters only switch the DOS read-only attribute of regular
 * files, they never change the ACL.
 */
class FileSetPermissionsOnWindowsTest {
  private type Setter = (File, Boolean, Boolean) => Boolean

  private val setReadable: Setter = _.setReadable(_, _)
  private val setExecutable: Setter = _.setExecutable(_, _)
  private val booleans = Seq(true, false)

  @Before def windowsOnly(): Unit =
    assumeTrue("Windows file attributes", isWindows)

  private def dosView(file: File): DosFileAttributeView =
    Files.getFileAttributeView(file.toPath(), classOf[DosFileAttributeView])

  private def aclView(path: Path): AclFileAttributeView =
    Files.getFileAttributeView(path, classOf[AclFileAttributeView])

  private def acl(file: File) = aclView(file.toPath()).getAcl()

  private def withFile(directory: Boolean)(fn: File => Unit): Unit = {
    val path =
      if (directory) Files.createTempDirectory("FileSetPermissions")
      else Files.createTempFile("FileSetPermissions", ".tmp")
    val file = path.toFile()
    try {
      val before = acl(file)
      fn(file)
      assertEquals("ACL", before, acl(file))
    } finally {
      dosView(file).setReadOnly(false)
      Files.delete(path)
    }
  }

  private def check(file: File, readOnly: Boolean, canWrite: Boolean): Unit = {
    assertEquals(
      "read-only",
      readOnly,
      dosView(file).readAttributes().isReadOnly()
    )
    assertTrue("canRead", file.canRead())
    assertEquals("canWrite", canWrite, file.canWrite())
    assertTrue("canExecute", file.canExecute())
  }

  @Test def setWritableSwitchesReadOnlyAttributeOfFile(): Unit =
    withFile(directory = false) { file =>
      for {
        ownerOnly <- booleans
        writable <- Seq(false, false, true, true)
      } {
        assertTrue(file.setWritable(writable, ownerOnly))
        check(file, readOnly = !writable, canWrite = writable)
      }
      assertTrue(file.setWritable(false))
      check(file, readOnly = true, canWrite = false)
      assertTrue(file.setWritable(true))
      check(file, readOnly = false, canWrite = true)
    }

  @Test def setReadOnlySetsReadOnlyAttributeOfFile(): Unit =
    withFile(directory = false) { file =>
      for (_ <- 1 to 2) {
        assertTrue(file.setReadOnly())
        check(file, readOnly = true, canWrite = false)
      }
    }

  @Test def otherAttributesArePreserved(): Unit =
    for {
      hidden <- booleans
      archive <- booleans
    } withFile(directory = false) { file =>
      val view = dosView(file)
      view.setHidden(hidden)
      view.setArchive(archive)
      val time = 1000000000000L
      assertTrue(file.setLastModified(time))
      for (readOnly <- booleans) {
        assertTrue(file.setWritable(!readOnly))
        check(file, readOnly, canWrite = !readOnly)
        val attributes = dosView(file).readAttributes()
        assertEquals("hidden", hidden, attributes.isHidden())
        assertEquals("archive", archive, attributes.isArchive())
        assertEquals("lastModified", time, file.lastModified())
      }
    }

  @Test def setReadableAndSetExecutableChangeNothing(): Unit =
    for {
      directory <- booleans
      readOnly <- booleans
    } withFile(directory) { file =>
      dosView(file).setReadOnly(readOnly)
      for {
        setter <- Seq(setReadable, setExecutable)
        enable <- booleans
        ownerOnly <- booleans
      } {
        assertEquals(enable, setter(file, enable, ownerOnly))
        check(file, readOnly, canWrite = directory || !readOnly)
      }
    }

  @Test def directoryCannotBeMadeReadOnlyOrWritable(): Unit =
    for (readOnly <- booleans) withFile(directory = true) { dir =>
      dosView(dir).setReadOnly(readOnly)
      assertFalse(dir.setReadOnly())
      for {
        writable <- booleans
        ownerOnly <- booleans
      } assertFalse(dir.setWritable(writable, ownerOnly))
      check(dir, readOnly, canWrite = true)
    }

  private def icacls(path: Path, args: String*): Unit = {
    val process =
      new ProcessBuilder(("icacls" +: path.toString +: args): _*)
        .redirectErrorStream(true)
        .start()
    val in = process.getInputStream()
    while (in.read() != -1) ()
    assumeTrue("icacls failed", process.waitFor() == 0)
  }

  private def canList(path: Path): Boolean =
    try { Files.list(path).close(); true }
    catch { case _: AccessDeniedException => false }

  private def withDenied(
      path: Path
  )(permission: AclEntryPermission)(check: => Unit): Unit = {
    val view = aclView(path)
    val original = view.getAcl()
    val denied = new ArrayList[AclEntry](original)
    denied.add(
      0,
      AclEntry
        .newBuilder()
        .setType(AclEntryType.DENY)
        .setPrincipal(view.getOwner())
        .setPermissions(EnumSet.of(permission))
        .build()
    )
    view.setAcl(denied)
    try check
    finally view.setAcl(original)
  }

  private def checkAccess(
      path: Path,
      readable: Boolean = true,
      writable: Boolean = true,
      executable: Boolean = true
  ): Unit = {
    assertEquals("isReadable", readable, Files.isReadable(path))
    assertEquals("isWritable", writable, Files.isWritable(path))
    assertEquals("isExecutable", executable, Files.isExecutable(path))
    val provider = path.getFileSystem().provider()
    provider.checkAccess(path)
    for ((mode, granted) <- Seq(
          AccessMode.READ -> readable,
          AccessMode.WRITE -> writable,
          AccessMode.EXECUTE -> executable
        ))
      if (granted) provider.checkAccess(path, mode)
      else
        assertThrows(
          mode.toString,
          classOf[AccessDeniedException],
          provider.checkAccess(path, mode)
        )
  }

  @Test def onlyFilesRespectsAcl(): Unit =
    for (directory <- booleans) withFile(directory) { file =>
      import AclEntryPermission._
      val path = file.toPath()
      val permissions = Seq(
        READ_DATA,
        WRITE_DATA,
        EXECUTE,
        APPEND_DATA,
        READ_ATTRIBUTES,
        WRITE_ATTRIBUTES,
        WRITE_NAMED_ATTRS,
        DELETE,
        WRITE_ACL
      )
      for (denied <- permissions)
        withDenied(path)(denied) {
          assertTrue(file.canRead())
          assertTrue(file.canWrite())
          assertTrue(file.canExecute())
          checkAccess(
            path,
            // The backup privilege allows to list any directory
            readable = denied != READ_DATA || (directory && canList(path)),
            writable = denied != WRITE_DATA,
            executable = denied != EXECUTE
          )
        }
    }

  @Test def attributesHiddenByTheParent(): Unit =
    withTemporaryDirectory { dir =>
      import AclEntryPermission._
      val parent = dir.toPath()
      val file = Files.createFile(parent.resolve("file"))
      val directory = Files.createDirectory(parent.resolve("directory"))
      for (path <- Seq(file, directory))
        withDenied(path)(READ_ATTRIBUTES) {
          assertTrue(Files.isReadable(path))
          // The right to list the parent implies READ_ATTRIBUTES
          withDenied(parent)(READ_DATA) {
            if (path == file) assertFalse("isReadable", Files.isReadable(path))
            // An enabled backup privilege still allows to read the attributes
            val exists = Files.exists(path)
            assertEquals("exists", canList(parent), exists)
            assertEquals("isWritable", exists, Files.isWritable(path))
            assertEquals("isExecutable", exists, Files.isExecutable(path))
            assertEquals("canRead", exists, path.toFile().canRead())
          }
        }
    }

  @Test def unreadableAclGrantsNothing(): Unit = {
    assumeSupportsSubprocesses()
    withTemporaryDirectory { dir =>
      val file = Files.createFile(dir.toPath().resolve("file"))
      val directory = Files.createDirectory(dir.toPath().resolve("directory"))
      for (path <- Seq(file, directory)) {
        // Only an entry for OWNER RIGHTS takes READ_CONTROL from the owner
        val rights = "*S-1-3-4:(RD,WD,AD,REA,WEA,X,RA,WA,WDAC,DE,S)"
        icacls(path, "/reset")
        icacls(path, "/inheritance:r", "/grant", rights)
        assertThrows(classOf[AccessDeniedException], acl(path.toFile()))
        val isDirectory = path == directory
        checkAccess(
          path,
          readable = isDirectory,
          writable = false,
          executable = false
        )
        assertTrue(path.toFile().canRead())
        assertTrue(path.toFile().canWrite())
        assertTrue(path.toFile().canExecute())
        assertEquals(isDirectory, path.toFile().list() != null)
      }
    }
  }

  @Test def symbolicLinkStandsForItsTarget(): Unit = {
    assumeSymbolicLinks()
    assumeSupportsSubprocesses()
    withTemporaryDirectory { dir =>
      import AclEntryPermission._
      val base = dir.toPath()
      val file = Files.createFile(base.resolve("file"))
      val directory = Files.createDirectory(base.resolve("directory"))
      val fileLink = Files.createSymbolicLink(base.resolve("link"), file)
      val links = Seq(
        fileLink -> file,
        Files.createSymbolicLink(base.resolve("link2"), fileLink) -> file,
        Files.createSymbolicLink(base.resolve("dirLink"), directory) ->
          directory
      )
      for {
        (link, target) <- links
        denied <- Seq(WRITE_DATA, EXECUTE)
      } {
        withDenied(target)(denied) {
          checkAccess(
            link,
            writable = denied != WRITE_DATA,
            executable = denied != EXECUTE
          )
        }
      }
      for ((link, _) <- links) {
        icacls(link, "/L", "/deny", "*S-1-1-0:(RD,WD,X)")
        checkAccess(link)
        icacls(link, "/L", "/reset")
      }
      withDenied(file)(READ_DATA) {
        checkAccess(fileLink, readable = false)
      }
      dosView(file.toFile()).setReadOnly(true)
      checkAccess(fileLink, writable = false)
      dosView(file.toFile()).setReadOnly(false)

      val dangling =
        Files.createSymbolicLink(base.resolve("dangling"), base.resolve("no"))
      assertFalse(Files.isReadable(dangling))
      assertFalse(Files.isWritable(dangling))
      assertFalse(Files.isExecutable(dangling))
    }
  }

  @Test def missingFile(): Unit = withFile(directory = true) { dir =>
    val missing = new File(dir, "missing")
    assertFalse(missing.setReadOnly())
    for {
      enable <- booleans
      ownerOnly <- booleans
    } {
      assertFalse(missing.setWritable(enable, ownerOnly))
      assertEquals(enable, setReadable(missing, enable, ownerOnly))
      assertEquals(enable, setExecutable(missing, enable, ownerOnly))
    }
    assertFalse(missing.canRead())
    assertFalse(missing.canWrite())
    assertFalse(missing.canExecute())
    assertFalse(missing.exists())
  }
}
