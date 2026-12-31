package org.scalanative.testsuite.javalib.nio.file

import java.io.{ByteArrayInputStream, IOException}
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file._
import java.nio.file.attribute.BasicFileAttributes
import java.util.EnumSet

import scala.collection.mutable.ListBuffer

import org.junit.Assert._
import org.junit.Assume.assumeTrue
import org.junit.{Before, Test}

import org.scalanative.testsuite.javalib.io.IoTestHelpers
import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform

class FilesJunctionTest {

  @Before def onlyWindows(): Unit =
    assumeTrue("Junctions exist only on Windows", Platform.isWindows)

  /** `dir` holds `target`, with `a.txt` and `sub/b.txt`, and a junction. */
  private def withJunction(
      dangling: Boolean
  )(f: (Path, Path, Path) => Unit): Unit =
    IoTestHelpers.withTemporaryDirectory { tmp =>
      val dir = tmp.toPath().toRealPath()
      val target = Files.createDirectory(dir.resolve("target"))
      Files.write(target.resolve("a.txt"), Array[Byte](1))
      Files.createDirectory(target.resolve("sub"))
      Files.write(target.resolve("sub").resolve("b.txt"), Array[Byte](2))
      val junction = dir.resolve("junction")
      IoTestHelpers.createJunction(
        junction,
        if (dangling) dir.resolve("missing") else target
      )
      try {
        f(dir, target, junction)
        assertTargetIntact(target)
      } finally Files.deleteIfExists(junction)
    }

  private def withLive(f: (Path, Path, Path) => Unit): Unit =
    withJunction(dangling = false)(f)

  private def withDangling(f: (Path, Path, Path) => Unit): Unit =
    withJunction(dangling = true)(f)

  private def withBoth(f: (Path, Path, Path) => Unit): Unit = {
    withLive(f)
    withDangling(f)
  }

  private def assertTargetIntact(target: Path): Unit = {
    assertArrayEquals(
      Array[Byte](1),
      Files.readAllBytes(target.resolve("a.txt"))
    )
    assertArrayEquals(
      Array[Byte](2),
      Files.readAllBytes(target.resolve("sub").resolve("b.txt"))
    )
  }

  private def attributes(path: Path, options: LinkOption*) =
    Files.readAttributes(path, classOf[BasicFileAttributes], options: _*)

  private def assertIsJunction(path: Path): Unit = {
    val attrs = attributes(path, NOFOLLOW_LINKS)
    assertFalse("isSymbolicLink", attrs.isSymbolicLink())
    assertTrue("isDirectory", attrs.isDirectory())
    assertTrue("isOther", attrs.isOther())
    assertFalse("isRegularFile", attrs.isRegularFile())
  }

  private def assertPlainDirectory(path: Path): Unit = {
    val attrs = attributes(path, NOFOLLOW_LINKS)
    assertTrue("isDirectory", attrs.isDirectory())
    assertFalse("isOther", attrs.isOther())
  }

  private def assertMissing(path: Path): Unit =
    assertFalse(path.toString(), Files.exists(path, NOFOLLOW_LINKS))

  private class Recorder(start: Path) extends SimpleFileVisitor[Path] {
    val events = ListBuffer.empty[String]

    private def record(kind: String, path: Path): FileVisitResult = {
      val name = start.relativize(path).toString().replace('\\', '/')
      events += s"$kind $name"
      FileVisitResult.CONTINUE
    }

    override def preVisitDirectory(dir: Path, attrs: BasicFileAttributes) =
      record(if (attrs.isOther()) "pre(other)" else "pre", dir)
    override def postVisitDirectory(dir: Path, exc: IOException) =
      record("post", dir)
    override def visitFile(file: Path, attrs: BasicFileAttributes) =
      record("file", file)
    override def visitFileFailed(file: Path, exc: IOException) =
      record(exc.getClass().getSimpleName(), file)
  }

  private def walk(start: Path, options: FileVisitOption*): List[String] = {
    val recorder = new Recorder(start)
    val set = EnumSet.noneOf(classOf[FileVisitOption])
    options.foreach(set.add(_))
    Files.walkFileTree(start, set, Int.MaxValue, recorder)
    recorder.events.toList
  }

  @Test def attributesOfLiveJunction(): Unit = withLive { (_, target, link) =>
    assertIsJunction(link)
    assertPlainDirectory(target)

    val followed = attributes(link)
    assertTrue(followed.isDirectory())
    assertFalse(followed.isSymbolicLink())
    assertFalse(followed.isOther())
    assertFalse(followed.isRegularFile())

    assertFalse(Files.isSymbolicLink(link))
    assertTrue(Files.isDirectory(link))
    assertTrue(Files.isDirectory(link, NOFOLLOW_LINKS))
    assertFalse(Files.isRegularFile(link, NOFOLLOW_LINKS))
    assertTrue(Files.exists(link))
    assertTrue(Files.exists(link, NOFOLLOW_LINKS))
    assertEquals(target, link.toRealPath())
    assertThrows(classOf[NotLinkException], Files.readSymbolicLink(link))

    val file = link.toFile()
    assertTrue(file.exists())
    assertTrue(file.isDirectory())
    assertFalse(file.isFile())
    assertEquals(Set("a.txt", "sub"), file.list().toSet)
  }

  @Test def attributesOfDanglingJunction(): Unit = withDangling {
    (_, _, link) =>
      assertIsJunction(link)
      assertThrows(classOf[NoSuchFileException], attributes(link))

      assertFalse(Files.isSymbolicLink(link))
      assertFalse(Files.isDirectory(link))
      assertTrue(Files.isDirectory(link, NOFOLLOW_LINKS))
      assertFalse(Files.exists(link))
      assertTrue(Files.notExists(link))
      assertTrue(Files.exists(link, NOFOLLOW_LINKS))
      assertFalse(Files.notExists(link, NOFOLLOW_LINKS))
      assertThrows(classOf[NoSuchFileException], link.toRealPath())
      assertEquals(link, link.toRealPath(NOFOLLOW_LINKS))
      assertTrue(Files.isExecutable(link))
      assertFalse(Files.isWritable(link))
      assertThrows(classOf[NotLinkException], Files.readSymbolicLink(link))
      assertThrows(
        classOf[FileAlreadyExistsException],
        Files.createDirectory(link)
      )
      assertThrows(
        classOf[FileAlreadyExistsException],
        Files.createDirectories(link.resolve("new"))
      )

      val file = link.toFile()
      assertFalse(file.exists())
      assertFalse(file.isDirectory())
      assertFalse(file.isFile())
      assertNull(file.list())
  }

  // The JDK enters junctions even when it does not follow links
  @Test def walkEntersJunction(): Unit = withLive { (dir, _, link) =>
    val expected = List(
      "pre ",
      "pre(other) junction",
      "file junction/a.txt",
      "pre junction/sub",
      "file junction/sub/b.txt",
      "post junction/sub",
      "post junction",
      "pre target",
      "file target/a.txt",
      "pre target/sub",
      "file target/sub/b.txt",
      "post target/sub",
      "post target",
      "post "
    )
    assertEquals(expected, walk(dir))
    assertEquals(expected, walk(dir, FileVisitOption.FOLLOW_LINKS))
    assertEquals("pre(other) ", walk(link).head)
    assertEquals("pre ", walk(link, FileVisitOption.FOLLOW_LINKS).head)

    val stream = Files.walk(link)
    try assertEquals(4L, stream.count())
    finally stream.close()
  }

  @Test def walkDanglingJunction(): Unit = withDangling { (dir, _, link) =>
    val expected = List(
      "pre ",
      "NoSuchFileException junction",
      "pre target",
      "file target/a.txt",
      "pre target/sub",
      "file target/sub/b.txt",
      "post target/sub",
      "post target",
      "post "
    )
    assertEquals(expected, walk(dir))
    assertEquals(expected, walk(dir, FileVisitOption.FOLLOW_LINKS))
    assertEquals(List("NoSuchFileException "), walk(link))
    assertThrows(classOf[NoSuchFileException], Files.walk(link))
  }

  // It ends only when the system refuses to resolve the path
  @Test def walkDoesNotDetectLoopWithoutFollowLinks(): Unit = withLive {
    (_, target, _) =>
      val loop = target.resolve("up")
      IoTestHelpers.createJunction(loop, target)
      try {
        val events = walk(target)
        assertTrue(events.contains("file up/up/up/a.txt"))
        assertEquals(1, events.count(_.contains("Exception")))
        assertFalse(events.exists(_.startsWith("FileSystemLoopException")))
      } finally Files.delete(loop)
  }

  @Test def walkDetectsJunctionLoop(): Unit = withLive { (_, target, _) =>
    val loop = target.resolve("up")
    IoTestHelpers.createJunction(loop, target)
    try
      assertEquals(
        List(
          "pre ",
          "file a.txt",
          "pre sub",
          "file sub/b.txt",
          "post sub",
          "FileSystemLoopException up",
          "post "
        ),
        walk(target, FileVisitOption.FOLLOW_LINKS)
      )
    finally Files.delete(loop)
  }

  @Test def deleteOnlyTheJunction(): Unit = {
    withBoth { (_, _, link) =>
      Files.delete(link)
      assertMissing(link)
    }
    withBoth { (_, _, link) =>
      assertTrue(Files.deleteIfExists(link))
      assertFalse(Files.deleteIfExists(link))
      assertMissing(link)
    }
    withBoth { (_, _, link) =>
      assertTrue(link.toFile().delete())
      assertMissing(link)
    }
  }

  @Test def moveOnlyTheJunction(): Unit = withBoth { (dir, _, link) =>
    val moved = dir.resolve("moved")
    Files.move(link, moved)
    try {
      assertMissing(link)
      assertIsJunction(moved)
    } finally Files.delete(moved)
  }

  @Test def moveJunctionOverDirectory(): Unit = withLive {
    (dir, target, link) =>
      assertThrows(
        classOf[DirectoryNotEmptyException],
        Files.move(link, target, REPLACE_EXISTING)
      )
      assertIsJunction(link)

      val empty = Files.createDirectory(dir.resolve("empty"))
      Files.move(link, empty, REPLACE_EXISTING)
      try assertIsJunction(empty)
      finally Files.delete(empty)
  }

  @Test def moveOverJunction(): Unit = withBoth { (dir, target, link) =>
    val source = Files.write(dir.resolve("source"), Array[Byte](3))
    assertThrows(
      classOf[FileAlreadyExistsException],
      Files.move(source, link)
    )
    assertIsJunction(link)

    Files.move(source, link, REPLACE_EXISTING)
    assertMissing(source)
    assertArrayEquals(Array[Byte](3), Files.readAllBytes(link))
  }

  @Test def moveJunctionToItself(): Unit = withBoth { (_, _, link) =>
    Files.move(link, link)
    assertIsJunction(link)
    Files.move(link, link, REPLACE_EXISTING)
    assertIsJunction(link)
  }

  @Test def moveJunctionToOtherProvider(): Unit = withLive { (dir, _, link) =>
    val fs = ZipTestArchive.create(dir.resolve("test.zip"))
    try {
      val moved = fs.getPath("/moved")
      Files.move(link, moved)
      assertMissing(link)
      assertTrue(Files.isDirectory(moved))
    } finally fs.close()
  }

  @Test def moveDanglingJunctionToOtherProvider(): Unit = withDangling {
    (dir, _, link) =>
      val fs = ZipTestArchive.create(dir.resolve("test.zip"))
      try {
        val existing = Files.write(fs.getPath("/existing"), Array[Byte](3))
        assertThrows(
          classOf[AccessDeniedException],
          Files.move(link, existing, REPLACE_EXISTING)
        )
        assertIsJunction(link)
        assertArrayEquals(Array[Byte](3), Files.readAllBytes(existing))
      } finally fs.close()
  }

  @Test def copyJunctionMakesDirectory(): Unit = {
    withLive { (dir, _, link) =>
      Seq(Seq(), Seq(NOFOLLOW_LINKS)).zipWithIndex.foreach {
        case (options, i) =>
          val copy = dir.resolve(s"copy$i")
          Files.copy(link, copy, options: _*)
          assertPlainDirectory(copy)
          assertEquals(0, copy.toFile().list().length)
          assertIsJunction(link)
      }
    }
    withDangling { (dir, _, link) =>
      val copy = dir.resolve("copy")
      assertThrows(classOf[NoSuchFileException], Files.copy(link, copy))
      assertMissing(copy)
      Files.copy(link, copy, NOFOLLOW_LINKS)
      assertPlainDirectory(copy)
    }
  }

  @Test def copyOverJunction(): Unit = {
    withBoth { (dir, _, link) =>
      val source = Files.write(dir.resolve("source"), Array[Byte](3))
      assertThrows(
        classOf[FileAlreadyExistsException],
        Files.copy(source, link)
      )
      assertIsJunction(link)
      Files.copy(source, link, REPLACE_EXISTING)
      assertArrayEquals(Array[Byte](3), Files.readAllBytes(link))
    }
    withBoth { (_, _, link) =>
      val in = new ByteArrayInputStream(Array[Byte](3))
      Files.copy(in, link, REPLACE_EXISTING)
      assertArrayEquals(Array[Byte](3), Files.readAllBytes(link))
    }
    withBoth { (_, target, link) =>
      Files.copy(target, link, REPLACE_EXISTING)
      assertPlainDirectory(link)
      assertEquals(0, link.toFile().list().length)
    }
  }

  @Test def copyOntoTheSameFile(): Unit = withLive { (_, target, link) =>
    Files.copy(link, target, REPLACE_EXISTING)
    val file = target.resolve("a.txt")
    Files.copy(file, link.resolve("a.txt"), REPLACE_EXISTING)
    Files.copy(file, link.resolve("a.txt"))
    assertIsJunction(link)
  }
}
