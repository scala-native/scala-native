package scala.tools.partest.scalanative

import java.io.{File, PrintWriter, StringWriter}
import java.nio.file.{Files, Path, Paths}
import java.util.Comparator

import scala.sys.process.{FileProcessLogger, Process, ProcessLogger}
import scala.tools.partest.nest
import scala.tools.partest.nest.{AbstractRunner, DirectCompiler, TestInfo}
import scala.util.control.NonFatal

import scala.scalanative.build.Logger

class ScalaNativeRunner(
    testInfo: TestInfo,
    suiteRunner: AbstractRunner,
    options: ScalaNativePartestOptions,
    linker: NativeLinker
) extends nest.Runner(testInfo, suiteRunner) {
  import ScalaNativeRunner._

  override def newCompiler: DirectCompiler = {
    new DirectCompiler(this) with ScalaNativeDirectCompiler
  }

  /** Partest executes the tests using `java <options> -classpath <classpath>
   *  scala.tools.nsc.MainGenericRunner -usejavacp <main class> <arguments>`.
   *  Link and execute a native program instead of starting it.
   */
  override protected def runCommand(
      args: Seq[String],
      outFile: File
  ): Boolean =
    args.span(_ != "scala.tools.nsc.MainGenericRunner") match {
      case (javaArgs, Seq(_, "-usejavacp", mainClass, programArgs @ _*)) =>
        val classpath = javaArgs(javaArgs.indexOf("-classpath") + 1)
          .split(File.pathSeparatorChar)
          .toSeq
          .filter(_.nonEmpty)
          .map(Paths.get(_))
        val log = ProcessLogger(outFile)
        try
          log.buffer {
            runNative(
              classpath ++ options.nativeClasspath,
              mainClass,
              programArgs,
              log
            )
          }
        finally log.close()
      case _ => super.runCommand(args, outFile)
    }

  private def runNative(
      classpath: Seq[Path],
      mainClass: String,
      args: Seq[String],
      log: FileProcessLogger
  ): Boolean = {
    // Problems found by the toolchain are a part of the test output
    val logger = Logger(
      traceFn = _ => (),
      debugFn = _ => (),
      infoFn = _ => (),
      warnFn = log.err(_),
      errorFn = log.err(_)
    )
    try
      linker.withExecutable(classpath, mainClass, logger) { (executable, _) =>
        withTemporaryDirectory { cwd =>
          val command = executable.toAbsolutePath().toString() +: args
          val process = Process(command, cwd.toFile()).run(log)
          try process.exitValue() == 0
          catch { case ex: Throwable => process.destroy(); throw ex }
        }
      }
    catch {
      case _: InterruptedException => false
      case NonFatal(ex)            =>
        val stackTrace = new StringWriter()
        ex.printStackTrace(new PrintWriter(stackTrace, true))
        log.err(stackTrace.toString())
        false
    }
  }
}

object ScalaNativeRunner {
  // Files created by a test should not be visible in the other ones
  private def withTemporaryDirectory[T](fn: Path => T): T = {
    val dir = Defaults.workDir()
    try fn(dir)
    finally {
      val files = Files.walk(dir)
      try
        files
          .sorted(Comparator.reverseOrder[Path]())
          .forEach(path => Files.deleteIfExists(path))
      finally files.close()
    }
  }
}
