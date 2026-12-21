package scala.scalanative.cli.options

import scala.scalanative.build.GarbageCollectorConfig.LogLevel
import scala.scalanative.build.MemorySize
import scala.scalanative.cli.settings.{Read, Settings}

case class GarbageCollectorConfigOptions(
    initialHeapSize: Option[MemorySize] = None,
    maxHeapSize: Option[MemorySize] = None,
    threadHeapBlockSize: Option[MemorySize] = None,
    threads: Option[Int] = None,
    timeRatio: Option[Double] = None,
    freeRatio: Option[Double] = None,
    maxFreeRatio: Option[Double] = None,
    syncTimeoutMs: Option[Long] = None,
    syncWarningIntervalMs: Option[Long] = None,
    logLevel: Option[LogLevel] = None,
    logFile: Option[String] = None,
    statsFile: Option[String] = None,
    statsEnabled: Option[Boolean] = None,
    metricsEnabled: Option[Boolean] = None,
    trapBasedYieldPoints: Option[Boolean] = None
)

object GarbageCollectorConfigOptions {
  implicit val memorySizeRead: Read[MemorySize] = Read(MemorySize.parse)

  implicit val logLevelRead: Read[LogLevel] = Read(LogLevel(_))

  def declare(s: Settings[LinkerOptions]): Unit = {
    def update(c: LinkerOptions)(
        fn: GarbageCollectorConfigOptions => GarbageCollectorConfigOptions
    ) =
      c.copy(gcConfig = fn(c.gcConfig))
    val sizeFormat = "<size> (bytes with optional k, m or g suffix)"
    s.section(
      "Garbage collector options (compiled-in defaults, can be overridden at runtime by environment variables):"
    )
    s.value[MemorySize]("--gc-initial-heap-size")(
      sizeFormat,
      "Initial size of the heap. [GC_INITIAL_HEAP_SIZE]"
    )((x, c) => update(c)(_.copy(initialHeapSize = Some(x))))
    s.value[MemorySize]("--gc-max-heap-size")(
      sizeFormat,
      "Maximum size of the heap. [GC_MAXIMUM_HEAP_SIZE]"
    )((x, c) => update(c)(_.copy(maxHeapSize = Some(x))))
    s.value[MemorySize]("--gc-thread-heap-block-size")(
      sizeFormat,
      "Size of heap block allocated by each thread, multithreaded none GC only. [GC_THREAD_HEAP_BLOCK_SIZE]"
    )((x, c) => update(c)(_.copy(threadHeapBlockSize = Some(x))))
    s.value[Int]("--gc-threads")(
      "<value>",
      "Number of GC worker threads, commix only. [GC_NPROCS]"
    )((x, c) => update(c)(_.copy(threads = Some(x))))
    s.value[Double]("--gc-time-ratio")(
      "<value>",
      "Ratio of time spent in GC that triggers heap growth, immix and commix only. [GC_TIME_RATIO]"
    )((x, c) => update(c)(_.copy(timeRatio = Some(x))))
    s.value[Double]("--gc-free-ratio")(
      "<value>",
      "Ratio of free heap triggering concurrent collection, commix only. [GC_FREE_RATIO]"
    )((x, c) => update(c)(_.copy(freeRatio = Some(x))))
    s.value[Double]("--gc-max-free-ratio")(
      "<value>",
      "Ratio of free heap above which heap would not grow, immix and commix only. [GC_MAX_FREE_RATIO]"
    )((x, c) => update(c)(_.copy(maxFreeRatio = Some(x))))
    s.value[Long]("--gc-sync-timeout")(
      "<milliseconds>",
      "Timeout for threads synchronization before collection, immix and commix only. [SCALANATIVE_GC_SYNC_TIMEOUT_MS]"
    )((x, c) => update(c)(_.copy(syncTimeoutMs = Some(x))))
    s.value[Long]("--gc-sync-warning-interval")(
      "<milliseconds>",
      "Interval of warnings about threads not reaching synchronization point, immix and commix only. [SCALANATIVE_GC_SYNC_WARNING_INTERVAL_MS]"
    )((x, c) => update(c)(_.copy(syncWarningIntervalMs = Some(x))))
    s.value[LogLevel]("--gc-log-level")(
      "<level> (debug, info, warn, error or none)",
      "GC log level. [SCALANATIVE_GC_LOG_LEVEL]"
    )((x, c) => update(c)(_.copy(logLevel = Some(x))))
    s.value[String]("--gc-log-file")(
      "<path>",
      "File to which GC logs are written. [GC_LOG_FILE]"
    )((x, c) => update(c)(_.copy(logFile = Some(x))))
    s.value[String]("--gc-stats-file")(
      "<path>",
      "File to which GC statistics are written, requires --gc-stats-enabled. [GC_STATS_FILE]"
    )((x, c) => update(c)(_.copy(statsFile = Some(x))))
    s.value[Boolean]("--gc-stats-enabled")(
      "<value>",
      "Shall GC statistics be collected, immix and commix only."
    )((x, c) => update(c)(_.copy(statsEnabled = Some(x))))
    s.value[Boolean]("--gc-metrics-enabled")(
      "<value>",
      "Shall GC count per-thread allocated bytes and memory pools for java.lang.management. [true]"
    )((x, c) => update(c)(_.copy(metricsEnabled = Some(x))))
    s.value[Boolean]("--gc-trap-based-yieldpoints")(
      "<value>",
      "Shall GC use trap-based yieldpoints, requires multithreading. [SCALANATIVE_GC_TRAP_BASED_YIELDPOINTS]"
    )((x, c) => update(c)(_.copy(trapBasedYieldPoints = Some(x))))
  }
}
