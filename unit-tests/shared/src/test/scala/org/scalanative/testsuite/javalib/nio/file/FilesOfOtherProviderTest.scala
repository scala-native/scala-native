package org.scalanative.testsuite.javalib.nio.file

import java.io._
import java.nio.channels.FileChannel
import java.nio.file._
import java.nio.file.attribute.{BasicFileAttributes, FileAttribute}

import org.junit.Assert._
import org.junit.Assume.assumeFalse
import org.junit.{After, Before, Test}

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform.executingInJVM

/** `Files` on paths of a provider other than the default one. */
class FilesOfOtherProviderTest {
  private var base: Path = _
  private var provider: ForwardingFileSystemProvider = _
  private def path(p: String): Path = provider.fileSystem.getPath(p)

  @Before def setUp(): Unit = {
    base = Files.createTempDirectory("FilesOfOtherProviderTest")
    provider = new ForwardingFileSystemProvider(base)
  }

  @After def tearDown(): Unit = {
    val walk = Files.walk(base)
    try walk.toArray().reverse.foreach(p => Files.delete(p.asInstanceOf[Path]))
    finally walk.close()
  }

  @Test def readsAndWritesThroughProvider(): Unit = {
    val file = path("/a.txt")
    assertFalse(Files.exists(file))
    assertTrue(Files.notExists(file))
    Files.write(file, "abc".getBytes())
    assertTrue(Files.exists(base.resolve("a.txt")))
    assertTrue(Files.exists(file))
    assertFalse(Files.notExists(file))
    assertEquals(3L, Files.size(file))
    assertEquals("abc", new String(Files.readAllBytes(file)))
    assertTrue(Files.isRegularFile(file))
    Files.delete(file)
    assertFalse(Files.exists(base.resolve("a.txt")))
  }

  @Test def existenceThatCannotBeDeterminedIsNeitherTrueNorFalse(): Unit = {
    val file = path("/denied.txt")
    Files.write(file, "abc".getBytes())
    provider.accessDenied = file
    assertFalse(Files.exists(file))
    assertFalse(Files.notExists(file))
    assertFalse(Files.exists(file, LinkOption.NOFOLLOW_LINKS))
    assertFalse(Files.notExists(file, LinkOption.NOFOLLOW_LINKS))
  }

  @Test def getAttributeReadsOneAttribute(): Unit = {
    val file = path("/a.txt")
    Files.write(file, "abc".getBytes())
    assertEquals(3L, Files.getAttribute(file, "size"))
    assertEquals(3L, Files.getAttribute(file, "basic:size"))
    assertThrows(
      classOf[IllegalArgumentException],
      Files.getAttribute(file, "*")
    )
    assertThrows(
      classOf[IllegalArgumentException],
      Files.getAttribute(file, "basic:*")
    )
    assertThrows(
      classOf[IllegalArgumentException],
      Files.getAttribute(file, "size,isDirectory")
    )
  }

  @Test def createDirectoriesAsksTheProvider(): Unit = {
    val unsupported = new FileAttribute[String] {
      def name(): String = "test:unsupported"
      def value(): String = ""
    }
    val dir = path("/a/b/c")
    val file = path("/a/file")
    val missing = path("/x/y")

    assertEquals(dir, Files.createDirectories(dir))
    assertTrue(Files.isDirectory(base.resolve("a/b/c")))
    assertEquals(dir, Files.createDirectories(dir))
    Files.write(file, Array[Byte](1))
    assertThrows(
      classOf[FileAlreadyExistsException],
      Files.createDirectories(file)
    )
    for (p <- Seq(dir, file, missing))
      assertThrows(
        p.toString,
        classOf[UnsupportedOperationException],
        Files.createDirectories(p, unsupported)
      )
    assertFalse(Files.exists(base.resolve("x")))
  }

  @Test def createDirectoriesAsksForTheTargetFirst(): Unit = {
    def check(dir: String)(calls: String*): Unit = {
      provider.calls = Nil
      assertEquals(path(dir), Files.createDirectories(path(dir)))
      assertEquals(calls.toList, provider.calls)
      assertTrue(Files.isDirectory(base.resolve(dir.stripPrefix("/"))))
    }
    check("/a/b/c")(
      "create /a/b/c",
      "check /a/b",
      "check /a",
      "check /",
      "create /a",
      "create /a/b",
      "create /a/b/c"
    )
    check("/a/b")("create /a/b", "read /a/b")
    check("/a/d")("create /a/d")
    check("x/y")(
      "create x/y",
      "check /x",
      "check /",
      "create /x",
      "create /x/y"
    )

    provider.accessDenied = path("/a")
    check("/a/b")("create /a/b", "read /a/b")
    check("/a/e")("create /a/e")
    assertThrows(
      classOf[AccessDeniedException],
      Files.createDirectories(path("/a/f/g"))
    )
    assertFalse(Files.exists(base.resolve("a/f")))
  }

  @Test def createDirectoriesFailsWhenTheProviderRefuses(): Unit = {
    Files.createDirectory(path("/a"))
    for (failure <- Seq(
          new AccessDeniedException("refused"),
          new ReadOnlyFileSystemException()
        )) {
      provider.creationFailure = failure
      assertThrows(failure.getClass(), Files.createDirectories(path("/a")))
    }
  }

  @Test def listOfDirectory(): Unit = {
    Files.createDirectory(path("/dir"))
    Files.write(path("/dir/a"), Array[Byte](1))
    Files.write(path("/dir/b"), Array[Byte](2))
    val listed = Files.list(path("/dir"))
    try assertEquals(2L, listed.count())
    finally listed.close()
  }

  @Test def listWrapsIterationFailures(): Unit = {
    Files.createDirectory(path("/dir"))
    Files.write(path("/dir/a"), Array[Byte](1))
    Files.write(path("/dir/b"), Array[Byte](2))
    provider.failListingAfterFirstEntry = path("/dir")
    val listed = Files.list(path("/dir"))
    try assertThrows(classOf[UncheckedIOException], listed.count())
    finally listed.close()
  }

  @Test def moveToOtherProvider(): Unit = {
    val source = Files.write(base.resolve("source.txt"), "abc".getBytes())
    val target = path("/target.txt")
    Files.write(target, "old".getBytes())
    Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
    assertFalse(Files.exists(source))
    assertEquals("abc", new String(Files.readAllBytes(target)))
  }

  @Test def moveToOtherProviderRejectsUnknownOptions(): Unit = {
    val source = Files.write(base.resolve("source.txt"), "abc".getBytes())
    val target = path("/target.txt")
    val unknown = new CopyOption {}
    assertThrows(
      classOf[UnsupportedOperationException],
      Files.move(source, target, unknown)
    )
    assertThrows(
      classOf[NullPointerException],
      Files.move(source, target, null: CopyOption)
    )
    assertTrue(Files.exists(source))
    assertFalse(Files.exists(target))
  }

  @Test def atomicMoveToOtherProviderIsNotSupported(): Unit = {
    val source = Files.write(base.resolve("source.txt"), "abc".getBytes())
    val target = path("/target.txt")
    val atomic = StandardCopyOption.ATOMIC_MOVE
    val unknown = new CopyOption {}
    assertThrows(
      classOf[AtomicMoveNotSupportedException],
      Files.move(source, target, atomic)
    )
    assertThrows(
      classOf[AtomicMoveNotSupportedException],
      Files.move(source, target, unknown, atomic)
    )
    assertThrows(
      classOf[AtomicMoveNotSupportedException],
      Files.move(source, target, atomic, null)
    )
    assertTrue(Files.exists(source))
    assertFalse(Files.exists(target))
  }

  @Test def replacingTheSameFileOfAnotherProviderKeepsItsContent(): Unit = {
    // Both paths name base/a.txt, which isSameFile cannot tell
    assumeFalse(
      "JDK 21 deletes the target before opening the source",
      executingInJVM
    )
    val local = Files.write(base.resolve("a.txt"), "abc".getBytes())
    val other = path("/a.txt")
    try Files.copy(local, other, StandardCopyOption.REPLACE_EXISTING)
    catch { case _: IOException => () } // the file is in use, e.g. on Windows
    assertEquals("abc", new String(Files.readAllBytes(local)))
  }

  @Test def movingOntoTheSameFileOfAnotherProviderKeepsIt(): Unit = {
    assumeFalse(
      "JDK 21 deletes the target before opening the source",
      executingInJVM
    )
    val local = Files.write(base.resolve("a.txt"), "abc".getBytes())
    val other = path("/a.txt")
    try Files.move(local, other, StandardCopyOption.REPLACE_EXISTING)
    catch { case _: IOException => () } // the file is in use, e.g. on Windows
    assertEquals("abc", new String(Files.readAllBytes(local)))
  }

  @Test def symbolicLinkToPathOfOtherProviderIsRejected(): Unit = {
    assertThrows(
      classOf[ProviderMismatchException],
      Files.createSymbolicLink(base.resolve("link"), path("/a.txt"))
    )
    assertFalse(
      Files.exists(base.resolve("link"), LinkOption.NOFOLLOW_LINKS)
    )
  }

  @Test def createLinkToPathOfOtherProviderIsRejected(): Unit = {
    val existing = path("/a.txt")
    Files.write(existing, "abc".getBytes())
    assertThrows(
      classOf[ProviderMismatchException],
      Files.createLink(base.resolve("link"), existing)
    )
    assertFalse(Files.exists(base.resolve("link")))
  }

  @Test def fileChannelOpenAsksTheProvider(): Unit = {
    val file = path("/a.txt")
    // The test provider has no file channels; a local "/a.txt" is not opened
    assertThrows(
      classOf[UnsupportedOperationException],
      FileChannel.open(
        file,
        StandardOpenOption.CREATE,
        StandardOpenOption.WRITE
      )
    )
    assertFalse(Files.exists(base.resolve("a.txt")))
  }

  @Test def failedCloseLeavesNoTarget(): Unit = {
    val source = Files.write(base.resolve("source"), Array[Byte](1))
    val target = path("/target")
    provider.closeFailure = new IOException("close")
    val copies = Seq[() => Any](
      () => Files.copy(source, target),
      () => Files.move(source, target),
      () => Files.copy(new ByteArrayInputStream(Array[Byte](1)), target)
    )
    copies.foreach { copy =>
      assertSame(
        provider.closeFailure,
        assertThrows(classOf[IOException], copy())
      )
      assertTrue(Files.exists(source))
      // The JVM may leave it
      assertEquals(executingInJVM, Files.exists(target))
      Files.deleteIfExists(target)
    }
  }

  @Test def closeFindingAnotherFileKeepsIt(): Unit = {
    val source = Files.write(base.resolve("source"), Array[Byte](1))
    provider.closeFailure = new FileAlreadyExistsException("/target")
    assertThrows(
      classOf[FileAlreadyExistsException],
      Files.copy(source, path("/target"))
    )
    assertTrue(Files.exists(base.resolve("target")))
  }

  @Test def failedCloseDoesNotHideTheFailedRead(): Unit = {
    provider.closeFailure = new IOException("close")
    val failure = new IOException("read")
    val in = new InputStream {
      def read(): Int = throw failure
    }
    val thrown =
      assertThrows(classOf[IOException], Files.copy(in, path("/target")))
    assertSame(failure, thrown)
    assertEquals(
      List(provider.closeFailure),
      thrown.getSuppressed().toList
    )
  }

  @Test def failedCloseDoesNotHideTheFailureOfAVisitor(): Unit = {
    Files.createDirectories(base.resolve("a/b"))
    Files.write(base.resolve("a/b/file"), Array[Byte](1))
    provider.closeFailure = new IOException("close")

    for (stopAt <- Seq("/a", "/a/b", "/a/b/file")) {
      val failure = new IOException(stopAt)
      val visitor = new SimpleFileVisitor[Path] {
        private def on(p: Path): FileVisitResult =
          if (p.toString == stopAt) throw failure
          else FileVisitResult.CONTINUE
        override def preVisitDirectory(p: Path, attrs: BasicFileAttributes) =
          on(p)
        override def visitFile(p: Path, attrs: BasicFileAttributes) = on(p)
      }
      val thrown = assertThrows(
        classOf[IOException],
        Files.walkFileTree(path("/a"), visitor)
      )
      assertSame(failure, thrown)
      assertEquals(stopAt, 0, provider.openDirectories)
    }
  }

  @Test def copyFromOtherProvider(): Unit = {
    val source = path("/source.txt")
    Files.write(source, "abc".getBytes())
    val target = base.resolve("copy.txt")
    Files.copy(source, target)
    assertEquals("abc", new String(Files.readAllBytes(target)))
    assertTrue(
      Files.readAttributes(source, classOf[BasicFileAttributes]).isRegularFile
    )
  }
}
