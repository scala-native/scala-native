package scala.scalanative
package linker

import java.nio.file.{Files, Path, StandardCopyOption}
import java.util.zip.{ZipEntry, ZipOutputStream}

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.build.{IO, Logger}
import scala.scalanative.util.Scope

class ClassPathTest {
  private val A = nir.Global.Top("A")
  private val B = nir.Global.Top("B")

  private def writeJar(jar: Path, source: String): Unit = {
    val outDir = Files.createTempDirectory("classpath-test-out")
    val temp = Files.createTempFile("classpath-test", ".jar")
    try {
      NIRCompiler.withSourceDir(Map("Sources.scala" -> source)) { sources =>
        NIRCompiler.getCompiler(outDir).compile(sources)
      }
      val out = new ZipOutputStream(Files.newOutputStream(temp))
      try
        outDir.toFile.listFiles().filter(_.getName.endsWith(".nir")).foreach {
          file =>
            out.putNextEntry(new ZipEntry(file.getName))
            out.write(Files.readAllBytes(file.toPath))
            out.closeEntry()
        }
      finally out.close()
      Files.move(temp, jar, StandardCopyOption.REPLACE_EXISTING)
    } finally {
      Files.deleteIfExists(temp)
      IO.deleteRecursive(outDir)
    }
  }

  private def withJar(source: String)(fn: Path => Unit): Unit = {
    val dir = Files.createTempDirectory("classpath-test")
    try {
      val jar = dir.resolve("lib.jar")
      writeJar(jar, source)
      fn(jar)
    } finally IO.deleteRecursive(dir)
  }

  private def open[T](path: Path)(fn: ClassPath => T): T =
    Scope { implicit in => fn(ClassPath.fromPath(path, Logger.nullLogger)) }

  private def load(path: Path, name: nir.Global.Top): Seq[nir.Defn] =
    open(path)(_.load(name)).getOrElse(
      throw new AssertionError(s"${name.show} not found in $path")
    )

  @Test def reusesClassesOfUnchangedJar(): Unit =
    withJar("class A; class B") { jar =>
      val first = load(jar, A)
      assertSame(first, load(jar, A))
      // Not loaded before the scope of the first use was closed
      assertTrue(load(jar, B).exists(_.name == B))
    }

  @Test def readsChangedJarAgain(): Unit =
    withJar("class A { def before = 1 }; class B") { jar =>
      def hasMethod(name: String) =
        load(jar, A).exists(_.name.show.contains(name))
      assertTrue(hasMethod("before"))

      writeJar(jar, "class A { def after = 1 }")
      assertTrue(hasMethod("after"))
      assertFalse(hasMethod("before"))
      assertFalse(open(jar)(_.contains(B)))
    }

  // On Windows a jar can't be replaced while it is open
  @Test def readsSingleVersionOfJarReplacedMeanwhile(): Unit =
    if (!scala.util.Properties.isWin)
      withJar("class A; class B { def before = 1 }") { jar =>
        load(jar, A)
        open(jar) { cp =>
          assertTrue(cp.load(A).isDefined)
          writeJar(jar, "class A; class B { def after = 1 }")
          assertTrue(cp.load(B).get.exists(_.name.show.contains("before")))
        }
        assertTrue(load(jar, B).exists(_.name.show.contains("after")))
      }

  // Sources are looked up by these paths, which must not depend on the platform
  @Test def pathsInJarAreRelative(): Unit =
    withJar("class A") { jar =>
      load(jar, A).foreach { defn =>
        val source = defn.pos.nirSource
        assertEquals(jar, source.directory)
        assertEquals(java.nio.file.Paths.get("A.nir"), source.path)
      }
    }

  @Test def readsJarBehindRedirectedLinkAgain(): Unit =
    if (!scala.util.Properties.isWin)
      withJar("class A") { first =>
        withJar("class B") { second =>
          Files.setLastModifiedTime(
            second,
            Files.getLastModifiedTime(first)
          )
          val link = first.resolveSibling("link.jar")
          Files.createSymbolicLink(link, first)
          assertTrue(open(link)(_.contains(A)))

          Files.delete(link)
          Files.createSymbolicLink(link, second)
          assertFalse(open(link)(_.contains(A)))
          assertTrue(open(link)(_.contains(B)))
        }
      }

  @Test def readsDirectoriesAgain(): Unit =
    withJar("class A") { jar =>
      val dir = jar.resolveSibling("classes")
      Files.createDirectory(dir)
      open(dir)(cp => assertFalse(cp.contains(A)))
      NIRCompiler.withSourceDir(Map("A.scala" -> "class A")) { sources =>
        NIRCompiler.getCompiler(dir).compile(sources)
      }
      open(dir)(cp => assertTrue(cp.contains(A)))
    }
}
