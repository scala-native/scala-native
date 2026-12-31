//> using scala 3.9
//> using toolkit default

/** Stresses Commix with its assertions enabled, without building Scala code.
 *
 *  Finds races between marking, sweeping and allocating threads, so each
 *  scenario runs in many short processes. Not run in CI. Linux only, needs
 *  Clang (or CC), takes about 3 minutes. From the root of the repository:
 *  {{{
 *  scala-cli run scripts/commix-stress/commix-stress.scala -- [runs]
 *  }}}
 */
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

import scala.concurrent.duration.Duration
import scala.concurrent.{Await, ExecutionContext, Future}

val RunSeconds = 4
val Parallel = 4
val MaxFailures = 5

val root = os.pwd
val native = root / "nativelib/src/main/resources/scala-native"

val defines = Seq(
  "GC_ASSERTIONS" -> 1,
  "SCALANATIVE_GC_COMMIX" -> 1,
  "SCALANATIVE_MULTITHREADING_ENABLED" -> 1,
  "SCALANATIVE_COMPACT_OBJECT_HEADER" -> 1,
  "SCALANATIVE_COMPACT_CLASS_REF_SHIFT" -> 32,
  "SCALANATIVE_GC_CONFIG_LOG_LEVEL" -> 2,
  "SCALANATIVE_GC_CONFIG_TIME_RATIO" -> 0.05,
  "SCALANATIVE_GC_CONFIG_FREE_RATIO" -> 0.5,
  "SCALANATIVE_GC_CONFIG_MAX_FREE_RATIO" -> 0.8,
  "SCALANATIVE_GC_CONFIG_SYNC_TIMEOUT_MS" -> 60000,
  "SCALANATIVE_GC_CONFIG_SYNC_WARNING_INTERVAL_MS" -> 10000,
  "SCALANATIVE_GC_CONFIG_STATS_ENABLED" -> 0,
  "SCALANATIVE_GC_CONFIG_METRICS_ENABLED" -> 1
)

def build(executable: os.Path): Unit =
  val gcSources = Seq("commix", "immix_commix", "shared")
    .flatMap(dir => os.walk(native / "gc" / dir))
    .filter(_.ext == "c")
  val runtimeSources = Seq(
    "nativeThreadTLS.c",
    "externalThreadStack.c",
    "stackOverflowGuards.c",
    "ticksToNanos.c"
  ).map(native / _)
  os.proc(
    sys.env.getOrElse("CC", "clang"),
    Seq("-std=gnu11", "-O2", "-g", "-w"),
    Seq("-I", s"$native", "-I", s"${native / "gc"}"),
    defines.map((name, value) => s"-D$name=$value"),
    root / "scripts/commix-stress/stress.c",
    gcSources,
    runtimeSources,
    Seq("-o", s"$executable", "-lpthread", "-ldl", "-lm")
  ).call(stdout = os.Inherit)

/** Whether the run passed */
def run(executable: os.Path, scenario: String): Boolean =
  val result = os
    .proc(executable, scenario, RunSeconds)
    .call(
      env = Map("GC_NPROCS" -> "3", "GC_MAXIMUM_HEAP_SIZE" -> "512M"),
      stderr = os.Pipe,
      check = false,
      timeout = 60000 // killed when it hangs
    )
  if result.exitCode != 0 then
    val error = result.err.lines().lastOption.getOrElse("no output")
    println(s"  exit code ${result.exitCode}: $error")
  result.exitCode == 0

/** Whether all runs passed. Stops after MaxFailures. */
def stress(executable: os.Path, scenario: String, runs: Int)(using
    ExecutionContext
): Boolean =
  val finished, failed = AtomicInteger()
  val all = Future.traverse(1 to runs): _ =>
    Future:
      if failed.get < MaxFailures then
        if !run(executable, scenario) then failed.incrementAndGet()
        finished.incrementAndGet()
  Await.result(all, Duration.Inf)
  println(s"$scenario: $failed of $finished runs failed")
  failed.get == 0

@main def commixStress(args: String*): Unit =
  val runs = args.headOption.fold(60)(_.toInt)
  val buildDir = os.temp.dir(prefix = "commix-stress-", deleteOnExit = false)
  val executable = buildDir / "stress"
  val pool = Executors.newFixedThreadPool(Parallel)
  given ExecutionContext = ExecutionContext.fromExecutor(pool)
  val passed =
    try
      build(executable)
      Seq("sweep", "weak", "release").map(stress(executable, _, runs))
    finally
      pool.shutdown()
      os.remove.all(buildDir)
  if passed.contains(false) then sys.exit(1)
