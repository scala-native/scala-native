package scala.scalanative.cli

import java.nio.file._

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent._
import scala.concurrent.duration.Duration
import scala.util.control.NonFatal

import scala.scalanative.build._
import scala.scalanative.cli.options._
import scala.scalanative.cli.utils.ConfigConverter
import scala.scalanative.util.Scope

object ScalaNativeLd {

  def main(args: Array[String]): Unit =
    sys.exit(run(args))

  /** Parses `args` and links the program, returns the process exit code. */
  def run(args: Array[String]): Int =
    parse(args) match {
      case Some(options) => runLd(options)
      // arguments are of bad format, scopt will have displayed errors automatically
      case None => 1
    }

  private[cli] def parse(
      args: Seq[String],
      warn: String => Unit = msg => System.err.println("Warning: " + msg)
  ): Option[LinkerOptions] =
    parser(warn).parse(args, LinkerOptions())

  private def parser(warn: String => Unit): scopt.OptionParser[LinkerOptions] =
    new scopt.OptionParser[LinkerOptions]("scala-native-ld") {
      override def errorOnUnknownArgument = false
      override def reportWarning(msg: String): Unit = warn(msg)
      head("scala-native-ld", ScalaNativeBuildInfo.version)
      arg[String]("classpath")
        .hidden()
        .optional()
        .unbounded()
        .action((x, c) => c.copy(classpath = c.classpath :+ x))

      ConfigOptions.set(this)
      NativeConfigOptions.set(this)
      OptimizerConfigOptions.set(this)
      SemanticsConfigOptions.set(this)
      SourceLevelDebuggingConfigOptions.set(this)
      GarbageCollectorConfigOptions.set(this)

      note("Logger options:")
      opt[Unit]("verbose")
        .abbr("v")
        .optional()
        .unbounded()
        .action((x, c) => c.copy(verbose = c.verbose + 1))
        .text(
          "Increase verbosity of internal logger. Can be specified multiple times."
        )

      note("Help options:")
      help('h', "help")
        .text("Print this usage text and exit.")
      version("version")
        .text("Print scala-native-cli version and exit.")
    }

  def runLd(options: LinkerOptions): Int = {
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
