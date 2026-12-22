package org.scalanative.testsuite.javalib.io

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.{AclFileAttributeView, DosFileAttributeView}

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

  @Test def pathWithNulCharacter(): Unit =
    withFile(directory = false) { file =>
      val invalid = new File(file.getPath() + "\u0000")
      assertFalse(invalid.setReadOnly())
      for {
        enable <- booleans
        ownerOnly <- booleans
      } {
        assertFalse(invalid.setWritable(enable, ownerOnly))
        assertFalse(invalid.setReadable(enable, ownerOnly))
        assertFalse(invalid.setExecutable(enable, ownerOnly))
      }
      check(file, readOnly = false, canWrite = true)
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
