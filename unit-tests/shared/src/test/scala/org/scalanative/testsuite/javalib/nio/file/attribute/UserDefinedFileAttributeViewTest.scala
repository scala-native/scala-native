package org.scalanative.testsuite.javalib.nio.file.attribute

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file._
import java.nio.file.attribute._
import java.util.Collections

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.javalib.io.IoTestHelpers
import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform

import scala.scalanative.junit.utils.CollectionConverters._

class UserDefinedFileAttributeViewTest {

  private def view(path: Path, options: LinkOption*) =
    Files.getFileAttributeView(
      path,
      classOf[UserDefinedFileAttributeView],
      options: _*
    )

  private def bytes(value: String) = ByteBuffer.wrap(value.getBytes())

  private def names(path: Path, options: LinkOption*): Set[String] =
    view(path, options: _*).list().toScalaSeq.toSet

  private def value(path: Path, name: String): String =
    new String(
      Files.getAttribute(path, s"user:$name").asInstanceOf[Array[Byte]]
    )

  private def withTempDir(fn: Path => Unit): Unit =
    IoTestHelpers.withTemporaryDirectory { file =>
      val dir = file.toPath()
      assumeTrue(
        "user-defined attributes are not supported",
        Files.getFileStore(dir).supportsFileAttributeView("user")
      )
      fn(dir)
    }

  private def withFile(fn: Path => Unit): Unit = withTempDir { dir =>
    val file = dir.resolve("file")
    Files.write(file, "content".getBytes())
    fn(file)
    assertEquals("content", new String(Files.readAllBytes(file)))
  }

  private def onlyWindows(): Unit =
    assumeTrue("Windows-specific behaviour", Platform.isWindows)

  @Test def supportedOnWindows(): Unit = {
    onlyWindows()
    assertTrue(
      FileSystems.getDefault().supportedFileAttributeViews().contains("user")
    )
  }

  @Test def writeListReadDelete(): Unit = withFile { file =>
    val v = view(file)
    assertEquals("user", v.name())
    assertEquals(5, v.write("first", bytes("hello")))
    assertEquals(6, v.write("other", bytes("second")))
    assertTrue(Set("first", "other").subsetOf(names(file)))
    assertEquals(5, v.size("first"))
    assertEquals("hello", value(file, "first"))
    // Not on the FreeBSD JVM
    if (Platform.isWindows)
      assertThrows(
        classOf[UnsupportedOperationException],
        v.list().add("x")
      )

    v.delete("first")
    assertFalse(names(file).contains("first"))
    assertEquals("second", value(file, "other"))
  }

  @Test def replaceWithShorterAndEmpty(): Unit = withFile { file =>
    val v = view(file)
    v.write("attr", bytes("a longer value"))
    v.write("attr", bytes("short"))
    assertEquals(5, v.size("attr"))
    assertEquals("short", value(file, "attr"))

    assertEquals(0, v.write("attr", ByteBuffer.allocate(0)))
    assertEquals(0, v.size("attr"))
    assertEquals(0, v.read("attr", ByteBuffer.allocate(4)))
    assertEquals(0, v.read("attr", ByteBuffer.allocate(0)))
    assertTrue(names(file).contains("attr"))
    assertEquals("", value(file, "attr"))
  }

  @Test def respectsBufferPositionAndLimit(): Unit = withFile { file =>
    val v = view(file)
    for (direct <- Seq(false, true)) {
      def allocate(n: Int) =
        if (direct) ByteBuffer.allocateDirect(n) else ByteBuffer.allocate(n)

      val src = allocate(10)
      src.put("0123456789".getBytes())
      src.position(3)
      src.limit(7)
      assertEquals(4, v.write("attr", src))
      assertEquals(7, src.position())
      assertEquals(7, src.limit())
      assertEquals("3456", value(file, "attr"))

      val dst = allocate(12)
      dst.position(1)
      val slice = dst.slice()
      slice.position(2)
      slice.limit(9)
      assertEquals(4, v.read("attr", slice))
      assertEquals(6, slice.position())
      assertEquals(9, slice.limit())
      val content = Array.tabulate(12)(dst.get(_))
      assertArrayEquals(
        Array[Byte](0, 0, 0) ++ "3456".getBytes() ++ new Array[Byte](5),
        content
      )

      // Not on the FreeBSD JVM
      if (Platform.isWindows) {
        val short = allocate(8)
        short.limit(3)
        assertThrows(classOf[IOException], v.read("attr", short))
        assertEquals(0, short.position())
      }
    }
  }

  @Test def readOnlyBuffers(): Unit = withFile { file =>
    val v = view(file)
    val src = bytes("abc").asReadOnlyBuffer()
    assertEquals(3, v.write("attr", src))
    assertEquals(3, src.position())
    assertThrows(
      classOf[IllegalArgumentException],
      v.read("attr", ByteBuffer.allocate(9).asReadOnlyBuffer())
    )
  }

  @Test def missingAttribute(): Unit = withFile { file =>
    val v = view(file)
    val ops = Seq[() => Any](
      () => v.size("missing"),
      () => v.read("missing", ByteBuffer.allocate(1)),
      () => v.delete("missing"),
      () => Files.getAttribute(file, "user:missing")
    )
    for (op <- ops) {
      val e = assertThrows(classOf[FileSystemException], op())
      if (Platform.isWindows) {
        assertEquals(classOf[NoSuchFileException], e.getClass())
        assertEquals(s"$file:missing", e.getFile())
      }
    }
  }

  @Test def missingFileIsNotCreated(): Unit = withTempDir { dir =>
    val file = dir.resolve("missing")
    val v = view(file)
    val ops = Seq[() => Any](
      () => v.list(),
      () => v.size("attr"),
      () => v.write("attr", bytes("value")),
      () => v.delete("attr"),
      () => Files.readAttributes(file, "user:*")
    )
    for (op <- ops) {
      assertThrows(classOf[FileSystemException], op())
      assertFalse(Files.exists(file))
    }
    if (Platform.isWindows)
      assertThrows(classOf[NoSuchFileException], v.write("attr", bytes("v")))
  }

  @Test def invalidNames(): Unit = {
    onlyWindows()
    withFile { file =>
      val v = view(file)
      val invalid =
        Seq("x:y", "x:$DATA", ":$DATA", "::$DATA", "x/y", "x\\y", "x*y", "x ")
      for (name <- invalid) {
        assertThrows(classOf[IllegalArgumentException], v.size(name))
        assertThrows(
          classOf[IllegalArgumentException],
          v.read(name, ByteBuffer.allocate(1))
        )
        assertThrows(
          classOf[IllegalArgumentException],
          v.write(name, bytes("v"))
        )
      }
      for (name <- Seq("x:y", "x/y", "x\\y"))
        assertThrows(classOf[FileSystemException], v.delete(name))

      assertThrows(classOf[FileSystemException], v.size(""))
      assertThrows(classOf[FileSystemException], v.write("", bytes("v")))
      assertThrows(classOf[FileSystemException], v.delete(""))
      assertThrows(
        classOf[FileSystemException],
        v.write("n" * 256, bytes("v"))
      )

      assertThrows(classOf[NullPointerException], v.size(null))
      assertThrows(classOf[NullPointerException], v.write(null, bytes("v")))
      assertThrows(classOf[NullPointerException], v.delete(null))
      assertEquals(Collections.emptyList[String](), v.list())
    }
  }

  // The JDK deletes the whole file here.
  @Test def deleteStreamTypeKeepsFile(): Unit = {
    assumeTrue(Platform.executingInScalaNative)
    onlyWindows()
    withFile { file =>
      for (name <- Seq(":$DATA", "::$DATA"))
        assertThrows(classOf[FileSystemException], view(file).delete(name))
    }
  }

  @Test def unusualNames(): Unit = {
    onlyWindows()
    withFile { file =>
      val attrs = Set("$DATA", "with space", "za\u017c\u00f3\u0142\u0107")
      val longName = "n" * 255
      for (name <- attrs + longName) {
        view(file).write(name, bytes(name))
        assertEquals(name.getBytes().length, view(file).size(name))
      }
      assertEquals(attrs + longName, names(file))
    }
  }

  @Test def attributesByName(): Unit = withFile { file =>
    Files.setAttribute(file, "user:array", "bytes".getBytes())
    val buffer = bytes("buffer")
    Files.setAttribute(file, "user:buffer", buffer)
    assertEquals(0, buffer.remaining())
    assertEquals("bytes", value(file, "array"))
    assertEquals("buffer", value(file, "buffer"))

    val all = Files.readAttributes(file, "user:*")
    assertArrayEquals(
      "bytes".getBytes(),
      all.get("array").asInstanceOf[Array[Byte]]
    )
    assertArrayEquals(
      "buffer".getBytes(),
      all.get("buffer").asInstanceOf[Array[Byte]]
    )
    assertEquals(
      Set("array", "buffer").toJavaSet,
      Files.readAttributes(file, "user:array,buffer").keySet()
    )
    assertThrows(
      classOf[FileSystemException],
      Files.readAttributes(file, "user:array,missing")
    )
    assertThrows(
      classOf[ClassCastException],
      Files.setAttribute(file, "user:array", "a string")
    )
    assertThrows(
      classOf[NullPointerException],
      Files.setAttribute(file, "user:array", null)
    )
    assertThrows(
      classOf[IllegalArgumentException],
      Files.getAttribute(file, "user:")
    )
  }

  @Test def directories(): Unit = withTempDir { dir =>
    val v = view(dir)
    if (Platform.isWindows)
      assertEquals(Collections.emptyList[String](), v.list())
    assertEquals(5, v.write("attr", bytes("value")))
    assertEquals(1, v.write("attr", bytes("v")))
    assertTrue(names(dir).contains("attr"))
    assertEquals("v", value(dir, "attr"))
    v.delete("attr")
    assertFalse(names(dir).contains("attr"))
  }

  @Test def readOnlyFile(): Unit = {
    onlyWindows()
    withFile { file =>
      val v = view(file)
      v.write("attr", bytes("value"))
      Files.setAttribute(file, "dos:readonly", Boolean.box(true))
      try {
        assertEquals(Set("attr"), names(file))
        assertEquals("value", value(file, "attr"))
        for (name <- Seq("attr", "other"))
          assertThrows(
            classOf[AccessDeniedException],
            v.write(name, bytes("v"))
          )
        val e =
          assertThrows(classOf[AccessDeniedException], v.delete("attr"))
        assertEquals(s"$file:attr", e.getFile())
      } finally Files.setAttribute(file, "dos:readonly", Boolean.box(false))
    }
  }

  @Test def hiddenFile(): Unit = {
    onlyWindows()
    withFile { file =>
      Files.setAttribute(file, "dos:hidden", Boolean.box(true))
      view(file).write("attr", bytes("value"))
      view(file).write("attr", bytes("v"))
      assertEquals("v", value(file, "attr"))
      assertTrue(Files.isHidden(file))
    }
  }

  @Test def longPath(): Unit = withTempDir { root =>
    val dir = (1 to 6).foldLeft(root)((d, _) => d.resolve("d" * 50))
    Files.createDirectories(dir)
    val file = Files.createFile(dir.resolve("file"))
    val v = view(file)
    v.write("attr", bytes("value"))
    assertTrue(names(file).contains("attr"))
    assertEquals("value", value(file, "attr"))
    v.delete("attr")
    assertFalse(names(file).contains("attr"))
  }

  // "f:attr" would be a drive-relative path
  @Test def singleLetterRelativePath(): Unit = {
    onlyWindows()
    val file = Paths.get("q")
    assumeFalse(Files.exists(file))
    assumeTrue(
      Files
        .getFileStore(file.toAbsolutePath().getParent())
        .supportsFileAttributeView("user")
    )
    Files.createFile(file)
    try {
      view(file).write("attr", bytes("value"))
      assertEquals(Set("attr"), names(file))
      assertEquals("value", value(file, "attr"))
    } finally Files.delete(file)
  }

  private def assumeSymbolicLinks(): Unit = {
    onlyWindows()
    assumeTrue(
      "Symbolic link creation requires admin privileges or Developer Mode",
      Platform.canCreateSymbolicLinks
    )
  }

  // Like the JDK, only list never follows the link.
  private def testSymbolicLink(target: Path): Unit = {
    val link = target.resolveSibling("link")
    Files.createSymbolicLink(link, target.getFileName())
    val follow = view(link)
    val noFollow = view(link, LinkOption.NOFOLLOW_LINKS)

    follow.write("attr", bytes("target"))
    assertEquals(Set("attr"), names(target))
    assertEquals(Set.empty, names(link))
    assertTrue(Files.readAttributes(link, "user:*").isEmpty())
    assertEquals(6, follow.size("attr"))
    assertEquals("target", value(link, "attr"))
    assertThrows(classOf[NoSuchFileException], noFollow.size("attr"))
    assertThrows(classOf[NoSuchFileException], noFollow.delete("attr"))

    noFollow.write("attr", bytes("link"))
    noFollow.write("own", bytes("link"))
    assertEquals(4, noFollow.size("attr"))
    assertEquals("target", value(link, "attr"))
    assertEquals(Set("attr"), names(target))
    assertEquals(Set("attr", "own"), names(link))
    assertEquals(
      Set("attr", "own"),
      names(link, LinkOption.NOFOLLOW_LINKS)
    )
    // Listed on the link, but read from the target
    assertEquals(
      s"$link:own",
      assertThrows(
        classOf[NoSuchFileException],
        Files.readAttributes(link, "user:*")
      ).getFile()
    )
    assertEquals(
      s"${target.toRealPath()}:own",
      assertThrows(classOf[NoSuchFileException], follow.delete("own"))
        .getFile()
    )

    follow.delete("attr")
    assertEquals(Set.empty, names(target))
    assertEquals(Set("attr", "own"), names(link))
    noFollow.delete("attr")
    assertEquals(Set("own"), names(link))
  }

  @Test def symbolicLinkToFile(): Unit = {
    assumeSymbolicLinks()
    withFile(testSymbolicLink(_))
  }

  @Test def symbolicLinkToDirectory(): Unit = {
    assumeSymbolicLinks()
    withTempDir { dir =>
      testSymbolicLink(Files.createDirectory(dir.resolve("target")))
    }
  }

  @Test def danglingSymbolicLink(): Unit = {
    assumeSymbolicLinks()
    withTempDir { dir =>
      val target = dir.resolve("missing")
      val link = Files.createSymbolicLink(dir.resolve("link"), target)
      def failingPath(code: => Unit): String =
        assertThrows(classOf[NoSuchFileException], code).getFile()

      assertEquals(Set.empty, names(link))
      assertEquals(s"$link:attr", failingPath(view(link).size("attr")))
      assertEquals(
        link.toString(),
        failingPath(view(link).write("attr", bytes("value")))
      )
      assertFalse(Files.exists(target))
      assertEquals(link.toString(), failingPath(view(link).delete("attr")))

      view(link, LinkOption.NOFOLLOW_LINKS).write("attr", bytes("value"))
      assertEquals(Set("attr"), names(link))
    }
  }

  @Test def junctions(): Unit = {
    onlyWindows()
    withTempDir { dir =>
      val target = Files.createDirectory(dir.resolve("target"))
      val junction = dir.resolve("junction")
      IoTestHelpers.createJunction(junction, target)
      try {
        view(target).write("target", bytes("value"))
        assertEquals("value", value(junction, "target"))
        // Like the JDK, list and delete act on the junction itself.
        assertEquals(Set.empty, names(junction))
        assertThrows(
          classOf[NoSuchFileException],
          view(junction).delete("target")
        )

        val noFollow = view(junction, LinkOption.NOFOLLOW_LINKS)
        assertThrows(classOf[NoSuchFileException], noFollow.size("target"))
        noFollow.write("own", bytes("junction"))
        assertEquals(Set("own"), names(junction, LinkOption.NOFOLLOW_LINKS))
        assertEquals(Set("target"), names(target))
        noFollow.delete("own")
        assertEquals(Set.empty, names(junction, LinkOption.NOFOLLOW_LINKS))
      } finally Files.delete(junction)
    }
  }

  @Test def optionsAreReadOnce(): Unit = {
    onlyWindows()
    withTempDir { dir =>
      val junction = dir.resolve("junction")
      IoTestHelpers.createJunction(junction, dir.resolve("missing"))
      try {
        val options = Array(LinkOption.NOFOLLOW_LINKS)
        val noFollow = Files.getFileAttributeView(
          junction,
          classOf[UserDefinedFileAttributeView],
          options: _*
        )
        options(0) = null
        assertEquals(5, noFollow.write("attr", bytes("value")))
        assertEquals(Set("attr"), names(junction))
      } finally Files.delete(junction)
    }
  }
}
