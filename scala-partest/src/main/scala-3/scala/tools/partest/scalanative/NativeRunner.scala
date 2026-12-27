package scala.tools.partest.scalanative

import java.io.{IOException, PrintWriter, StringWriter}
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.util.concurrent.TimeUnit

import scala.collection.mutable
import scala.concurrent.duration._
import scala.util.control.NonFatal

import scala.scalanative.build.Logger

/** Links and executes the compiled tests as native programs */
object NativeRunner {
  enum Result {
    case Success(output: String)
    case Failure(reason: String, output: String)
    case Timeout(output: String)
  }

  /** Result of a test and the time of linking and running it, if linked */
  case class Execution(
      result: Result,
      times: Option[(FiniteDuration, FiniteDuration)]
  )

  private lazy val linker = new NativeLinker(
    PartestOptions.workDir,
    PartestOptions.parallelism,
    Defaults.config.compilerConfig
      .withOptimize(PartestOptions.optimize)
      .withMode(PartestOptions.mode)
      .withGC(PartestOptions.gc)
      .withLTO(PartestOptions.lto)
  )

  /** Links and executes the main method of `Test` class
   *
   *  @param classesDir
   *    Directory containing the outputs of the compiler
   */
  def run(classesDir: Path): Execution = {
    val log = new BuildLog
    try
      linker.withExecutable(
        classesDir +: PartestOptions.nativeClasspath,
        mainClass = "Test",
        log.logger
      ) { (executable, linkTime) =>
        val start = System.nanoTime()
        val result = execute(executable)
        val runTime = (System.nanoTime() - start).nanos
        Execution(result, Some(linkTime -> runTime))
      }
    catch {
      case NonFatal(ex) =>
        val stackTrace = new StringWriter()
        ex.printStackTrace(new PrintWriter(stackTrace, true))
        Execution(
          Result.Failure("linking failed", s"${log.result()}$stackTrace"),
          times = None
        )
    }
  }

  private def execute(executable: Path): Result = {
    val process = new ProcessBuilder(executable.toAbsolutePath().toString())
      .redirectErrorStream(true)
      .start()
    process.getOutputStream().close()

    val output = new StringBuffer()
    val outputReader = new Thread(() => {
      val reader = process.inputReader(StandardCharsets.UTF_8)
      val buffer = new Array[Char](4096)
      try
        Iterator
          .continually(reader.read(buffer))
          .takeWhile(_ >= 0)
          .foreach(output.append(buffer, 0, _))
      catch { case _: IOException => () } // stream closed
    })
    outputReader.setDaemon(true)
    outputReader.start()

    val finished =
      try process.waitFor(PartestOptions.timeoutSeconds, TimeUnit.SECONDS)
      finally {
        // Timeout or interrupted. Destroying a finished process would close its
        // output before everything is read
        if (process.isAlive()) process.destroyForcibly()
      }
    process.waitFor()
    // Stream might be still opened by the not finished child processes
    outputReader.join(5000)

    if (!finished) Result.Timeout(output.toString())
    else
      process.exitValue() match {
        case 0        => Result.Success(output.toString())
        case exitCode =>
          Result.Failure(s"exit code $exitCode", output.toString())
      }
  }

  /** Keeps the problems found by the toolchain, reported only on failure */
  private class BuildLog {
    private val messages = mutable.ListBuffer.empty[String]
    private def add(msg: String): Unit = synchronized(messages += msg)

    val logger: Logger = Logger(
      traceFn = _ => (),
      debugFn = _ => (),
      infoFn = _ => (),
      warnFn = add(_),
      errorFn = add(_)
    )
    def result(): String = synchronized(messages.map(_ + "\n").mkString)
  }
}
