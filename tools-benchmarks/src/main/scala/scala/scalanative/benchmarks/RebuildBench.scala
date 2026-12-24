package scala.scalanative
package benchmarks

import java.io.File.pathSeparator
import java.nio.file.{Files, Path, Paths}
import java.util.concurrent.TimeUnit

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent._
import scala.concurrent.duration._

import org.openjdk.jmh.annotations.Mode._
import org.openjdk.jmh.annotations._

import scala.scalanative.buildinfo.ScalaNativeBuildInfo

/** Time to get a new binary after editing one method, without the Scala
 *  compiler and the build tool. The first warmup iterations show the cost of a
 *  cold JVM; the very first build, which also compiles the native libraries, is
 *  a part of the setup and is printed.
 *
 *  {{{sbt "toolsBenchmarks3/Jmh/run RebuildBench"}}}
 */
@Fork(1)
@State(Scope.Benchmark)
@BenchmarkMode(Array(SingleShotTime))
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Warmup(iterations = 20)
@Measurement(iterations = 10)
class RebuildBench {
  @Param(Array("true", "false"))
  var optimize: Boolean = _

  @Param(Array("default", "lld"))
  var linker: String = _

  private var workdir: Path = _
  private var versions: Seq[Path] = _
  private var builds = 0

  private def source(version: Int) =
    s"""
       |import scala.collection.mutable
       |case class Item(id: Int, name: String, tags: List[String], price: BigDecimal)
       |object Logic { def price(i: Int): BigDecimal = BigDecimal(i * $version) }
       |object Main {
       |  def main(args: Array[String]): Unit = {
       |    val items = (1 to 50).map(i =>
       |      Item(i, "item" + i, List("a", "b").take(i % 3), Logic.price(i)))
       |    val total = items.groupBy(_.tags.size).map {
       |      case (k, v) => k -> v.map(_.price).sum
       |    }
       |    val number = "item([0-9]+)".r
       |    val ids = items.flatMap(i => number.findFirstMatchIn(i.name).map(_.group(1).toInt))
       |    val byName = mutable.LinkedHashMap(items.map(i => i.name -> i): _*)
       |    println(String.format("%s %d %d", total, Int.box(ids.sum), Int.box(byName.size)))
       |  }
       |}
       |""".stripMargin

  @Setup(Level.Trial)
  def setup(): Unit = {
    workdir = Files.createTempDirectory("rebuild-bench")
    versions = Seq(1, 2).map { version =>
      val classes = Files.createDirectory(workdir.resolve(s"classes$version"))
      NIRCompiler.withSourceDir(Map("Main.scala" -> source(version))) { dir =>
        NIRCompiler.getCompiler(classes).compile(dir)
      }
      classes
    }
    val start = System.nanoTime()
    rebuild()
    println(s"Clean build: ${(System.nanoTime() - start) / 1000000} ms")
  }

  @TearDown(Level.Trial)
  def cleanup(): Unit = scalanative.build.IO.deleteRecursive(workdir)

  @Benchmark
  def rebuild(): Path = util.Scope { implicit scope =>
    builds += 1
    val runtime = ScalaNativeBuildInfo.nativeRuntimeClasspath
      .split(pathSeparator)
      .map(Paths.get(_))
      .toSeq
    val config = defaultConfig
      .withBaseDir(workdir.resolve("out"))
      .withModuleName("rebuild")
      .withMainClass(Some("Main"))
      .withClassPath(versions(builds % 2) +: runtime)
      .withCompilerConfig(
        _.withMultithreading(false)
          .withOptimize(optimize)
          .withLinkingOptions { options =>
            if (linker == "lld") options :+ "-fuse-ld=lld" else options
          }
      )
    Files.createDirectories(config.baseDir)
    Await.result(build.Build.build(config), Duration.Inf)
  }
}
