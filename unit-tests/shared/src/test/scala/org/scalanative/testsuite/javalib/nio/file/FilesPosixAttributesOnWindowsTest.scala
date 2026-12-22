package org.scalanative.testsuite.javalib.nio.file

import java.nio.channels.FileChannel
import java.nio.file._
import java.nio.file.attribute._
import java.util.{Arrays, HashSet}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{Before, Test}

import org.scalanative.testsuite.javalib.io.IoTestHelpers.withTemporaryDirectory
import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform.isWindows

class FilesPosixAttributesOnWindowsTest {
  private val perms = PosixFilePermissions.fromString("rw-r--r--")
  private val attr = PosixFilePermissions.asFileAttribute(perms)

  @Before def windowsOnly(): Unit =
    assumeTrue("POSIX attributes are supported", isWindows)

  private def unsupported(name: String)(op: => Any): Unit =
    assertThrows(name, classOf[UnsupportedOperationException], op)

  @Test def accessingPosixAttributes(): Unit = withTemporaryDirectory { file =>
    val dir = file.toPath()
    for (path <- Seq(dir, dir.resolve("missing"))) {
      assertNull(
        Files.getFileAttributeView(path, classOf[PosixFileAttributeView])
      )
      unsupported("setPosixFilePermissions")(
        Files.setPosixFilePermissions(path, perms)
      )
      unsupported("getPosixFilePermissions")(
        Files.getPosixFilePermissions(path)
      )
      unsupported("readAttributes")(
        Files.readAttributes(path, classOf[PosixFileAttributes])
      )
      for (name <- Seq("*", "permissions", "permissions,owner", "size"))
        unsupported(s"read $name")(Files.readAttributes(path, s"posix:$name"))
      for (name <- Seq("permissions", "owner", "group")) {
        unsupported(s"get $name")(Files.getAttribute(path, s"posix:$name"))
        unsupported(s"set $name")(
          Files.setAttribute(path, s"posix:$name", perms)
        )
      }
    }
  }

  @Test def creatingWithPosixAttributes(): Unit = withTemporaryDirectory {
    file =>
      val dir = file.toPath()
      val path = dir.resolve("new")
      val options = new HashSet[OpenOption](
        Arrays.asList(StandardOpenOption.CREATE, StandardOpenOption.WRITE)
      )
      unsupported("createFile")(Files.createFile(path, attr))
      unsupported("createDirectory")(Files.createDirectory(path, attr))
      unsupported("createDirectories")(
        Files.createDirectories(path.resolve("child"), attr)
      )
      unsupported("createDirectories existing")(
        Files.createDirectories(dir, attr)
      )
      unsupported("createTempFile")(Files.createTempFile(dir, "p", ".s", attr))
      unsupported("createTempDirectory")(
        Files.createTempDirectory(dir, "p", attr)
      )
      unsupported("createSymbolicLink")(
        Files.createSymbolicLink(path, dir, attr)
      )
      unsupported("newByteChannel")(Files.newByteChannel(path, options, attr))
      unsupported("FileChannel.open")(FileChannel.open(path, options, attr))
      assertEquals(0, file.list().length)
  }
}
