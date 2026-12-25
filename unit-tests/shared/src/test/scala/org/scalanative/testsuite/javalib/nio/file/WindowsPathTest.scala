package org.scalanative.testsuite.javalib.nio.file

import java.nio.file._
import java.{util => ju}

import scala.collection.mutable

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{BeforeClass, Test}

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform.isWindows

object WindowsPathTest {
  @BeforeClass
  def assumeIsWindows(): Unit = {
    assumeTrue(
      "Not checking Windows paths on Unix",
      isWindows
    )
  }
}

class WindowsPathTest {
  // Test that are commented and marked with TODO represents known issues.

  @Test def pathsGet(): Unit = {
    assertThrows(classOf[InvalidPathException], Paths.get("///"))
    val ex = assertThrows(classOf[InvalidPathException], Paths.get("././ "))
    assertEquals(4, ex.getIndex())
    assertEquals("././ ", ex.getInput())
    assertTrue(ex.getMessage(), ex.getMessage().endsWith(" at index 4: ././ "))
  }

  @Test def uncPaths(): Unit = {
    val p = Paths.get("//srv/share/a/b")
    assertEquals("\\\\srv\\share\\a\\b", p.toString)
    assertTrue(p.isAbsolute)
    assertEquals(2, p.getNameCount)
    assertEquals("\\\\srv\\share\\", p.getRoot.toString)
    assertEquals("\\\\srv\\share\\a", p.getParent.toString)
    assertEquals(
      "\\\\srv\\share\\",
      Paths.get("//srv/share/a").getParent.toString
    )
    assertEquals("b", p.getFileName.toString)
    assertEquals(p, p.toAbsolutePath)

    val root = Paths.get("//srv/share")
    assertEquals("\\\\srv\\share\\", root.toString)
    assertEquals(0, root.getNameCount)
    assertEquals(null, root.getFileName)
    assertEquals(null, root.getParent)

    assertEquals(
      "\\\\srv\\share\\",
      Paths.get("//srv/share/a/../..").normalize.toString
    )
    assertEquals(
      "\\\\srv\\share\\bar",
      Paths.get("//srv/share/a").resolve(Paths.get("/bar")).toString
    )
    assertTrue(p.startsWith(Paths.get("//SRV/share")))
    assertFalse(p.startsWith(Paths.get("/")))

    val uri = p.toUri
    assertEquals("file://srv/share/a/b", uri.toString)
    assertEquals("srv", uri.getHost)
    assertEquals("/share/a/b", uri.getPath)
    assertEquals(p, Paths.get(uri))

    val odd = Paths.get("//my_server/share/a")
    assertEquals("file:////my_server/share/a", odd.toUri.toString)
    assertEquals(odd, Paths.get(odd.toUri))

    assertThrows(classOf[InvalidPathException], Paths.get("///share"))

    val ipv6 = Paths.get(java.net.URI.create("file://[::1]/share/x"))
    assertEquals("\\\\--1.ipv6-literal.net\\share\\x", ipv6.toString)
    assertEquals("file://[::1]/share/x", ipv6.toUri.toString)
  }

  @Test def longPathPrefix(): Unit = {
    def check(path: String, root: String, names: Int, expected: String) = {
      val p = Paths.get(path)
      assertEquals(expected, p.toString)
      assertEquals(root, p.getRoot.toString)
      assertEquals(names, p.getNameCount)
      assertTrue(p.isAbsolute)
      assertEquals(Paths.get(expected), p)
      assertTrue(p.startsWith(Paths.get(root)))
    }
    val share = "\\\\srv\\share\\"
    check("\\\\?\\UNC\\srv\\share\\dir", share, 1, share + "dir")
    check("\\\\?\\UNC\\srv\\share", share, 0, share)
    check("\\\\?\\C:\\dir", "C:\\", 1, "C:\\dir")
    check("\\\\?\\c:\\", "c:\\", 0, "c:\\")

    Seq("", "foo", "C:", "C:dir", "UNC", "UNC\\", "UNC\\srv", "unc\\srv\\share")
      .foreach { rest =>
        assertThrows(classOf[InvalidPathException], Paths.get("\\\\?\\" + rest))
      }
  }

  @Test def toRealPathOfLongPathPrefix(): Unit = {
    val windows = Paths.get(System.getenv("SystemRoot")).toRealPath()
    val path = Paths.get("\\\\?\\" + windows)
    assertEquals(windows.toString, path.toRealPath().toString)
    assertEquals(
      windows.toString,
      path.toRealPath(LinkOption.NOFOLLOW_LINKS).toString
    )
  }

  @Test def toRealPathOnShare(): Unit = {
    val root = "\\\\localhost\\C$\\"
    assumeTrue("administrative share", Files.isDirectory(Paths.get(root)))
    val dir = root + "Windows"
    for {
      (path, real) <- Seq(
        root -> root,
        dir -> dir,
        "\\\\?\\UNC\\localhost\\C$\\Windows" -> dir
      )
      options <- Seq(Seq.empty, Seq(LinkOption.NOFOLLOW_LINKS))
    } assertEquals(real, Paths.get(path).toRealPath(options: _*).toString)
  }

  @Test def uriWithInvalidAuthority(): Unit = {
    def check(uri: String) = assertThrows(
      classOf[IllegalArgumentException],
      Paths.get(java.net.URI.create(uri))
    )
    check("file://my_server/share/x")
    check("file://user@server/share/x")
    check("file://server:123/share/x")
    assertEquals(
      "C:\\a",
      Paths.get(java.net.URI.create("file:///C:/a")).toString
    )
  }

  @Test def driveRelativePaths(): Unit = {
    assertEquals("x:", Paths.get("x:foo").getParent.toString)
    assertEquals("foo", Paths.get("x:foo").getFileName.toString)
    assertFalse(Paths.get("x:foo").isAbsolute)
    assertEquals("x:..\\bar", Paths.get("x:foo/../../bar").normalize.toString)
    assertTrue(Paths.get("x:foo").startsWith(Paths.get("x:")))
    assertFalse(Paths.get("x:/foo").startsWith(Paths.get("/")))
    assertTrue(Paths.get("x:foo/bar").endsWith(Paths.get("x:foo/bar")))
    assertFalse(Paths.get("x:/foo/bar").endsWith(Paths.get("x:foo/bar")))
  }

  @Test def caseInsensitiveComparison(): Unit = {
    val p = Paths.get("C:/Foo/BAR")
    val q = Paths.get("c:/foo/bar")
    assertEquals(p, q)
    assertEquals(p.hashCode, q.hashCode)
    assertEquals(0, p.compareTo(q))
    assertEquals("C:\\Foo\\BAR", p.toString)
    assertTrue(Paths.get("Foo/bar").startsWith(Paths.get("foo")))
    assertTrue(Paths.get("Foo/bar").endsWith(Paths.get("BAR")))
    assertTrue(Paths.get("x:/a").endsWith(Paths.get("X:/a")))
    assertEquals("baz", p.relativize(Paths.get("c:/FOO/bar/baz")).toString)
    assertTrue(Paths.get("a").compareTo(Paths.get("B")) < 0)
    assertTrue(Paths.get("A").compareTo(Paths.get("[")) < 0)
    assertTrue(Paths.get("_").compareTo(Paths.get("b")) > 0)
    val dottedI = "İ"
    assertNotEquals(Paths.get("i"), Paths.get(dottedI))
    assertTrue(Paths.get("i/file").startsWith(Paths.get(dottedI)))
    assertTrue(Paths.get("file/i").endsWith(Paths.get(dottedI)))
    assertEquals(
      "..\\" + dottedI,
      Paths.get("i").relativize(Paths.get(dottedI)).toString
    )
    assertEquals("c", Paths.get("a/b").relativize(Paths.get("A/B/c")).toString)
  }

  @Test def nullArguments(): Unit = {
    val p = Paths.get("C:/foo")
    assertThrows(classOf[NullPointerException], p.startsWith(null: Path))
    assertThrows(classOf[NullPointerException], p.endsWith(null: Path))
  }

  @Test def pathGetNameCount(): Unit = {
    assertTrue(Paths.get("/").getNameCount == 0)
    assertTrue(Paths.get("x:/").getNameCount == 0)
    assertTrue(Paths.get("").getNameCount == 1)
    assertTrue(Paths.get("foo").getNameCount == 1)
    assertTrue(Paths.get("foo//bar").getNameCount == 2)
    assertTrue(Paths.get("foo/bar/baz").getNameCount == 3)
    assertTrue(Paths.get("/foo/bar/baz").getNameCount == 3)
    assertTrue(Paths.get("x:/foo/bar/baz").getNameCount == 3)
    assertTrue(Paths.get("././").getNameCount == 2)
  }

  @Test def pathGetName(): Unit = {
    assertEquals("", Paths.get("").getName(0).toString)
    assertEquals("foo", Paths.get("foo").getName(0).toString)
    assertEquals("foo", Paths.get("foo//bar").getName(0).toString)
    assertEquals("bar", Paths.get("foo//bar").getName(1).toString)

    assertEquals("foo", Paths.get("foo/bar/baz").getName(0).toString)
    assertEquals("bar", Paths.get("foo/bar/baz").getName(1).toString)
    assertEquals("baz", Paths.get("foo/bar/baz").getName(2).toString)

    assertEquals("foo", Paths.get("/foo/bar/baz").getName(0).toString)
    assertEquals("bar", Paths.get("/foo/bar/baz").getName(1).toString)
    assertEquals("baz", Paths.get("/foo/bar/baz").getName(2).toString)

    assertEquals("foo", Paths.get("x:/foo/bar/baz").getName(0).toString)
    assertEquals("bar", Paths.get("x:/foo/bar/baz").getName(1).toString)
    assertEquals("baz", Paths.get("x:/foo/bar/baz").getName(2).toString)
  }

  @Test def pathEndsWithWithAbsolutePath(): Unit = {
    assertTrue(Paths.get("/foo/bar/baz").endsWith(Paths.get("baz")))
    assertTrue(Paths.get("x:/foo/bar/baz").endsWith(Paths.get("baz")))
    assertFalse(Paths.get("/foo/bar/baz").endsWith(Paths.get("/baz")))
    assertFalse(Paths.get("x:/foo/bar/baz").endsWith(Paths.get("/baz")))
    assertTrue(Paths.get("/foo/bar/baz").endsWith(Paths.get("bar/baz")))
    assertTrue(Paths.get("x:/foo/bar/baz").endsWith(Paths.get("bar/baz")))
    assertFalse(Paths.get("/foo/bar/baz").endsWith(Paths.get("/bar/baz")))
    assertFalse(Paths.get("x:/foo/bar/baz").endsWith(Paths.get("/bar/baz")))
    assertTrue(Paths.get("/foo/bar/baz").endsWith(Paths.get("foo/bar/baz")))
    assertTrue(Paths.get("x:/foo/bar/baz").endsWith(Paths.get("foo/bar/baz")))
    assertTrue(Paths.get("/foo/bar/baz").endsWith(Paths.get("/foo/bar/baz")))
    assertFalse(Paths.get("x:/foo/bar/baz").endsWith(Paths.get("/foo/bar/baz")))
    assertFalse(Paths.get("/foo").endsWith(Paths.get("")))
    assertTrue(
      Paths.get("x:/foo/bar/baz").endsWith(Paths.get("x:/foo/bar/baz"))
    )
  }

  @Test def pathEndsWithWithRelativePath(): Unit = {
    assertTrue(Paths.get("foo/bar/baz").endsWith(Paths.get("baz")))
    assertFalse(Paths.get("foo/bar/baz").endsWith(Paths.get("/baz")))
    assertTrue(Paths.get("foo/bar/baz").endsWith(Paths.get("bar/baz")))
    assertFalse(Paths.get("foo/bar/baz").endsWith(Paths.get("/bar/baz")))
    assertTrue(Paths.get("foo/bar/baz").endsWith(Paths.get("foo/bar/baz")))
    assertFalse(Paths.get("foo/bar/baz").endsWith(Paths.get("/foo/bar/baz")))
    assertTrue(Paths.get("").endsWith(Paths.get("")))
  }

  @Test def pathGetFileName(): Unit = {
    assertEquals("", Paths.get("").getFileName.toString)
    assertEquals("foo", Paths.get("foo").getFileName.toString)
    assertEquals("foo", Paths.get("/foo").getFileName.toString)
    assertEquals("foo", Paths.get("x:/foo").getFileName.toString)
    assertEquals("bar", Paths.get("foo/bar").getFileName.toString)
    assertEquals("bar", Paths.get("/foo/bar").getFileName.toString)
    assertEquals("bar", Paths.get("x:/foo/bar").getFileName.toString)
    assertEquals(null, Paths.get("/").getFileName)
    assertEquals(null, Paths.get("x:/").getFileName)
    assertEquals(null, Paths.get("x:").getFileName)
  }

  @Test def pathSubpath(): Unit = {
    assertEquals("", Paths.get("").subpath(0, 1).toString)
    assertThrows(
      classOf[IllegalArgumentException],
      Paths.get("").subpath(0, 2)
    )

    assertEquals("foo", Paths.get("foo/bar/baz").subpath(0, 1).toString)
    assertEquals("foo\\bar", Paths.get("foo/bar/baz").subpath(0, 2).toString)
    assertEquals(
      "foo\\bar\\baz",
      Paths.get("foo/bar/baz").subpath(0, 3).toString
    )
    assertEquals("bar\\baz", Paths.get("foo/bar/baz").subpath(1, 3).toString)
    assertEquals("baz", Paths.get("foo/bar/baz").subpath(2, 3).toString)

    assertEquals("foo", Paths.get("/foo/bar/baz").subpath(0, 1).toString)
    assertEquals("foo", Paths.get("x:/foo/bar/baz").subpath(0, 1).toString)
    assertEquals("foo\\bar", Paths.get("/foo/bar/baz").subpath(0, 2).toString)
    assertEquals("foo\\bar", Paths.get("x:/foo/bar/baz").subpath(0, 2).toString)
    assertEquals(
      "foo\\bar\\baz",
      Paths.get("/foo/bar/baz").subpath(0, 3).toString
    )
    assertEquals(
      "foo\\bar\\baz",
      Paths.get("x:/foo/bar/baz").subpath(0, 3).toString
    )
    assertEquals("bar\\baz", Paths.get("/foo/bar/baz").subpath(1, 3).toString)
    assertEquals("bar\\baz", Paths.get("x:/foo/bar/baz").subpath(1, 3).toString)
    assertEquals("baz", Paths.get("/foo/bar/baz").subpath(2, 3).toString)
    assertEquals("baz", Paths.get("x:/foo/bar/baz").subpath(2, 3).toString)
  }

  @Test def pathGetParent(): Unit = {
    assertEquals(null, Paths.get("").getParent)
    assertEquals(null, Paths.get("x:").getParent)
    assertEquals(null, Paths.get("foo").getParent)
    assertEquals(null, Paths.get("/").getParent)
    assertEquals(null, Paths.get("x:/").getParent)
    assertEquals(null, Paths.get("\\").getParent)
    assertEquals(null, Paths.get("x:\\").getParent)
    assertEquals("foo", Paths.get("foo/bar").getParent.toString)
    assertEquals("\\foo", Paths.get("/foo/bar").getParent.toString)
    assertEquals("x:\\foo", Paths.get("x:/foo/bar").getParent.toString)
    assertEquals("\\", Paths.get("/foo").getParent.toString)
    assertEquals("x:\\", Paths.get("x:/foo").getParent.toString)
    assertEquals("foo", Paths.get("foo/.").getParent.toString)
    assertEquals(".", Paths.get("./.").getParent.toString)
  }

  @Test def pathGetRoot(): Unit = {
    assertEquals(null, Paths.get("").getRoot)
    assertEquals(null, Paths.get("foo").getRoot)
    assertEquals(null, Paths.get("foo/bar").getRoot)
    assertEquals("\\", Paths.get("/foo").getRoot.toString)
    assertEquals("x:\\", Paths.get("x:/foo").getRoot.toString)
    assertEquals("\\", Paths.get("/foo/bar").getRoot.toString)
    assertEquals("x:\\", Paths.get("x:/foo/bar").getRoot.toString)
    assertEquals("\\", Paths.get("/foo///bar").getRoot.toString)
    assertEquals("x:\\", Paths.get("x:/foo///bar").getRoot.toString)
    assertEquals("\\", Paths.get("/").getRoot.toString)
    assertEquals("x:\\", Paths.get("x:/").getRoot.toString)
  }

  @Test def pathIsAbsolute(): Unit = {
    assertFalse(Paths.get("").isAbsolute)
    assertFalse(Paths.get("foo").isAbsolute)
    assertFalse(Paths.get("foo/bar").isAbsolute)
    assertFalse(Paths.get("/foo").isAbsolute)
    assertTrue(Paths.get("x:/foo").isAbsolute)
    assertFalse(Paths.get("/foo/bar").isAbsolute)
    assertTrue(Paths.get("x:/foo/bar").isAbsolute)
    assertFalse(Paths.get("/foo///bar").isAbsolute)
    assertTrue(Paths.get("x:/foo///bar").isAbsolute)
    assertFalse(Paths.get("/").isAbsolute)
    assertTrue(Paths.get("x:/").isAbsolute)
  }

  @Test def pathIterator(): Unit = {
    import scala.language.implicitConversions
    implicit def iteratorToSeq[T: scala.reflect.ClassTag](
        it: java.util.Iterator[T]
    ): Seq[T] = {
      val buf = new mutable.UnrolledBuffer[T]()
      while (it.hasNext()) buf += it.next()
      buf.toSeq
    }

    assertEquals(Seq(""), Paths.get("").iterator.map(_.toString))
    assertEquals(Seq("foo"), Paths.get("foo").iterator.map(_.toString))
    assertEquals(
      Seq("foo", "bar"),
      Paths.get("foo/bar").iterator.map(_.toString)
    )
    assertEquals(
      Seq("foo", "bar"),
      Paths.get("foo//bar").iterator.map(_.toString)
    )
    assertEquals(Seq("foo"), Paths.get("/foo").iterator.map(_.toString))
    assertEquals(Seq("foo"), Paths.get("x:/foo").iterator.map(_.toString))
    assertEquals(
      Seq("foo", "bar"),
      Paths.get("/foo/bar").iterator.map(_.toString)
    )
    assertEquals(
      Seq("foo", "bar"),
      Paths.get("x:/foo/bar").iterator.map(_.toString)
    )
    assertEquals(
      Seq("foo", "bar"),
      Paths.get("/foo//bar").iterator.map(_.toString)
    )
    assertEquals(
      Seq("foo", "bar"),
      Paths.get("x:/foo//bar").iterator.map(_.toString)
    )
  }

  @Test def pathNormalize(): Unit = {
    assertEquals("", Paths.get("").normalize.toString)
    assertEquals("foo", Paths.get("foo").normalize.toString)
    assertEquals("foo\\bar", Paths.get("foo/bar").normalize.toString)
    assertEquals("foo\\bar", Paths.get("foo//bar").normalize.toString)
    assertEquals("bar", Paths.get("foo/../bar").normalize.toString)
    assertEquals("..\\bar", Paths.get("foo/../../bar").normalize.toString)
    assertEquals("\\bar", Paths.get("/foo/../../bar").normalize.toString)
    assertEquals("x:\\bar", Paths.get("x:/foo/../../bar").normalize.toString)
    assertEquals("\\", Paths.get("/..").normalize.toString)
    assertEquals("..", Paths.get("../foo/..").normalize.toString)
    assertEquals("..\\..", Paths.get("../../foo/..").normalize.toString)
    assertEquals("..", Paths.get("a/../..").normalize.toString)
    assertEquals("\\", Paths.get("/").normalize.toString)
    assertEquals("x:\\", Paths.get("x:/").normalize.toString)
    assertEquals("x:", Paths.get("x:").normalize.toString)
    assertEquals("\\foo", Paths.get("/foo").normalize.toString)
    assertEquals("x:\\foo", Paths.get("x:/foo").normalize.toString)
    assertEquals("\\foo\\bar", Paths.get("/foo/bar").normalize.toString)
    assertEquals("x:\\foo\\bar", Paths.get("x:/foo/bar").normalize.toString)
    assertEquals("\\foo\\bar", Paths.get("/foo//bar").normalize.toString)
    assertEquals("x:\\foo\\bar", Paths.get("x:/foo//bar").normalize.toString)
    assertEquals("\\foo\\bar", Paths.get("/foo/bar/").normalize.toString)
    assertEquals("x:\\foo\\bar", Paths.get("x:/foo/bar/").normalize.toString)
    assertEquals("foo\\bar", Paths.get("./foo/bar/").normalize.toString)
    assertEquals("..\\foo\\bar", Paths.get("../foo/bar/").normalize.toString)
    assertEquals("\\foo\\bar", Paths.get("/foo/bar/.").normalize.toString)
    assertEquals("x:\\foo\\bar", Paths.get("x:/foo/bar/.").normalize.toString)
    assertEquals("foo\\bar", Paths.get("foo/bar/.").normalize.toString)
    assertEquals("..\\foo\\bar", Paths.get("../foo/bar/.").normalize.toString)
    assertEquals("..\\foo\\bar", Paths.get("../foo//bar/.").normalize.toString)

    // SN Issue #4341, as reported & logically related

    case class testPoint(javaPath: String, windowsPath: String)
    val i4341FileName = "bar.jsonnet"

    // The JVM path is the same for both WindowsPath & UnixPath.
    val i4341TestPoints = ju.Arrays.asList(
      testPoint(s"../../${i4341FileName}", raw"..\..\${i4341FileName}"),
      testPoint(s"a/b/../../${i4341FileName}", i4341FileName),
      testPoint(s"/a/./../${i4341FileName}", raw"\${i4341FileName}")
    )

    i4341TestPoints.forEach(t =>
      assertEquals(
        "i4341",
        t.windowsPath,
        Paths.get(t.javaPath).normalize.toString()
      )
    )
  }

  @Test def pathStartsWith(): Unit = {
    assertTrue(Paths.get("").startsWith(Paths.get("")))
    assertTrue(Paths.get("foo").startsWith(Paths.get("foo")))
    assertTrue(Paths.get("foo/bar").startsWith(Paths.get("foo")))
    assertTrue(Paths.get("foo/bar/baz").startsWith(Paths.get("foo/bar")))
    assertFalse(Paths.get("foo").startsWith(Paths.get("bar")))
    assertFalse(Paths.get("foo/bar").startsWith(Paths.get("bar")))
    assertFalse(Paths.get("/").startsWith(Paths.get("")))
    assertFalse(Paths.get("x:/").startsWith(Paths.get("")))
    assertFalse(Paths.get("").startsWith(Paths.get("/")))
    assertFalse(Paths.get("foo").startsWith(Paths.get("")))
    assertTrue(Paths.get("/foo").startsWith(Paths.get("/")))
    assertTrue(Paths.get("x:/foo").startsWith(Paths.get("x:/")))
    assertTrue(Paths.get("/foo/bar").startsWith(Paths.get("/foo")))
    assertTrue(Paths.get("x:/foo/bar").startsWith(Paths.get("x:/foo")))
    assertTrue(Paths.get("/").startsWith(Paths.get("/")))
    assertFalse(Paths.get("x:/").startsWith(Paths.get("x:")))
    assertTrue(Paths.get("x:/").startsWith(Paths.get("x:\\")))
    assertFalse(Paths.get("/").startsWith("/foo"))
    assertFalse(Paths.get("x:/").startsWith("x:/foo"))
  }

  @Test def normalizeRedundantNames(): Unit =
    for ((path, expected) <- Seq(
          "a/b/c/../d" -> "a\\b\\d",
          "." -> "",
          "/." -> "\\",
          "../a/.." -> "..",
          "../a/b/.." -> "..\\a",
          "../../a/../.." -> "..\\..\\..",
          "a/../../b" -> "..\\b",
          "/../a/b/.." -> "\\a"
        ))
      assertEquals(path, expected, Paths.get(path).normalize().toString)

  @Test def relativizeRedundantNames(): Unit = {
    for ((base, target, expected) <- Seq(
          ("x:/a/./b", "x:/a/./b/c/../d", "d"),
          ("x:/a/b", "x:/a/./b/c", "c"),
          ("x:/a/b", "x:/a/b/c/../d", "d"),
          ("x:/", "x:/a/../b", "b"),
          ("a", "a/b/..", ""),
          ("a/.", "a/b", "b"),
          ("a/../..", "../a", "a"),
          ("../a", "../../b", "..\\..\\b"),
          ("a/b", "", "..\\.."),
          ("", "./a", ".\\a"),
          (".", "a/./b", "a\\b"),
          ("A/./b", "a/B/../c", "..\\c")
        ))
      assertEquals(
        s"$base to $target",
        expected,
        Paths.get(base).relativize(Paths.get(target)).toString
      )
    for ((base, target) <- Seq(".." -> "a", "../a" -> "b", "a/../.." -> ""))
      assertThrows(
        s"$base to $target",
        classOf[IllegalArgumentException],
        Paths.get(base).relativize(Paths.get(target))
      )
  }

  @Test def pathRelativize(): Unit = {
    assertEquals("#1", "", Paths.get("").relativize(Paths.get("")).toString)
    assertEquals(
      "#2",
      "bar",
      Paths.get("foo").relativize(Paths.get("foo/bar")).toString
    )
    assertEquals(
      "#3",
      "..",
      Paths.get("foo/bar").relativize(Paths.get("foo")).toString
    )
    assertEquals(
      "#4",
      "..\\bar",
      Paths.get("foo").relativize(Paths.get("bar")).toString
    )
    assertEquals(
      "#5",
      "..\\baz",
      Paths
        .get("foo/bar")
        .relativize(Paths.get("foo/baz"))
        .toString
    )
    if (org.scalanative.testsuite.utils.Platform.executingInJVMOnJDK8OrLower) {
      // TODO Java 8-
//      assertEquals(
//        "#6-JVM8",
//        "..\\foo",
//        Paths.get("").relativize(Paths.get("foo")).toString
//      )
    } else {
      assertEquals(
        "#6",
        "foo",
        Paths.get("").relativize(Paths.get("foo")).toString
      )
    }
    if (org.scalanative.testsuite.utils.Platform.executingInJVMOnJDK8OrLower) {
      // TODO Java 8-
//      assertEquals(
//        "#7-JVM8",
//        "..\\..\\..\\bar",
//        Paths
//          .get("foo/../bar")
//          .relativize(Paths.get("bar"))
//          .toString
//      )
    } else {
      assertEquals(
        "#7",
        "",
        Paths
          .get("foo/../bar")
          .relativize(Paths.get("bar"))
          .toString
      )
    }
    assertEquals(
      "#8",
      "..\\foo",
      Paths
        .get("bar")
        .relativize(Paths.get("bar/../foo"))
        .toString
    )
    assertThrows(
      "#9",
      classOf[IllegalArgumentException],
      assertEquals("", Paths.get("/").relativize(Paths.get("")).toString)
    )
    assertEquals("#10", "", Paths.get("/").relativize(Paths.get("/")).toString)
    assertEquals(
      "#11",
      "",
      Paths.get("x:/").relativize(Paths.get("x:/")).toString
    )
    assertEquals(
      "#12",
      "bar",
      Paths.get("/foo").relativize(Paths.get("/foo/bar")).toString
    )
    assertEquals(
      "#13",
      "bar",
      Paths.get("x:/foo").relativize(Paths.get("x:/foo/bar")).toString
    )
    assertEquals(
      "#14",
      "..",
      Paths.get("/foo/bar").relativize(Paths.get("/foo")).toString
    )
    assertEquals(
      "#15",
      "..",
      Paths.get("x:/foo/bar").relativize(Paths.get("x:/foo")).toString
    )
    assertEquals(
      "#17",
      "..\\bar",
      Paths.get("/foo").relativize(Paths.get("/bar")).toString
    )
    assertEquals(
      "#18",
      "..\\bar",
      Paths.get("x:/foo").relativize(Paths.get("x:/bar")).toString
    )
    assertEquals(
      "#19",
      "..\\baz",
      Paths
        .get("/foo/bar")
        .relativize(Paths.get("/foo/baz"))
        .toString
    )
    assertEquals(
      "#20",
      "..\\baz",
      Paths
        .get("x:/foo/bar")
        .relativize(Paths.get("x:/foo/baz"))
        .toString
    )
    assertEquals(
      "#21",
      "foo",
      Paths.get("/").relativize(Paths.get("/foo")).toString
    )
    if (org.scalanative.testsuite.utils.Platform.executingInJVMOnJDK8OrLower) {
      // TODO Java 8-
//      assertEquals(
//        "#22-JVM8",
//        "..\\..\\..\\bar",
//        Paths
//          .get("/foo/../bar")
//          .relativize(Paths.get("/bar"))
//          .toString
//      )
    } else {
      assertEquals(
        "#22",
        "",
        Paths
          .get("/foo/../bar")
          .relativize(Paths.get("/bar"))
          .toString
      )
    }
    if (org.scalanative.testsuite.utils.Platform.executingInJVMOnJDK8OrLower) {
      // TODO Java 8-
//      assertEquals(
//        "#23-JVM8",
//        "..\\..\\..\\bar",
//        Paths
//          .get("x:/foo/../bar")
//          .relativize(Paths.get("x:/bar"))
//          .toString
//      )
    } else {
      assertEquals(
        "#24",
        "",
        Paths
          .get("x:/foo/../bar")
          .relativize(Paths.get("x:/bar"))
          .toString
      )
    }
    assertEquals(
      "#25",
      "..\\foo",
      Paths
        .get("/bar")
        .relativize(Paths.get("/bar/../foo"))
        .toString
    )
    assertEquals(
      "#26",
      "..\\foo",
      Paths
        .get("x:/bar")
        .relativize(Paths.get("x:/bar/../foo"))
        .toString
    )
    assertEquals(
      "#27",
      "b\\c.jar",
      Paths
        .get("C:\\a")
        .relativize(Paths.get("C:\\a\\b\\c.jar"))
        .toString
    )
    assertThrows(
      "#28",
      classOf[IllegalArgumentException],
      Paths.get("x:/a").relativize(Paths.get("y:/b"))
    )
  }

  @Test def pathResolve(): Unit = {
    assertEquals("", Paths.get("").resolve(Paths.get("")).toString)
    assertEquals("\\", Paths.get("/").resolve(Paths.get("")).toString)
    assertEquals("x:\\", Paths.get("x:/").resolve(Paths.get("")).toString)
    assertEquals(
      "foo\\foo\\bar",
      Paths.get("foo").resolve(Paths.get("foo/bar")).toString
    )
    assertEquals(
      "foo\\bar\\foo",
      Paths.get("foo/bar").resolve(Paths.get("foo")).toString
    )
    assertEquals(
      "foo\\bar",
      Paths.get("foo").resolve(Paths.get("bar")).toString
    )
    assertEquals(
      "foo\\bar\\foo\\baz",
      Paths
        .get("foo/bar")
        .resolve(Paths.get("foo/baz"))
        .toString
    )
    assertEquals("foo", Paths.get("").resolve(Paths.get("foo")).toString)
    assertEquals(
      "foo\\..\\bar\\bar",
      Paths
        .get("foo/../bar")
        .resolve(Paths.get("bar"))
        .toString
    )

    assertEquals("\\", Paths.get("/").resolve(Paths.get("/")).toString)
    assertEquals("x:\\", Paths.get("x:/").resolve(Paths.get("x:/")).toString)
    assertEquals(
      "\\foo\\bar",
      Paths.get("/foo").resolve(Paths.get("/foo/bar")).toString
    )
    assertEquals(
      "x:\\foo\\bar",
      Paths.get("x:/foo").resolve(Paths.get("x:/foo/bar")).toString
    )
    assertEquals(
      "\\foo",
      Paths.get("/foo/bar").resolve(Paths.get("/foo")).toString
    )
    assertEquals(
      "x:\\foo",
      Paths.get("x:/foo/bar").resolve(Paths.get("x:/foo")).toString
    )
    assertEquals("\\bar", Paths.get("/foo").resolve(Paths.get("/bar")).toString)
    assertEquals(
      "x:\\bar",
      Paths.get("x:/foo").resolve(Paths.get("x:/bar")).toString
    )
    assertEquals(
      "\\foo\\baz",
      Paths.get("/foo/bar").resolve(Paths.get("/foo/baz")).toString
    )
    assertEquals(
      "x:\\foo\\baz",
      Paths
        .get("x:/foo/bar")
        .resolve(Paths.get("x:/foo/baz"))
        .toString
    )

    assertEquals("\\foo", Paths.get("/").resolve(Paths.get("/foo")).toString)
    assertEquals(
      "x:\\foo",
      Paths.get("x:/").resolve(Paths.get("x:/foo")).toString
    )
    assertEquals(
      "\\bar",
      Paths.get("/foo/../bar").resolve(Paths.get("/bar")).toString
    )
    assertEquals(
      "x:\\bar",
      Paths.get("x:/foo/../bar").resolve(Paths.get("x:/bar")).toString
    )

    assertEquals("x:\\bar", Paths.get("x:/foo").resolve("/bar").toString)
    assertEquals("x:\\bar", Paths.get("x:foo").resolve("/bar").toString)
    assertEquals("\\bar", Paths.get("foo").resolve("/bar").toString)
    assertEquals("\\bar", Paths.get("").resolve("/bar").toString)
    assertEquals("x:\\", Paths.get("x:").resolve("/").toString)
    assertEquals("x:\\foo\\bar", Paths.get("x:/foo").resolve("X:bar").toString)
    assertEquals("y:bar", Paths.get("x:/foo").resolve("y:bar").toString)
    assertEquals("x:bar", Paths.get("x:foo").resolve("x:bar").toString)
    assertEquals("x:bar", Paths.get("foo").resolve("x:bar").toString)
    assertEquals("x:bar", Paths.get("/foo").resolve("x:bar").toString)
    assertEquals("x:", Paths.get("/").resolve("x:").toString)
    assertEquals("x:\\foo", Paths.get("x:/foo").resolve("").toString)
  }

  @Test def pathResolveSibling(): Unit = {
    assertEquals("", Paths.get("").resolveSibling(Paths.get("")).toString)
    assertEquals("", Paths.get("/").resolveSibling(Paths.get("")).toString)
    assertEquals("", Paths.get("x:/").resolveSibling(Paths.get("")).toString)
    assertEquals(
      "foo\\bar",
      Paths
        .get("foo")
        .resolveSibling(Paths.get("foo/bar"))
        .toString
    )
    assertEquals(
      "foo\\foo",
      Paths
        .get("foo/bar")
        .resolveSibling(Paths.get("foo"))
        .toString
    )
    assertEquals(
      "bar",
      Paths.get("foo").resolveSibling(Paths.get("bar")).toString
    )
    assertEquals(
      "foo\\foo\\baz",
      Paths
        .get("foo/bar")
        .resolveSibling(Paths.get("foo/baz"))
        .toString
    )
    assertEquals("foo", Paths.get("").resolveSibling(Paths.get("foo")).toString)
    assertEquals(
      "foo\\..\\bar",
      Paths
        .get("foo/../bar")
        .resolveSibling(Paths.get("bar"))
        .toString
    )

    assertEquals("\\", Paths.get("/").resolveSibling(Paths.get("/")).toString)
    assertEquals(
      "x:\\",
      Paths.get("x:/").resolveSibling(Paths.get("x:/")).toString
    )
    assertEquals(
      "\\foo\\bar",
      Paths
        .get("/foo")
        .resolveSibling(Paths.get("/foo/bar"))
        .toString
    )
    assertEquals(
      "x:\\foo\\bar",
      Paths
        .get("x:/foo")
        .resolveSibling(Paths.get("x:/foo/bar"))
        .toString
    )
    assertEquals(
      "\\foo",
      Paths.get("/foo/bar").resolveSibling(Paths.get("/foo")).toString
    )
    assertEquals(
      "x:\\foo",
      Paths
        .get("x:/foo/bar")
        .resolveSibling(Paths.get("x:/foo"))
        .toString
    )
    assertEquals(
      "\\bar",
      Paths.get("/foo").resolveSibling(Paths.get("/bar")).toString
    )
    assertEquals(
      "x:\\bar",
      Paths.get("x:/foo").resolveSibling(Paths.get("x:/bar")).toString
    )
    assertEquals(
      "\\foo\\baz",
      Paths.get("/foo/bar").resolveSibling(Paths.get("/foo/baz")).toString
    )
    assertEquals(
      "x:\\foo\\baz",
      Paths
        .get("x:/foo/bar")
        .resolveSibling(Paths.get("x:/foo/baz"))
        .toString
    )
    assertEquals(
      "\\foo",
      Paths.get("/").resolveSibling(Paths.get("/foo")).toString
    )
    assertEquals(
      "x:\\foo",
      Paths.get("x:/").resolveSibling(Paths.get("x:/foo")).toString
    )
    assertEquals(
      "\\bar",
      Paths.get("/foo/../bar").resolveSibling(Paths.get("/bar")).toString
    )
    assertEquals(
      "x:\\baz",
      Paths.get("x:/foo/bar").resolveSibling(Paths.get("/baz")).toString
    )
    assertEquals(
      "x:\\bar",
      Paths
        .get("x:/foo/../bar")
        .resolveSibling(Paths.get("x:/bar"))
        .toString
    )
  }

  @Test def pathEquals(): Unit = {
    assertTrue(Paths.get("") == Paths.get(""))
    assertTrue(Paths.get("x:////") == Paths.get("x:\\"))
    assertTrue(Paths.get("/.") != Paths.get("\\"))
    assertTrue(Paths.get("x:/.") != Paths.get("x:\\"))
  }

  @Test def pathToUri(): Unit = {
    // "file:///..." (three slashes: empty authority), not "file:/..."
    val expected = "file:///X:/foo/bar"
    val forwardSlashed = Paths.get("X:/foo/bar").toUri()
    val backSlashed = Paths.get("X:\\foo\\bar").toUri()

    assertEquals(expected, forwardSlashed.toString)
    assertEquals(expected, backSlashed.toString)
    assertEquals("file", forwardSlashed.getScheme)
    assertEquals(null, forwardSlashed.getAuthority)
    assertEquals("/X:/foo/bar", forwardSlashed.getPath)
  }
}
