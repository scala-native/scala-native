package org.scalanative.testsuite.javalib.nio.file

import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.StandardCopyOption._
import java.nio.file.StandardOpenOption.{CREATE, CREATE_NEW, READ, WRITE}
import java.nio.file._
import java.nio.file.attribute._
import java.util.{ArrayList, Collections}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.javalib.io.IoTestHelpers.{
  createJunction, withTemporaryDirectory
}
import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform._

import scala.scalanative.junit.utils.CollectionConverters._

/** Options of `Files.move`, moves which fail to replace their target and
 *  `CREATE_NEW` where something exists.
 */
class FilesMoveReplaceTest {
  private val noFollow = LinkOption.NOFOLLOW_LINKS
  private object Unknown extends CopyOption

  private def withDir(fn: Path => Unit): Unit =
    withTemporaryDirectory(dir => fn(dir.toPath()))

  private def write(path: Path, content: String): Path =
    Files.write(path, content.getBytes())

  private def read(path: Path): String = new String(Files.readAllBytes(path))

  private def names(dir: Path): Set[String] = {
    val entries = Files.list(dir)
    try entries.iterator().toScalaSeq.map(_.getFileName().toString()).toSet
    finally entries.close()
  }

  private def withArchive(dir: Path)(fn: FileSystem => Unit): Unit = {
    val fs = ZipTestArchive.create(dir.resolve("a.zip"))
    try fn(fs)
    finally fs.close()
  }

  @Test def unsupportedOptions(): Unit = withDir { dir =>
    val source = write(dir.resolve("source"), "new")
    val target = dir.resolve("target")
    def refused(from: Path): Unit = {
      def check(expected: Class[_ <: Throwable])(options: CopyOption*): Unit =
        assertThrows(
          options.toString(),
          expected,
          Files.move(from, target, options: _*)
        )
      val unsupported = classOf[UnsupportedOperationException]
      check(unsupported)(COPY_ATTRIBUTES)
      check(unsupported)(REPLACE_EXISTING, COPY_ATTRIBUTES)
      check(unsupported)(ATOMIC_MOVE, COPY_ATTRIBUTES)
      check(unsupported)(COPY_ATTRIBUTES, null)
      check(unsupported)(Unknown)
      check(unsupported)(ATOMIC_MOVE, Unknown)
      val nullOption = classOf[NullPointerException]
      check(nullOption)(null: CopyOption)
      check(nullOption)(null, COPY_ATTRIBUTES)
      check(nullOption)(ATOMIC_MOVE, null)
    }

    refused(source)
    refused(dir.resolve("missing"))
    refused(target)
    assertEquals(Set("source"), names(dir))
    write(target, "old")
    refused(source)
    refused(target) // the same file
    assertEquals("new", read(source))
    assertEquals("old", read(target))

    Files.move(source, target, REPLACE_EXISTING, noFollow)
    assertEquals("new", read(target))
  }

  @Test def copyAttributesBetweenProviders(): Unit = withDir { dir =>
    withArchive(dir) { fs =>
      val local = write(dir.resolve("file"), "new")
      val entry = fs.getPath("/file")
      Files.move(local, entry, COPY_ATTRIBUTES)
      assertFalse(Files.exists(local))
      Files.move(entry, local, COPY_ATTRIBUTES)
      assertFalse(Files.exists(entry))
      assertEquals("new", read(local))
    }
  }

  // The JVM deletes the target first
  @Test def failedMoveKeepsEmptyDirectory(): Unit = withDir { dir =>
    val source = Files.createDirectory(dir.resolve("source"))
    val target = Files.createDirectory(source.resolve("target"))
    // A directory can't be moved into itself
    assertThrows(
      classOf[IOException],
      Files.move(source, target, REPLACE_EXISTING)
    )
    if (!executingInJVM) {
      assertEquals(Set("target"), names(source))
      assertTrue(Files.isDirectory(target))
    }
  }

  @Test def failedMoveKeepsJunction(): Unit = {
    assumeTrue("Junctions exist only on Windows", isWindows)
    withDir { dir =>
      val source = Files.createDirectory(dir.resolve("source"))
      val other = Files.createDirectory(dir.resolve("other"))
      write(other.resolve("child"), "child")
      val junction = source.resolve("junction")
      createJunction(junction, other)
      assertThrows(
        classOf[FileSystemException],
        Files.move(source, junction, REPLACE_EXISTING)
      )
      if (!executingInJVM) {
        assertEquals(Set("junction"), names(source))
        assertEquals("child", read(junction.resolve("child")))

        val file = write(dir.resolve("file"), "new")
        Files.move(file, junction, REPLACE_EXISTING)
        assertEquals("new", read(junction))
        assertEquals(Set("junction"), names(source))
      }
      assertEquals("child", read(other.resolve("child")))
    }
  }

  @Test def readOnlyDirectoryIsNotReplaced(): Unit = {
    assumeTrue("DOS attributes", isWindows)
    withDir { dir =>
      val source = write(dir.resolve("source"), "new")
      val target = Files.createDirectory(dir.resolve("target"))
      Files.setAttribute(target, "dos:readonly", true)
      try {
        assertThrows(
          classOf[AccessDeniedException],
          Files.move(source, target, REPLACE_EXISTING)
        )
        withArchive(dir) { fs =>
          assertThrows(
            classOf[AccessDeniedException],
            Files.move(
              write(fs.getPath("/entry"), "new"),
              target,
              REPLACE_EXISTING
            )
          )
        }
        assertEquals(Set("a.zip", "source", "target"), names(dir))
      } finally Files.setAttribute(target, "dos:readonly", false)
    }
  }

  @Test def replacesTargetOfOtherProvider(): Unit = withDir { dir =>
    withArchive(dir) { fs =>
      val target = dir.resolve("target")
      val file = fs.getPath("/file")
      val directory = fs.getPath("/dir")
      def check(create: => Any): Unit = {
        create
        Files.move(write(file, "new"), target, REPLACE_EXISTING)
        assertEquals("new", read(target))
        assertFalse(Files.exists(file))
        Files.delete(target)

        create
        Files.createDirectory(directory)
        Files.move(directory, target, REPLACE_EXISTING)
        assertTrue(Files.isDirectory(target))
        assertFalse(Files.exists(directory))
        Files.delete(target)
        assertEquals(Set("a.zip"), names(dir))
      }
      check(write(target, "old"))
      check(Files.createDirectory(target))

      Files.createDirectory(target)
      write(target.resolve("child"), "child")
      assertThrows(
        classOf[DirectoryNotEmptyException],
        Files.move(write(file, "new"), target, REPLACE_EXISTING)
      )
      assertEquals("new", read(file))
      assertEquals(Set("a.zip", "target"), names(dir))
      assertEquals("child", read(target.resolve("child")))
    }
  }

  @Test def directoryWhichCanNotBeListed(): Unit = withDir { dir =>
    withArchive(dir) { fs =>
      val target = dir.resolve("target")
      def withUnlisted(fn: => Unit): Unit = {
        def restoring[T](set: T => Any, original: T, denied: T): Unit = {
          set(denied)
          try fn
          finally if (Files.isDirectory(target)) set(original)
        }
        if (isWindows) {
          val view =
            Files.getFileAttributeView(target, classOf[AclFileAttributeView])
          val denied = new ArrayList[AclEntry]()
          denied.add(
            AclEntry
              .newBuilder()
              .setType(AclEntryType.DENY)
              .setPrincipal(Files.getOwner(dir))
              .setPermissions(AclEntryPermission.LIST_DIRECTORY)
              .build()
          )
          denied.addAll(view.getAcl())
          restoring(view.setAcl(_), view.getAcl(), denied)
        } else
          restoring(
            Files.setPosixFilePermissions(target, _),
            Files.getPosixFilePermissions(target),
            PosixFilePermissions.fromString("-wx------")
          )
      }

      Seq(dir.resolve("file"), fs.getPath("/file")).foreach { source =>
        write(source, "new")
        Files.createDirectory(target)
        write(target.resolve("child"), "child")
        withUnlisted {
          val ex = assertThrows(
            classOf[DirectoryNotEmptyException],
            Files.move(source, target, REPLACE_EXISTING)
          )
          assertEquals(target.toString(), ex.getFile())
        }
        assertEquals("new", read(source))
        assertEquals("child", read(target.resolve("child")))
        Files.delete(target.resolve("child"))

        withUnlisted(Files.move(source, target, REPLACE_EXISTING))
        assertEquals("new", read(target))
        assertFalse(Files.exists(source))
        Files.delete(target)
        assertEquals(Set("a.zip"), names(dir))
      }
    }
  }

  @Test def replacesOpenFileFromOtherProvider(): Unit = withDir { dir =>
    withArchive(dir) { fs =>
      val target = write(dir.resolve("target"), "old")
      val open = FileChannel.open(target, READ)
      try
        Files.move(
          write(fs.getPath("/file"), "new"),
          target,
          REPLACE_EXISTING
        )
      finally open.close()
      assertEquals("new", read(target))
      assertEquals(Set("a.zip", "target"), names(dir))
    }
  }

  // The copy next to the target can't be renamed to it
  @Test def failedReplaceFromOtherProviderKeepsTarget(): Unit = {
    assumeTrue("Windows ACLs", isWindows)
    assumeFalse("The JVM writes the target in place", executingInJVM)
    withDir { dir =>
      withArchive(dir) { fs =>
        val parent = Files.createDirectory(dir.resolve("parent"))
        val target = write(parent.resolve("target"), "old")
        val source = write(fs.getPath("/file"), "new")
        def entry(
            tpe: AclEntryType,
            permissions: AclEntryPermission*
        ): AclEntry = {
          val builder = AclEntry
            .newBuilder()
            .setType(tpe)
            .setPrincipal(Files.getOwner(parent))
          builder.setPermissions(permissions: _*).build()
        }
        def view(path: Path) =
          Files.getFileAttributeView(path, classOf[AclFileAttributeView])
        val original = view(parent).getAcl()
        val restricted = new ArrayList[AclEntry]()
        restricted.add(
          entry(AclEntryType.DENY, AclEntryPermission.DELETE_CHILD)
        )
        restricted.add(
          AclEntry
            .newBuilder(entry(AclEntryType.DENY, AclEntryPermission.DELETE))
            .setFlags(AclEntryFlag.FILE_INHERIT, AclEntryFlag.INHERIT_ONLY)
            .build()
        )
        restricted.addAll(original)
        view(parent).setAcl(restricted)
        try {
          view(target).setAcl(
            Collections.singletonList(
              entry(AclEntryType.ALLOW, AclEntryPermission.values().toSeq: _*)
            )
          )
          val ex = assertThrows(
            classOf[AccessDeniedException],
            Files.move(source, target, REPLACE_EXISTING)
          )
          assertEquals(target.toString(), ex.getFile())
          assertEquals("old", read(target))
          assertEquals("new", read(source))
          // Proves that the target itself could be deleted
          Files.delete(target)
        } finally view(parent).setAcl(original)
      }
    }
  }

  // Can be renamed, but not deleted
  @Test def runningProgramIsNotReplacedFromOtherProvider(): Unit = {
    assumeTrue("Running programs can be deleted", isWindows)
    withDir { dir =>
      withArchive(dir) { fs =>
        val cmd = Paths.get(System.getenv("SystemRoot"), "System32", "cmd.exe")
        val target = Files.copy(cmd, dir.resolve("target.exe"))
        val source = write(fs.getPath("/file"), "new")
        val process = new ProcessBuilder(target.toString(), "/d", "/k").start()
        try {
          val ex = assertThrows(
            classOf[AccessDeniedException],
            Files.move(source, target, REPLACE_EXISTING)
          )
          assertEquals(target.toString(), ex.getFile())
          assertEquals(-1L, Files.mismatch(cmd, target))
          assertEquals("new", read(source))
          assertEquals(Set("a.zip", "target.exe"), names(dir))
        } finally {
          process.destroy()
          process.waitFor()
        }
      }
    }
  }

  // The source fails while it is read
  @Test def failedMoveBetweenProvidersKeepsTarget(): Unit = {
    assumeFalse("The JVM deletes the target first", executingInJVM)
    withDir { base =>
      withDir { dir =>
        val provider = new ForwardingFileSystemProvider(base)
        val source =
          write(provider.fileSystem.getPath("/source"), "new")
        val target = dir.resolve("target")
        provider.readFailure = new IOException("read failed")
        def check(): Unit = {
          val ex = assertThrows(
            classOf[IOException],
            Files.move(source, target, REPLACE_EXISTING)
          )
          assertEquals("read failed", ex.getMessage())
          assertTrue(Files.exists(source))
          assertEquals(Set("target"), names(dir))
        }
        write(target, "old")
        check()
        assertEquals("old", read(target))
        Files.delete(target)
        Files.createDirectory(target)
        check()
        assertTrue(Files.isDirectory(target))
      }
    }
  }

  @Test def failedCloseOfSourceOfOtherProvider(): Unit = withDir { base =>
    withDir { dir =>
      val provider = new ForwardingFileSystemProvider(base)
      val source = write(provider.fileSystem.getPath("/source"), "new")
      val target = dir.resolve("target")
      def check(content: String)(copy: => Any): Unit = {
        provider.closeFailure = new IOException("close failed")
        try
          assertSame(
            provider.closeFailure,
            assertThrows(classOf[IOException], copy)
          )
        finally provider.closeFailure = null
        assertEquals("new", read(source))
        assertEquals(Set("target"), names(dir))
        assertEquals(content, read(target))
        Files.delete(target)
      }
      check("new")(Files.copy(source, target))
      check("new")(Files.move(source, target))

      // The JVM deletes the target first
      val kept = if (executingInJVM) "new" else "old"
      write(target, "old")
      check(kept)(Files.copy(source, target, REPLACE_EXISTING))
      write(target, "old")
      check(kept)(Files.move(source, target, REPLACE_EXISTING))
    }
  }

  @Test def targetOfOtherProviderInReadOnlyDirectory(): Unit = {
    assumeFalse("POSIX permissions", isWindows)
    withDir { dir =>
      withArchive(dir) { fs =>
        val parent = Files.createDirectory(dir.resolve("parent"))
        val target = write(parent.resolve("target"), "old")
        def permissions(value: String): Unit =
          Files.setPosixFilePermissions(
            parent,
            PosixFilePermissions.fromString(value)
          )
        permissions("r-xr-xr-x")
        try {
          assumeFalse("permissions are ignored", Files.isWritable(parent))
          val ex = assertThrows(
            classOf[AccessDeniedException],
            Files.move(
              write(fs.getPath("/file"), "new"),
              target,
              REPLACE_EXISTING
            )
          )
          assertEquals(target.toString(), ex.getFile())
          assertEquals("old", read(target))
        } finally permissions("rwxr-xr-x")
      }
    }
  }

  @Test def createNewWhereSomethingExists(): Unit = withDir { dir =>
    def check(expected: Class[_ <: IOException])(path: Path): Unit =
      Seq[Path => Any](
        p => Files.newByteChannel(p, CREATE_NEW, WRITE).close(),
        p => Files.newByteChannel(p, CREATE_NEW, CREATE, WRITE).close(),
        p => FileChannel.open(p, CREATE_NEW, WRITE).close(),
        p => Files.newOutputStream(p, CREATE_NEW, WRITE).close(),
        p => Files.write(p, Array[Byte](1), CREATE_NEW, WRITE),
        p => Files.createFile(p)
      ).foreach { create =>
        val ex = assertThrows(classOf[FileSystemException], create(path))
        assertEquals(expected, ex.getClass())
        assertEquals(path.toString(), ex.getFile())
      }
    val file = classOf[FileAlreadyExistsException]
    val directory = if (isWindows) classOf[AccessDeniedException] else file

    check(file)(write(dir.resolve("file"), "old"))
    assertEquals("old", read(dir.resolve("file")))
    val empty = Files.createDirectory(dir.resolve("empty"))
    check(directory)(empty)
    check(directory)(dir)
    check(directory)(Paths.get("."))

    if (isWindows) {
      val junction = dir.resolve("junction")
      createJunction(junction, empty)
      try check(directory)(junction)
      finally Files.delete(junction)
    }

    assumeTrue("can't create symbolic links", canCreateSymbolicLinks)
    def link(name: String, to: Path): Path =
      Files.createSymbolicLink(dir.resolve(name), to)
    check(directory)(link("dirLink", empty))
    check(file)(link("fileLink", dir.resolve("file")))
    check(file)(link("dangling", dir.resolve("missing")))
    assertFalse(Files.exists(dir.resolve("missing")))
  }
}
