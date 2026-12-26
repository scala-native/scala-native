package scala.tools.partest.scalanative

import java.io.{File, IOException, PrintWriter, StringWriter}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.{Executors, LinkedBlockingDeque, TimeUnit}

import scala.collection.mutable
import scala.concurrent.duration.Duration
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.control.NonFatal

import scala.scalanative.build._
import scala.scalanative.linker.LinkingException
import scala.scalanative.util.Scope

/** Links and executes the compiled tests as native programs */
object NativeRunner {
  enum Result {
    case Success(output: String)
    case Failure(reason: String, output: String)
    case Timeout(output: String)
  }

  private val baseDirsCount = new AtomicInteger()
  private def newBaseDir(): Path =
    PartestOptions.workDir.resolve(s"build-${baseDirsCount.incrementAndGet()}")

  /** Base directories of the builds, every one is used by a single build at the
   *  time. They are reused, because most of the build time of a small program
   *  is spent on compiling the native libraries, e.g. the garbage collector.
   *  The most recently used one is taken first.
   */
  private val baseDirs = {
    val dirs = new LinkedBlockingDeque[Path]()
    for (_ <- 1 to PartestOptions.parallelism) dirs.add(newBaseDir())
    dirs
  }

  private given ExecutionContext = ExecutionContext.fromExecutor(
    Executors.newFixedThreadPool(
      Runtime.getRuntime().availableProcessors(),
      (task: Runnable) => {
        // Reachability analysis and optimizer are recursive
        val thread = new Thread(null, task, "partest-build", 16L * 1024 * 1024)
        thread.setDaemon(true)
        thread
      }
    )
  )

  private lazy val compilerConfig: NativeConfig =
    Defaults.config.compilerConfig
      .withOptimize(PartestOptions.optimize)
      .withMode(PartestOptions.mode)
      .withGC(PartestOptions.gc)
      .withLTO(PartestOptions.lto)

  /** Links and executes the main method of `Test` class
   *
   *  @param classesDir
   *    Directory containing the outputs of the compiler
   */
  def run(classesDir: Path): Result = {
    val baseDir = baseDirs.takeFirst()
    var nextBaseDir = baseDir
    try {
      Files.createDirectories(baseDir)
      val log = new BuildLog
      try {
        val executable =
          try link(classesDir, baseDir, log.logger)
          catch {
            // Thrown before anything is compiled
            case ex: LinkingException => throw ex
            case ex: Throwable        =>
              // Failed or interrupted, the build might be still running or have
              // running clang processes overwriting the files of the next build
              nextBaseDir = newBaseDir()
              throw ex
          }
        execute(executable)
      } catch {
        case NonFatal(ex) =>
          val stackTrace = new StringWriter()
          ex.printStackTrace(new PrintWriter(stackTrace, true))
          Result.Failure("linking failed", s"${log.result()}$stackTrace")
      }
    } finally baseDirs.addFirst(nextBaseDir)
  }

  private def link(classesDir: Path, baseDir: Path, logger: Logger): Path = {
    val config = Config.empty
      .withLogger(logger)
      .withBaseDir(baseDir)
      .withModuleName("partest")
      .withMainClass(Some("Test"))
      .withClassPath(classesDir +: PartestOptions.nativeClasspath)
      .withCompilerConfig(compilerConfig)
    Scope { implicit scope =>
      Await.result(Build.build(config), Duration.Inf)
    }
    // Not the copy of it returned by the build. The copy is written by this JVM,
    // processes started meanwhile by other tests inherit its file descriptor and
    // executing it can fail with ETXTBSY, "Text file busy"
    config.buildPath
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
