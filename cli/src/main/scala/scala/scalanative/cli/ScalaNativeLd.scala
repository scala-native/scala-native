package scala.scalanative.cli

import java.nio.file._

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent._
import scala.concurrent.duration.Duration
import scala.util.control.NonFatal

import scala.scalanative.build._
import scala.scalanative.cli.options._
import scala.scalanative.cli.settings.{CommandLineApp, Settings}
import scala.scalanative.cli.utils.ConfigConverter
import scala.scalanative.util.Scope

object ScalaNativeLd
    extends CommandLineApp[LinkerOptions](
      "scala-native-ld",
      ScalaNativeBuildInfo.version
    ) {

  protected def defaults: LinkerOptions = LinkerOptions()

  protected def declare(s: Settings[LinkerOptions]): Unit = {
    s.positional("classpath")((x, c) => c.copy(classpath = c.classpath :+ x))

    ConfigOptions.declare(s)
    NativeConfigOptions.declare(s)
    OptimizerConfigOptions.declare(s)
    SemanticsConfigOptions.declare(s)
    SourceLevelDebuggingConfigOptions.declare(s)
    GarbageCollectorConfigOptions.declare(s)

    s.section("Logger options:")
    s.flag("--verbose", "-v")(
      "Increase verbosity of internal logger. Can be specified multiple times.",
      repeatable = true
    )(c => c.copy(verbose = c.verbose + 1))

    s.section("Help options:")
    s.help("--help", "-h")("Print this usage text and exit.")
    s.version("--version")("Print scala-native-cli version and exit.")
  }

  def run(options: LinkerOptions): Int = {
    val needsMain = options.nativeConfig.buildTarget match {
      case BuildTarget.Application => true
      case _: BuildTarget.Library  => false
    }
    if (needsMain && options.config.main.isEmpty) {
      System.err.println("Required option not specified: --main")
      1
    } else {
      val (ignoredArgs, classpath) =
        options.classpath.partition(_.startsWith("-"))
      ignoredArgs.foreach { arg =>
        System.err.println(s"Unrecognised argument: ${arg}")
      }
      val main = options.config.main
      ConfigConverter.convert(options, main, classpath) match {
        case Left(thrown) =>
          System.err.println(thrown.getMessage())
          1
        case Right(buildOptions) =>
          // The scope owns the classpath jars, the build must finish within it
          try
            Scope { implicit scope =>
              val build = Build
                .build(buildOptions.config)
                .map { outputFile =>
                  options.config.outpath.map(Paths.get(_)).foreach { outpath =>
                    Files.copy(
                      outputFile,
                      outpath,
                      StandardCopyOption.REPLACE_EXISTING,
                      StandardCopyOption.COPY_ATTRIBUTES
                    )
                  }
                }
              Await.result(build, Duration.Inf)
              0
            }
          catch {
            case NonFatal(e) =>
              System.err.println(e.getMessage())
              1
          }
      }
    }
  }
}
