package org.scalanative.testsuite.javalib.nio.file

import java.net.URI
import java.nio.file._

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform.executingInJVM

import ZipTestArchive._

/* R2: paths of a zip file system. The expected values are the ones JDK 21
 * shows for the archive of `standardEntries`.
 */
class ZipPathTest {

  private case class PathCase(
      input: String,
      str: String,
      abs: Boolean,
      root: String,
      fileName: String,
      parent: String,
      nameCount: Int,
      normalized: String,
      toAbs: String,
      uriEntry: String,
      real: String, // null: NoSuchFileException
      exists: Boolean,
      isDir: Boolean
  )

  private val pathCases = Seq(
    PathCase("", "", false, null, null, null, 1, "", "/", "/", "/", true, true),
    PathCase(
      "/",
      "/",
      true,
      "/",
      null,
      null,
      0,
      "/",
      "/",
      "/",
      "/",
      true,
      true
    ),
    PathCase(
      "a",
      "a",
      false,
      null,
      "a",
      null,
      1,
      "a",
      "/a",
      "/a",
      "/a",
      true,
      true
    ),
    PathCase(
      "/a",
      "/a",
      true,
      "/",
      "a",
      "/",
      1,
      "/a",
      "/a",
      "/a",
      "/a",
      true,
      true
    ),
    PathCase(
      "a/b",
      "a/b",
      false,
      null,
      "b",
      "a",
      2,
      "a/b",
      "/a/b",
      "/a/b",
      "/a/b",
      true,
      true
    ),
    PathCase(
      "/a/b",
      "/a/b",
      true,
      "/",
      "b",
      "/a",
      2,
      "/a/b",
      "/a/b",
      "/a/b",
      "/a/b",
      true,
      true
    ),
    PathCase(
      "a/",
      "a",
      false,
      null,
      "a",
      null,
      1,
      "a",
      "/a",
      "/a",
      "/a",
      true,
      true
    ),
    PathCase(
      "//a//b//",
      "/a/b",
      true,
      "/",
      "b",
      "/a",
      2,
      "/a/b",
      "/a/b",
      "/a/b",
      "/a/b",
      true,
      true
    ),
    PathCase(
      "a\\b",
      "a/b",
      false,
      null,
      "b",
      "a",
      2,
      "a/b",
      "/a/b",
      "/a/b",
      "/a/b",
      true,
      true
    ),
    PathCase(
      ".",
      ".",
      false,
      null,
      ".",
      null,
      1,
      "",
      "/.",
      "/",
      "/",
      true,
      true
    ),
    PathCase(
      "..",
      "..",
      false,
      null,
      "..",
      null,
      1,
      "..",
      "/..",
      "/",
      "/",
      true,
      true
    ),
    PathCase(
      "/..",
      "/..",
      true,
      "/",
      "..",
      "/",
      1,
      "/",
      "/..",
      "/",
      "/",
      true,
      true
    ),
    PathCase(
      "/../a",
      "/../a",
      true,
      "/",
      "a",
      "/..",
      2,
      "/a",
      "/../a",
      "/a",
      "/a",
      true,
      true
    ),
    PathCase(
      "a/../b",
      "a/../b",
      false,
      null,
      "b",
      "a/..",
      3,
      "b",
      "/a/../b",
      "/b",
      null,
      false,
      false
    ),
    PathCase(
      "a/./b",
      "a/./b",
      false,
      null,
      "b",
      "a/.",
      3,
      "a/b",
      "/a/./b",
      "/a/b",
      "/a/b",
      true,
      true
    ),
    PathCase(
      "../a",
      "../a",
      false,
      null,
      "a",
      "..",
      2,
      "../a",
      "/../a",
      "/a",
      "/a",
      true,
      true
    ),
    PathCase(
      "a/..",
      "a/..",
      false,
      null,
      "..",
      "a",
      2,
      "",
      "/a/..",
      "/",
      "/",
      true,
      true
    ),
    PathCase(
      "/a/b/../../..",
      "/a/b/../../..",
      true,
      "/",
      "..",
      "/a/b/../..",
      5,
      "/",
      "/a/b/../../..",
      "/",
      "/",
      true,
      true
    ),
    PathCase(
      "./a",
      "./a",
      false,
      null,
      "a",
      ".",
      2,
      "a",
      "/./a",
      "/a",
      "/a",
      true,
      true
    ),
    PathCase(
      "a/b/c.txt",
      "a/b/c.txt",
      false,
      null,
      "c.txt",
      "a/b",
      3,
      "a/b/c.txt",
      "/a/b/c.txt",
      "/a/b/c.txt",
      "/a/b/c.txt",
      true,
      false
    )
  )

  private def str(p: Path): String = if (p == null) null else p.toString

  @Test def pathAccessors(): Unit = withZipFs(standardEntries) { fs =>
    val archiveUri = fs.getPath("/").toUri().toString.stripSuffix("!/")
    assertTrue(archiveUri, archiveUri.startsWith("jar:file:"))
    pathCases.foreach { c =>
      val p = fs.getPath(c.input)
      val ctx = s"path '${c.input}'"
      assertEquals(ctx, c.str, p.toString)
      assertEquals(ctx, c.abs, p.isAbsolute())
      assertEquals(ctx, c.root, str(p.getRoot()))
      assertEquals(ctx, c.fileName, str(p.getFileName()))
      assertEquals(ctx, c.parent, str(p.getParent()))
      assertEquals(ctx, c.nameCount, p.getNameCount())
      assertEquals(ctx, c.normalized, p.normalize().toString)
      assertEquals(ctx, c.toAbs, p.toAbsolutePath().toString)
      assertEquals(ctx, archiveUri + "!" + c.uriEntry, p.toUri().toString)
      if (c.real == null)
        assertThrows(classOf[NoSuchFileException], p.toRealPath())
      else assertEquals(ctx, c.real, p.toRealPath().toString)
      assertEquals(ctx, c.exists, Files.exists(p))
      assertEquals(ctx, c.isDir, Files.isDirectory(p))
      assertSame(ctx, fs, p.getFileSystem())
    }
  }

  private case class PairCase(
      a: String,
      b: String,
      resolve: String,
      sibling: String,
      relativize: String, // null: IllegalArgumentException
      startsWith: Option[Boolean], // None: see emptyPathStartsWith
      endsWith: Boolean,
      cmp: Int
  )

  private val pairCases = Seq(
    PairCase("a", "b", "a/b", "b", "../b", Some(false), false, -1),
    PairCase("/a", "b", "/a/b", "/b", null, Some(false), false, -1),
    PairCase("a", "/b", "/b", "/b", null, Some(false), false, 1),
    PairCase("", "b", "b", "b", "b", Some(false), false, -1),
    PairCase("a", "", "a", "", "..", None, false, 1),
    PairCase("/", "b", "/b", "b", null, Some(false), false, -1),
    PairCase("/a/b", "/a/c", "/a/c", "/a/c", "../c", Some(false), false, -1),
    PairCase(
      "a/b",
      "a/b/c/d",
      "a/b/a/b/c/d",
      "a/a/b/c/d",
      "c/d",
      Some(false),
      false,
      -1
    ),
    PairCase("a/b/c", "a", "a/b/c/a", "a/b/a", "../..", Some(true), false, 1),
    PairCase("/a", "/a", "/a", "/a", "", Some(true), true, 0),
    PairCase("", "a", "a", "a", "a", Some(false), false, -1),
    PairCase("/a/b", "/", "/", "/", "../..", Some(true), false, 1),
    PairCase("/", "/a/b", "/a/b", "/a/b", "a/b", Some(false), false, -1),
    PairCase(
      "a/b",
      "c/d",
      "a/b/c/d",
      "a/c/d",
      "../../c/d",
      Some(false),
      false,
      -1
    ),
    PairCase("a/b", "b", "a/b/b", "a/b", "../../b", Some(false), true, -1),
    PairCase("/a/b", "a/b", "/a/b/a/b", "/a/a/b", null, Some(false), true, -1),
    PairCase("/a/b", "/a", "/a", "/a", "..", Some(true), false, 1),
    PairCase("a/b", "a", "a/b/a", "a/a", "..", Some(true), false, 1),
    PairCase("ab/c", "a", "ab/c/a", "ab/a", "../../a", Some(false), false, 1),
    PairCase("a/bc", "c", "a/bc/c", "a/c", "../../c", Some(false), false, -1)
  )

  @Test def binaryOperations(): Unit = withZipFs(standardEntries) { fs =>
    pairCases.foreach { c =>
      val a = fs.getPath(c.a)
      val b = fs.getPath(c.b)
      val ctx = s"'${c.a}' '${c.b}'"
      assertEquals(ctx, c.resolve, a.resolve(b).toString)
      assertEquals(ctx, c.resolve, a.resolve(c.b).toString)
      assertEquals(ctx, c.sibling, a.resolveSibling(b).toString)
      assertEquals(ctx, c.sibling, a.resolveSibling(c.b).toString)
      if (c.relativize == null)
        assertThrows(classOf[IllegalArgumentException], a.relativize(b))
      else {
        val rel = a.relativize(b)
        assertEquals(ctx, c.relativize, rel.toString)
        assertFalse(ctx, rel.isAbsolute())
      }
      c.startsWith.foreach { expected =>
        assertEquals(ctx, expected, a.startsWith(b))
        assertEquals(ctx, expected, a.startsWith(c.b))
      }
      assertEquals(ctx, c.endsWith, a.endsWith(b))
      assertEquals(ctx, c.endsWith, a.endsWith(c.b))
      assertEquals(ctx, c.cmp, Integer.signum(a.compareTo(b)))
      assertEquals(ctx, -c.cmp, Integer.signum(b.compareTo(a)))
      assertEquals(ctx, c.cmp == 0, a.equals(b))
      if (c.cmp == 0) assertEquals(ctx, a.hashCode(), b.hashCode())
    }
  }

  @Test def emptyPathStartsWith(): Unit = withZipFs(standardEntries) { fs =>
    // JDK 21 throws ArrayIndexOutOfBoundsException, which is a bug
    try assertFalse(fs.getPath("a").startsWith(fs.getPath("")))
    catch {
      case _: ArrayIndexOutOfBoundsException if executingInJVM => ()
    }
  }

  @Test def startsWithComparesNameElements(): Unit =
    withZipFs(standardEntries) { fs =>
      assertFalse(fs.getPath("ab/c").startsWith("a"))
      assertTrue(fs.getPath("a/b/c").startsWith("a/b"))
      assertTrue(fs.getPath("a/b/c").startsWith("a/b/"))
      assertFalse(fs.getPath("/a/b").startsWith("a"))
      assertFalse(fs.getPath("a/b").startsWith("/a"))
      assertTrue(fs.getPath("/a/b").startsWith("/"))
      assertFalse(fs.getPath("a/bc").endsWith("c"))
      assertTrue(fs.getPath("a/bc").endsWith("bc"))
      assertTrue(fs.getPath("/a/bc").endsWith("/a/bc"))
      assertFalse(fs.getPath("/a/bc").endsWith("/bc"))
    }

  @Test def nameElements(): Unit = withZipFs(standardEntries) { fs =>
    val p = fs.getPath("/a/b/c.txt")
    assertEquals("a", p.subpath(0, 1).toString)
    assertEquals("b/c.txt", p.subpath(1, 3).toString)
    assertFalse(p.subpath(0, 3).isAbsolute())
    assertEquals("c.txt", p.getName(2).toString)
    assertEquals("a", p.getName(0).toString)
    assertThrows(classOf[IllegalArgumentException], p.subpath(1, 1))
    assertThrows(classOf[IllegalArgumentException], p.subpath(2, 1))
    assertThrows(classOf[IllegalArgumentException], p.subpath(-1, 1))
    assertThrows(classOf[IllegalArgumentException], p.subpath(0, 4))
    assertThrows(classOf[IllegalArgumentException], p.getName(3))
    assertThrows(classOf[IllegalArgumentException], p.getName(-1))
    assertThrows(
      classOf[IllegalArgumentException],
      fs.getPath("/").getName(0)
    )
    assertEquals("", fs.getPath("").getName(0).toString)

    val names = new java.util.ArrayList[String]()
    p.iterator().forEachRemaining(n => names.add(n.toString))
    assertEquals(javaList("a", "b", "c.txt"), names)
    val rootNames = fs.getPath("/").iterator()
    assertFalse(rootNames.hasNext())
  }

  @Test def getPathJoinsElements(): Unit = withZipFs(standardEntries) { fs =>
    assertEquals("a/b/c", fs.getPath("a", "b", "c").toString)
    assertEquals("a", fs.getPath("", "a").toString)
    assertEquals("/a", fs.getPath("/", "a").toString)
    assertEquals("a/b", fs.getPath("a", "", "b").toString)
    assertEquals("/a/b", fs.getPath("/a/", "/b/").toString)
  }

  @Test def equalsAndHashCode(): Unit = withZipFs(standardEntries) { fs =>
    assertEquals(fs.getPath("/a/b"), fs.getPath("/a//b/"))
    assertEquals(fs.getPath("/a/b").hashCode(), fs.getPath("/a//b/").hashCode())
    assertNotEquals(fs.getPath("/a/b"), fs.getPath("a/b"))
    assertNotEquals(fs.getPath("a/b"), fs.getPath("a/./b"))
    assertFalse(fs.getPath("/a/b/c.txt").equals(Paths.get("/a/b/c.txt")))
    assertFalse(fs.getPath("/a").equals("/a"))
  }

  @Test def pathsOfOtherFileSystems(): Unit = withZipFs(standardEntries) { fs =>
    val p = fs.getPath("/a/b/c.txt")
    assertThrows(classOf[ProviderMismatchException], p.resolve(Paths.get("x")))
    assertThrows(
      classOf[ProviderMismatchException],
      p.relativize(Paths.get("/x"))
    )
    assertThrows(
      classOf[ProviderMismatchException],
      p.compareTo(Paths.get("/a"))
    )
    assertFalse(p.startsWith(Paths.get("/a")))
    assertFalse(p.endsWith(Paths.get("c.txt")))
    assertFalse(Files.isSameFile(p, Paths.get("/a/b/c.txt")))
  }

  @Test def toUriRoundTrip(): Unit = withZipFs(standardEntries) { fs =>
    withTempDir { dir =>
      val uri = fs.getPath("/").toUri()
      assertEquals("jar", uri.getScheme())
      // A file system opened by URI resolves the URIs of its paths
      val archive =
        Paths.get(URI.create(uri.getSchemeSpecificPart().stripSuffix("!/")))
      val byUri = FileSystems.newFileSystem(
        jarUri(archive),
        new java.util.HashMap[String, Object]()
      )
      try {
        Seq(
          "/a/b/c.txt",
          "/a b/c",
          "/x#y?z%w[1]!q",
          "/\u00e9t\u00e9/\u4e2d",
          "/"
        )
          .foreach { name =>
            val p = byUri.getPath(name)
            val back = Paths.get(p.toUri())
            assertSame(name, byUri, back.getFileSystem())
            assertEquals(name, p, back)
          }
        val spaced = byUri.getPath("/a b/c").toUri().toString
        assertTrue(spaced, spaced.endsWith("!/a%20b/c"))
        val special = byUri.getPath("/x#y%z").toUri().toString
        assertTrue(special, special.endsWith("!/x%23y%25z"))
        // Relative paths and dot elements: the URI of the normalized
        // absolute path
        assertTrue(byUri.getPath("a/../b").toUri().toString.endsWith("!/b"))
        // Entry names are decoded
        assertEquals(
          "/a b/c",
          Paths.get(URI.create(jarUri(archive).toString + "!/a%20b/c")).toString
        )
      } finally byUri.close()
    }
  }

  @Test def toFileIsUnsupported(): Unit = withZipFs(standardEntries) { fs =>
    assertThrows(
      classOf[UnsupportedOperationException],
      fs.getPath("/a/b/c.txt").toFile()
    )
  }

  @Test def registerIsUnsupported(): Unit = withZipFs(standardEntries) { fs =>
    // A watch service of no file system at all
    val watcher = new WatchService {
      def close(): Unit = ()
      def poll(): WatchKey = null
      def poll(timeout: Long, unit: java.util.concurrent.TimeUnit): WatchKey =
        null
      def take(): WatchKey = null
    }
    // JDK 21: ProviderMismatchException, the watcher is of another provider
    try {
      fs.getPath("/").register(watcher, StandardWatchEventKinds.ENTRY_CREATE)
      fail("expected an exception")
    } catch {
      case _: UnsupportedOperationException => ()
      case _: ProviderMismatchException     => ()
    }
  }

  @Test def toRealPathOfMissingThrows(): Unit = withZipFs(standardEntries) {
    fs =>
      assertThrows(
        classOf[NoSuchFileException],
        fs.getPath("/nope").toRealPath()
      )
      assertEquals(
        "/a/b/c.txt",
        fs.getPath("a/./b/c.txt").toRealPath().toString
      )
  }
}
