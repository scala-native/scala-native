package scala.scalanative.cli

import java.nio.file._

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent._
import scala.concurrent.duration.Duration
import scala.util.control.NonFatal

import scala.scalanative.build._
import scala.scalanative.cli.options._
import scala.scalanative.cli.settings._
import scala.scalanative.cli.utils.ConfigConverter
import scala.scalanative.util.Scope

object ScalaNativeLd extends CommandLineApp[LinkerOptions] {

  object LoggerOptions extends Options[LinkerOptions]("Logger options:") {
    val verbose = flag("--verbose", "-v")(
      "Increase verbosity of internal logger. Can be specified multiple times.",
      repeatable = true
    )(o => o.copy(verbose = o.verbose + 1))
  }

  val settings: Settings[LinkerOptions] = {
    def native(section: Section[NativeConfig]) =
      section.lift[LinkerOptions](_.nativeConfig)((o, c) =>
        o.copy(config = o.config.withCompilerConfig(c))
      )
    new Settings(
      "scala-native-ld",
      ScalaNativeBuildInfo.version,
      LinkerOptions(),
      Positional("classpath", (o, x) => o.copy(classpath = o.classpath :+ x)),
      List(
        ConfigOptions.section,
        native(NativeConfigOptions.section),
        native(
          OptimizerConfigOptions.lift[NativeConfig](_.optimizerConfig)(
            _.withOptimizerConfig(_)
          )
        ),
        native(
          SemanticsConfigOptions.lift[NativeConfig](_.semanticsConfig)(
            _.withSemanticsConfig(_)
          )
        ),
        native(
          SourceLevelDebuggingConfigOptions.lift[NativeConfig](
            _.sourceLevelDebuggingConfig
          )(
            _.withSourceLevelDebuggingConfig(_)
          )
        ),
        native(
          GarbageCollectorConfigOptions.lift[NativeConfig](
            _.garbageCollectorConfig
          )(
            _.withGarbageCollectorConfig(_)
          )
        ),
        LoggerOptions.section,
        new HelpOptions[LinkerOptions].section
      )
    )
  }

  def run(options: LinkerOptions): Int = {
    val needsMain = options.nativeConfig.buildTarget match {
      case BuildTarget.Application => true
      case _: BuildTarget.Library  => false
    }
    if (needsMain && options.config.mainClass.isEmpty) {
      System.err.println("Required option not specified: --main")
      1
    } else {
      val (ignoredArgs, classpath) =
        options.classpath.partition(_.startsWith("-"))
      ignoredArgs.foreach { arg =>
        System.err.println(s"Unrecognised argument: ${arg}")
      }
      ConfigConverter.convert(options, classpath) match {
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
                  buildOptions.outpath.foreach { outpath =>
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
