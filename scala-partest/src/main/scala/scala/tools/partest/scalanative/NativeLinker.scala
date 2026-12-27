package scala.tools.partest.scalanative

import java.nio.file.{Files, Path}
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.{Executors, LinkedBlockingDeque}

import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext}

import scala.scalanative.build._
import scala.scalanative.linker.LinkingException
import scala.scalanative.util.Scope

/** Links the tests to native programs, in the JVM executing the tests
 *
 *  @param workDir
 *    Directory containing the outputs of the builds
 *  @param parallelism
 *    Number of programs linked and executed at the same time
 */
class NativeLinker(
    workDir: Path,
    parallelism: Int,
    compilerConfig: NativeConfig
) {
  private val baseDirsCount = new AtomicInteger()
  private def newBaseDir(): Path =
    workDir.resolve(s"build-${baseDirsCount.incrementAndGet()}")

  /** Base directories of the builds, every one is used by a single build at the
   *  time. They are reused, because most of the build time of a small program
   *  is spent on compiling the native libraries, e.g. the garbage collector.
   *  The most recently used one is taken first.
   */
  private val baseDirs = {
    val dirs = new LinkedBlockingDeque[Path]()
    for (_ <- 1 to parallelism) dirs.add(newBaseDir())
    dirs
  }

  private val executionContext = ExecutionContext.fromExecutor(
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

  /** Links the program and passes to the given function its executable and the
   *  time of linking, excluding the time of waiting for the other builds. The
   *  executable is overwritten by other tests afterwards.
   */
  def withExecutable[T](
      classpath: Seq[Path],
      mainClass: String,
      logger: Logger
  )(execute: (Path, FiniteDuration) => T): T = {
    val baseDir = baseDirs.takeFirst()
    var nextBaseDir = baseDir
    try {
      Files.createDirectories(baseDir)
      val start = System.nanoTime()
      val executable =
        try link(classpath, mainClass, baseDir, logger)
        catch {
          // Thrown before anything is compiled
          case ex: LinkingException => throw ex
          case ex: Throwable        =>
            // Failed or interrupted, the build might be still running or have
            // running clang processes overwriting the files of the next build
            nextBaseDir = newBaseDir()
            throw ex
        }
      execute(executable, (System.nanoTime() - start).nanos)
    } finally baseDirs.addFirst(nextBaseDir)
  }

  private def link(
      classpath: Seq[Path],
      mainClass: String,
      baseDir: Path,
      logger: Logger
  ): Path = {
    val config = Config.empty
      .withLogger(logger)
      .withBaseDir(baseDir)
      .withModuleName("partest")
      .withMainClass(Some(mainClass))
      .withClassPath(classpath)
      .withCompilerConfig(compilerConfig)
    Scope { implicit scope =>
      Await.result(Build.build(config)(scope, executionContext), Duration.Inf)
    }
    // Not the copy of it returned by the build. The copy is written by this JVM,
    // processes started meanwhile by other tests inherit its file descriptor and
    // executing it can fail with ETXTBSY, "Text file busy"
    config.buildPath
  }
}
