package scala.scalanative
package linker

import java.io.File
import java.nio.file.{Files, Path, Paths}

import scala.concurrent._
import scala.concurrent.duration._

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.build.BuildThreads.Implicits.global
import scala.scalanative.buildinfo.ScalaNativeBuildInfo
import scalanative.build.{Discover, Logger, ScalaNative}
import scalanative.util.Scope

trait ReachabilitySuite {

  def g(top: String): nir.Global.Top =
    nir.Global.Top(top)

  def g(top: String, sig: nir.Sig): nir.Global.Member =
    nir.Global.Member(nir.Global.Top(top), sig)

  private val MainMethodDependencies = Set(
    nir.Global.Top("java.lang.String"),
    nir.Global.Top("java.lang.CharSequence"),
    nir.Global.Top("java.lang.Comparable"),
    nir.Global.Top("java.io.Serializable"),
    nir.Global.Top("java.lang.constant.Constable"),
    nir.Global.Top("java.lang.constant.ConstantDesc"),
    // Array[String]
    nir.Global.Top("[Ljava.lang.String;"),
    nir.Global.Top("scala.scalanative.runtime.ObjectArray"),
    nir.Global.Top("scala.scalanative.runtime.Array"),
    nir.Global.Top("java.lang.Cloneable"),
    // Markers of String's traits, for covariant tests of Array[String]
    nir.Global.Top("#[Ljava.lang.CharSequence;"),
    nir.Global.Top("#[Ljava.lang.Comparable;"),
    nir.Global.Top("#[Ljava.io.Serializable;"),
    nir.Global.Top("#[Ljava.lang.constant.Constable;"),
    nir.Global.Top("#[Ljava.lang.constant.ConstantDesc;")
  )

  def testReachable(includeMainDeps: Boolean = true)(
      f: => (String, nir.Global, Seq[nir.Global])
  ) = {
    val (source, entry, expected) = f
    // When running reachability tests disable loading static constructors
    // ReachabilitySuite tests are designed to check that exactly given group
    // of symbols is reachable. By default we always try to load all static
    // constructrs - this mechanism is used by junit-plugin to mitigate lack
    // of reflection. We need to disable it, otherwise we would be swarmed
    // with definitions introduced by static constructors
    val reachStaticConstructorsKey =
      "scala.scalanative.linker.reachStaticConstructors"
    sys.props += reachStaticConstructorsKey -> false.toString()
    try {
      link(Seq(entry), Seq(source), entry.top.id) { res =>
        val left = res.defns.map(_.name).toSet
        val extraDeps = if (includeMainDeps) MainMethodDependencies else Nil
        val right = expected.toSet ++ extraDeps
        assertTrue("unavailable", res.isSuccessful)
        assertEquals("underapproximation", Set.empty, left -- right)
        assertEquals("overapproximation", Set.empty, right -- left)
      }
    } finally {
      sys.props -= reachStaticConstructorsKey
    }
  }

  /** Runs the linker using `driver` with `entry` as entry point on `sources`,
   *  and applies `fn` to the definitions.
   *
   *  @param entry
   *    The entry point for the linker.
   *  @param sources
   *    Map from file name to file content representing all the code to compile
   *    and link.
   *  @param driver
   *    Optional custom driver that defines the pipeline.
   *  @param fn
   *    A function to apply to the products of the compilation.
   *  @return
   *    The result of applying `fn` to the resulting definitions.
   */
  def link[T](
      entries: Seq[nir.Global],
      sources: Seq[String],
      mainClass: String
  )(f: ReachabilityAnalysis => T): T = {
    // Deleted once the scope has closed what it opened in the directory
    val outDir = Files.createTempDirectory("native-test-out")
    val sourceMap = sources.zipWithIndex.map {
      case (b, i) => (s"file$i.scala", b)
    }.toMap
    try
      NIRCompiler.withSourceDir(sourceMap) { sourcesDir =>
        Scope { implicit in =>
          val compiler = NIRCompiler.getCompiler(outDir)
          val files = compiler.compile(sourcesDir)
          val config = makeConfig(outDir, mainClass)
          val result = Link(config, entries)
          f(result)
        }
      }
    finally scalanative.build.IO.deleteRecursive(outDir)
  }

  private def makeClasspath(outDir: Path)(implicit in: Scope) = {
    val parts: Array[Path] =
      ScalaNativeBuildInfo.nativeRuntimeClasspath
        .split(File.pathSeparator)
        .map(Paths.get(_))

    parts :+ outDir
  }

  private def makeConfig(outDir: Path, mainClass: String)(implicit
      in: Scope
  ): build.Config = {
    val paths = makeClasspath(outDir)
    val default = build.Config.empty
    default
      .withBaseDir(outDir)
      .withClassPath(paths.toSeq)
      .withCompilerConfig {
        _.withClang(Discover.clang())
          .withClangPP(Discover.clangpp())
          .withTargetTriple("x86_64-unknown-unknown")
      }
      .withMainClass(Some(mainClass))
      .withLogger(Logger.nullLogger)
  }
}
