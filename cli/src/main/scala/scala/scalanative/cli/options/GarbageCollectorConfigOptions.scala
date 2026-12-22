package scala.scalanative.cli.options

import java.nio.file.Paths

import scala.concurrent.duration._

import scala.scalanative.build.GarbageCollectorConfig.LogLevel
import scala.scalanative.build.{GarbageCollectorConfig, MemorySize}
import scala.scalanative.cli.settings.{Options, Read}

object GarbageCollectorConfigOptions
    extends Options[GarbageCollectorConfig](
      "Garbage collector options (compiled-in defaults, can be overridden at runtime by environment variables):"
    ) {
  implicit val memorySizeRead: Read[MemorySize] = Read(MemorySize.parse)

  implicit val logLevelRead: Read[LogLevel] = Read(LogLevel(_))

  private val sizeFormat = "<size> (bytes with optional k, m or g suffix)"

  val initialHeapSize = value[MemorySize]("--gc-initial-heap-size")(
    sizeFormat,
    "Initial size of the heap. [GC_INITIAL_HEAP_SIZE]"
  )(_.withInitialHeapSize(_))

  val maxHeapSize = value[MemorySize]("--gc-max-heap-size")(
    sizeFormat,
    "Maximum size of the heap. [GC_MAXIMUM_HEAP_SIZE]"
  )(_.withMaxHeapSize(_))

  val threadHeapBlockSize = value[MemorySize]("--gc-thread-heap-block-size")(
    sizeFormat,
    "Size of heap block allocated by each thread, multithreaded none GC only. [GC_THREAD_HEAP_BLOCK_SIZE]"
  )(_.withThreadHeapBlockSize(_))

  val threads = value[Int]("--gc-threads")(
    "<value>",
    "Number of GC worker threads, commix only. [GC_NPROCS]"
  )(_.withThreads(_))

  val timeRatio = value[Double]("--gc-time-ratio")(
    "<value>",
    "Ratio of time spent in GC that triggers heap growth, immix and commix only. [GC_TIME_RATIO]"
  )(_.withTimeRatio(_))

  val freeRatio = value[Double]("--gc-free-ratio")(
    "<value>",
    "Ratio of free heap triggering concurrent collection, commix only. [GC_FREE_RATIO]"
  )(_.withFreeRatio(_))

  val maxFreeRatio = value[Double]("--gc-max-free-ratio")(
    "<value>",
    "Ratio of free heap above which heap would not grow, immix and commix only. [GC_MAX_FREE_RATIO]"
  )(_.withMaxFreeRatio(_))

  val syncTimeout = value[Long]("--gc-sync-timeout")(
    "<milliseconds>",
    "Timeout for threads synchronization before collection, immix and commix only. [SCALANATIVE_GC_SYNC_TIMEOUT_MS]"
  )((c, x) => c.withSyncTimeout(x.millis))

  val syncWarningInterval = value[Long]("--gc-sync-warning-interval")(
    "<milliseconds>",
    "Interval of warnings about threads not reaching synchronization point, immix and commix only. [SCALANATIVE_GC_SYNC_WARNING_INTERVAL_MS]"
  )((c, x) => c.withSyncWarningInterval(x.millis))

  val logLevel = value[LogLevel]("--gc-log-level")(
    "<level> (debug, info, warn, error or none)",
    "GC log level. [SCALANATIVE_GC_LOG_LEVEL]"
  )(_.withLogLevel(_))

  val logFile = value[String]("--gc-log-file")(
    "<path>",
    "File to which GC logs are written. [GC_LOG_FILE]"
  )((c, x) => c.withLogFile(Paths.get(x)))

  val statsFile = value[String]("--gc-stats-file")(
    "<path>",
    "File to which GC statistics are written, requires --gc-stats-enabled. [GC_STATS_FILE]"
  )((c, x) => c.withStatsFile(Paths.get(x)))

  val statsEnabled = value[Boolean]("--gc-stats-enabled")(
    "<value>",
    "Shall GC statistics be collected, immix and commix only."
  )(_.withStatsEnabled(_))

  val metricsEnabled = value[Boolean]("--gc-metrics-enabled")(
    "<value>",
    "Shall GC count per-thread allocated bytes and memory pools for java.lang.management. [true]"
  )(_.withMetricsEnabled(_))

  val trapBasedYieldPoints = value[Boolean]("--gc-trap-based-yieldpoints")(
    "<value>",
    "Shall GC use trap-based yieldpoints, requires multithreading. [SCALANATIVE_GC_TRAP_BASED_YIELDPOINTS]"
  )(_.withTrapBasedYieldPoints(_))
}
