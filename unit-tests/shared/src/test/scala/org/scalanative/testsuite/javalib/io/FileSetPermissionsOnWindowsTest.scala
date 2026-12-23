package org.scalanative.testsuite.javalib.io

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute._
import java.util.{ArrayList, EnumSet}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{Before, Test}

import org.scalanative.testsuite.utils.Platform.isWindows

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

  private def acl(file: File) =
    Files
      .getFileAttributeView(file.toPath(), classOf[AclFileAttributeView])
      .getAcl()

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

  @Test def onlyFilesRespectsAcl(): Unit =
    for (directory <- booleans) withFile(directory) { file =>
      val path = file.toPath()
      val view =
        Files.getFileAttributeView(path, classOf[AclFileAttributeView])
      val original = view.getAcl()

      def checkDenied(permission: AclEntryPermission): Unit = {
        val denied = new ArrayList[AclEntry](original)
        denied.add(
          0,
          AclEntry
            .newBuilder()
            .setType(AclEntryType.DENY)
            .setPrincipal(Files.getOwner(path))
            .setPermissions(EnumSet.of(permission))
            .build()
        )
        view.setAcl(denied)
        try {
          val name = permission.toString
          assertTrue(name, file.canRead())
          assertTrue(name, file.canWrite())
          assertTrue(name, file.canExecute())
          assertEquals(
            name,
            permission != AclEntryPermission.READ_DATA,
            Files.isReadable(path)
          )
          assertEquals(
            name,
            permission != AclEntryPermission.WRITE_DATA,
            Files.isWritable(path)
          )
          assertEquals(
            name,
            permission != AclEntryPermission.EXECUTE,
            Files.isExecutable(path)
          )
        } finally view.setAcl(original)
      }

      checkDenied(AclEntryPermission.READ_DATA)
      checkDenied(AclEntryPermission.WRITE_DATA)
      checkDenied(AclEntryPermission.EXECUTE)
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
