package scala.tools.partest.scalanative

import java.io.File
import java.nio.file.{Path, Paths}

import scala.scalanative.build

/** Options of the Scala 3 compiler tests, read from the
 *  `scalanative.partest.<name>` system properties. The build sets the ones
 *  describing the environment, others can be passed to the tests, e.g.
 *  `testOnly -- -Dscalanative.partest.mode=release-fast`
 */
object PartestOptions {
  private def property(name: String): Option[String] =
    sys.props.get(s"scalanative.partest.$name").map(_.trim).filter(_.nonEmpty)

  private def required(name: String): String =
    property(name).getOrElse(
      throw new IllegalStateException(
        s"Missing system property scalanative.partest.$name, it should be set by the build"
      )
    )

  /** Which tests should be executed */
  enum Selection {
    case Allowlisted, Denylisted, All
  }

  // Set by the build
  val scalaVersion: String = required("scalaVersion")
  val compilerPlugin: String = required("compilerPlugin")
  val workDir: Path = Paths.get(required("workDir"))
  val nativeClasspath: List[Path] =
    required("nativeCp").split(File.pathSeparatorChar).toList.map(Paths.get(_))

  // Set by the user
  val selection: Selection = property("selection")
    .fold(Selection.Allowlisted) { name =>
      Selection.values
        .find(_.toString.equalsIgnoreCase(name))
        .getOrElse(
          throw new IllegalArgumentException(
            s"Unknown tests selection '$name', expected one of: ${Selection.values.mkString(", ").toLowerCase}"
          )
        )
    }

  /** Number of programs linked and executed at the same time */
  val parallelism: Int = property("parallelism").map(_.toInt).getOrElse {
    val heapGBs = Runtime.getRuntime().maxMemory() / (1024L * 1024 * 1024)
    Runtime.getRuntime().availableProcessors().min(heapGBs.toInt).max(1)
  }
  require(parallelism > 0, s"parallelism must be positive, got $parallelism")

  val timeoutSeconds: Int = property("timeout").fold(60)(_.toInt)
  val optimize: Boolean =
    property("optimize").fold(build.Discover.optimize())(_.toBoolean)
  val mode: build.Mode =
    property("mode").fold(build.Discover.mode())(build.Mode(_))
  val gc: build.GC = property("gc").fold(build.Discover.GC())(build.GC(_))
  val lto: build.LTO = property("lto").fold(build.Discover.LTO())(build.LTO(_))

  def show: String =
    s"""|Scala Native options are:
        |- version:        ${scala.scalanative.nir.Versions.current}
        |- Scala version:  $scalaVersion
        |- optimized:      $optimize
        |- mode:           ${mode.name}
        |- gc:             ${gc.name}
        |- lto:            ${lto.name}
        |- tests:          ${selection.toString.toLowerCase}
        |- parallelism:    $parallelism
        |""".stripMargin
}
