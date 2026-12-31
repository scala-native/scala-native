package org.scalanative.testsuite.javalib.nio.file

import java.net.URI
import java.nio.file._

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform.{
  executingInJVM, executingInJVMOnLowerThanJDK
}

import ZipTestArchive._

/* Paths of a zip file system. The expected values are the ones JDK 27 shows
 * for the archive of `standardEntries`.
 */
class ZipPathTest {

  /* `uri` is the entry of `toUri` and, if `exists`, the real path.
   * isAbsolute, getRoot and toAbsolutePath follow from `str`.
   */
  private case class P(
      input: String,
      str: String,
      fileName: String,
      parent: String,
      nameCount: Int,
      normalized: String,
      uri: String,
      exists: Boolean = true
  )

  // Older JDKs return null
  private val emptyPathFileName =
    if (executingInJVMOnLowerThanJDK(27)) null else ""

  private val pathCases = Seq(
    P("", "", emptyPathFileName, null, 1, "", "/"),
    P("/", "/", null, null, 0, "/", "/"),
    P("a", "a", "a", null, 1, "a", "/a"),
    P("/a", "/a", "a", "/", 1, "/a", "/a"),
    P("a/b", "a/b", "b", "a", 2, "a/b", "/a/b"),
    P("/a/b", "/a/b", "b", "/a", 2, "/a/b", "/a/b"),
    P("a/", "a", "a", null, 1, "a", "/a"),
    P("//a//b//", "/a/b", "b", "/a", 2, "/a/b", "/a/b"),
    P("a\\b", "a/b", "b", "a", 2, "a/b", "/a/b"),
    P(".", ".", ".", null, 1, "", "/"),
    P("..", "..", "..", null, 1, "..", "/"),
    P("/..", "/..", "..", "/", 1, "/", "/"),
    P("/../a", "/../a", "a", "/..", 2, "/a", "/a"),
    P("a/../b", "a/../b", "b", "a/..", 3, "b", "/b", exists = false),
    P("a/./b", "a/./b", "b", "a/.", 3, "a/b", "/a/b"),
    P("../a", "../a", "a", "..", 2, "../a", "/a"),
    P("a/..", "a/..", "..", "a", 2, "", "/"),
    P("/a/b/../../..", "/a/b/../../..", "..", "/a/b/../..", 5, "/", "/"),
    P("./a", "./a", "a", ".", 2, "a", "/a"),
    P("a/b/c.txt", "a/b/c.txt", "c.txt", "a/b", 3, "a/b/c.txt", "/a/b/c.txt")
  )

  private def str(p: Path): String = if (p == null) null else p.toString

  @Test def pathAccessors(): Unit = withZipFs(standardEntries) { fs =>
    val archiveUri = fs.getPath("/").toUri().toString.stripSuffix("!/")
    assertTrue(archiveUri, archiveUri.startsWith("jar:file:"))
    pathCases.foreach { c =>
      val p = fs.getPath(c.input)
      val ctx = s"path '${c.input}'"
      val abs = c.str.startsWith("/")
      assertEquals(ctx, c.str, p.toString)
      assertEquals(ctx, abs, p.isAbsolute())
      assertEquals(ctx, if (abs) "/" else null, str(p.getRoot()))
      assertEquals(ctx, c.fileName, str(p.getFileName()))
      assertEquals(ctx, c.parent, str(p.getParent()))
      assertEquals(ctx, c.nameCount, p.getNameCount())
      assertEquals(ctx, c.normalized, p.normalize().toString)
      val toAbs = if (abs) c.str else "/" + c.str
      assertEquals(ctx, toAbs, p.toAbsolutePath().toString)
      assertEquals(ctx, archiveUri + "!" + c.uri, p.toUri().toString)
      if (c.exists) assertEquals(ctx, c.uri, p.toRealPath().toString)
      else noSuchFile(p.toRealPath())
      assertEquals(ctx, c.exists, Files.exists(p))
      val isDir = c.exists && !c.str.endsWith(".txt")
      assertEquals(ctx, isDir, Files.isDirectory(p))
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
        illegalArgument(a.relativize(b))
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
      def p(s: String) = fs.getPath(s)
      assertTrue(p("a/b/c").startsWith("a/b"))
      assertTrue(p("a/b/c").startsWith("a/b/"))
      assertFalse(p("/a/b").startsWith("a"))
      assertFalse(p("a/b").startsWith("/a"))
      assertTrue(p("a/bc").endsWith("bc"))
      assertTrue(p("/a/bc").endsWith("/a/bc"))
      assertFalse(p("/a/bc").endsWith("/bc"))
    }

  @Test def nameElementsAndJoining(): Unit = withZipFs(standardEntries) { fs =>
    val p = fs.getPath("/a/b/c.txt")
    assertEquals("a", p.subpath(0, 1).toString)
    assertEquals("b/c.txt", p.subpath(1, 3).toString)
    assertFalse(p.subpath(0, 3).isAbsolute())
    assertEquals("c.txt", p.getName(2).toString)
    assertEquals("a", p.getName(0).toString)
    assertEquals("", fs.getPath("").getName(0).toString)
    illegalArgument(p.subpath(1, 1))
    illegalArgument(p.subpath(2, 1))
    illegalArgument(p.subpath(-1, 1))
    illegalArgument(p.subpath(0, 4))
    illegalArgument(p.getName(3))
    illegalArgument(p.getName(-1))
    illegalArgument(fs.getPath("/").getName(0))

    val names = new java.util.ArrayList[String]()
    p.iterator().forEachRemaining(n => names.add(n.toString))
    assertEquals(javaList("a", "b", "c.txt"), names)
    assertFalse(fs.getPath("/").iterator().hasNext())

    assertEquals("a/b/c", fs.getPath("a", "b", "c").toString)
    assertEquals("a", fs.getPath("", "a").toString)
    assertEquals("/a", fs.getPath("/", "a").toString)
    assertEquals("a/b", fs.getPath("a", "", "b").toString)
    assertEquals("/a/b", fs.getPath("/a/", "/b/").toString)
  }

  @Test def equalityAndOtherFileSystems(): Unit =
    withZipFs(standardEntries) { fs =>
      assertEquals(fs.getPath("/a/b"), fs.getPath("/a//b/"))
      assertEquals(
        fs.getPath("/a/b").hashCode(),
        fs.getPath("/a//b/").hashCode()
      )
      assertNotEquals(fs.getPath("/a/b"), fs.getPath("a/b"))
      assertNotEquals(fs.getPath("a/b"), fs.getPath("a/./b"))
      assertFalse(fs.getPath("/a").equals("/a"))

      val p = fs.getPath("/a/b/c.txt")
      assertFalse(p.equals(Paths.get("/a/b/c.txt")))
      def mismatch(op: => Any) =
        assertThrows(classOf[ProviderMismatchException], op)
      mismatch(p.resolve(Paths.get("x")))
      mismatch(p.relativize(Paths.get("/x")))
      mismatch(p.compareTo(Paths.get("/a")))
      assertFalse(p.startsWith(Paths.get("/a")))
      assertFalse(p.endsWith(Paths.get("c.txt")))
      assertFalse(Files.isSameFile(p, Paths.get("/a/b/c.txt")))
    }

  @Test def toUriRoundTrip(): Unit = withArchive(standardEntries) { archive =>
    // A file system opened by URI resolves the URIs of its paths
    val byUri = FileSystems.newFileSystem(jarUri(archive), env())
    try {
      assertEquals("jar", byUri.getPath("/").toUri().getScheme())
      Seq("/a/b/c.txt", "/a b/c", "/x#y?z%w[1]!q", "/\u00e9t\u00e9/\u4e2d", "/")
        .foreach { name =>
          val p = byUri.getPath(name)
          val back = Paths.get(p.toUri())
          assertSame(name, byUri, back.getFileSystem())
          assertEquals(name, p, back)
        }
      def uriOf(s: String) = byUri.getPath(s).toUri().toString
      assertTrue(uriOf("/a b/c").endsWith("!/a%20b/c"))
      assertTrue(uriOf("/x#y%z").endsWith("!/x%23y%25z"))
      // The URI of the normalized absolute path
      assertTrue(uriOf("a/../b").endsWith("!/b"))
      // Entry names are decoded
      val encoded = URI.create(jarUri(archive).toString + "!/a%20b/c")
      assertEquals("/a b/c", Paths.get(encoded).toString)
    } finally byUri.close()
  }

  @Test def unsupportedOperations(): Unit = withZipFs(standardEntries) { fs =>
    unsupported(fs.getPath("/a/b/c.txt").toFile())
    // A watch service of no file system at all
    val watcher = new WatchService {
      def close(): Unit = ()
      def poll(): WatchKey = null
      def poll(timeout: Long, unit: java.util.concurrent.TimeUnit): WatchKey =
        null
      def take(): WatchKey = null
    }
    // JDK 21: ProviderMismatchException, the watcher is of another provider
    throwsOneOf(
      classOf[UnsupportedOperationException],
      classOf[ProviderMismatchException]
    )(fs.getPath("/").register(watcher, StandardWatchEventKinds.ENTRY_CREATE))
  }
}
