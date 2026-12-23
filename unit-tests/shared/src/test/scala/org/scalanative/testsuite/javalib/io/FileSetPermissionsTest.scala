package org.scalanative.testsuite.javalib.io

import java.io.{File, IOException}
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform.isWindows

import IoTestHelpers.{withTemporaryDirectory, withTemporaryFile}

class FileSetPermissionsTest {
  private val booleans = Seq(true, false)

  private def permissions(file: File): String =
    PosixFilePermissions.toString(Files.getPosixFilePermissions(file.toPath()))

  private def setPermissions(file: File, value: String): Unit =
    Files.setPosixFilePermissions(
      file.toPath(),
      PosixFilePermissions.fromString(value)
    )

  private def checkUnixPermissions(file: File): Unit = {
    val setters = Seq[(Char, (Boolean, Boolean) => Boolean)](
      'r' -> (file.setReadable(_, _)),
      'w' -> (file.setWritable(_, _)),
      'x' -> (file.setExecutable(_, _))
    )
    for {
      initial <- Seq("rw-r--r--", "---------", "rwxrwxrwx")
      (kind, setter) <- setters
      enable <- booleans
      ownerOnly <- booleans
    } {
      setPermissions(file, initial)
      assertTrue(setter(enable, ownerOnly))
      val expected = initial.zipWithIndex.map {
        case (_, i) if "rwx".charAt(i % 3) == kind && (!ownerOnly || i < 3) =>
          if (enable) kind else '-'
        case (c, _) => c
      }.mkString
      assertEquals(
        s"$initial $kind $enable $ownerOnly",
        expected,
        permissions(file)
      )
    }
    setPermissions(file, "rwxrwxrwx")
    assertTrue(file.setReadOnly())
    assertEquals("r-xr-xr-x", permissions(file))
    setPermissions(file, "rwx------")
  }

  @Test def unixPermissions(): Unit = {
    assumeFalse("POSIX permissions", isWindows)
    withTemporaryFile(checkUnixPermissions(_))
    withTemporaryDirectory(checkUnixPermissions(_))
  }

  @Test def missingFileOnUnix(): Unit = {
    assumeFalse("Windows ignores some of the setters", isWindows)
    withTemporaryDirectory { dir =>
      checkRejected(new File(dir, "missing"))
    }
  }

  @Test def pathWithNulCharacter(): Unit = withTemporaryDirectory { dir =>
    val file = new File(dir, "file")
    assertTrue(file.createNewFile())
    val directory = new File(dir, "directory")
    assertTrue(directory.mkdir())
    for (existing <- Seq(file, directory)) {
      val invalid = new File(existing.getPath() + "\u0000")
      checkRejected(invalid)
      assertFalse(invalid.isFile())
      assertFalse(invalid.isDirectory())
      assertFalse(invalid.isHidden())
      assertEquals(0L, invalid.length())
      assertEquals(0L, invalid.lastModified())
      assertFalse(invalid.setLastModified(1000L))
      assertFalse(invalid.renameTo(new File(dir, "renamed")))
      assertNull(invalid.list())
      assertTrue(existing.canRead())
      assertTrue(existing.canWrite())
    }
    val missing = new File(dir, "missing\u0000")
    assertFalse(missing.mkdir())
    assertFalse(missing.mkdirs())
    assertFalse(new File(new File(dir, "parent"), "missing\u0000").mkdirs())
    assertFalse(file.renameTo(missing))
    assertThrows(classOf[IOException], missing.createNewFile())
    assertEquals(Set("file", "directory"), dir.list().toSet)
  }

  private def checkRejected(file: File): Unit = {
    assertFalse(file.setReadOnly())
    for {
      enable <- booleans
      ownerOnly <- booleans
    } {
      assertFalse(file.setWritable(enable, ownerOnly))
      assertFalse(file.setReadable(enable, ownerOnly))
      assertFalse(file.setExecutable(enable, ownerOnly))
    }
    assertFalse(file.canRead())
    assertFalse(file.canWrite())
    assertFalse(file.canExecute())
    assertFalse(file.exists())
    assertFalse(file.delete())
  }
}
