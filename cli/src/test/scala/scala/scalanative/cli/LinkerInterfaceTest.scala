package scala.scalanative.cli

import java.nio.file.Paths

import scala.concurrent.duration._

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.build.GarbageCollectorConfig.LogLevel
import scala.scalanative.build._
import scala.scalanative.cli.options._
import scala.scalanative.cli.settings.Parsed
import scala.scalanative.cli.utils.ConfigConverter

/** Pins the `scala-native-ld` flags released up to 0.5.14.
 *
 *  scala-cli passes these flags to every Scala Native version it supports, so they can be added to but never renamed,
 *  removed or reinterpreted.
 */
class LinkerInterfaceTest {

  private def parse(args: String*): LinkerOptions =
    ScalaNativeLd
      .parse(args)
      .getOrElse(
        throw new AssertionError(s"Failed to parse: ${args.mkString(" ")}")
      )

  private def rejects(args: String*): Unit =
    assertEquals(None, ScalaNativeLd.parse(args))

  private def config(args: String*): Config = {
    val opts = parse(args: _*)
    ConfigConverter
      .convert(opts, opts.classpath)
      .fold(throw _, _.config)
  }

  // Arguments built by scala-cli's `Package.buildNative`
  private val scalaCliArgs = Seq(
    "--linking-option",
    "-lpython3",
    "--gc",
    "immix",
    "--mode",
    "release-fast",
    "--clang",
    "/usr/bin/clang",
    "--clang-pp",
    "/usr/bin/clang++",
    "--linking-option",
    "-lm",
    "--compile-option",
    "-O2",
    "--c-compile-option",
    "-DC",
    "--cpp-compile-option",
    "-DCPP",
    "--lto",
    "thin",
    "--embed-resources",
    "--multithreading",
    "false",
    "--build-target",
    "library-dynamic",
    "--linking-option",
    "-Wl,-soname,libfoo.so",
    "--main",
    "Main",
    "-v",
    "-v",
    "--outpath",
    "out/app",
    "--workdir",
    "work",
    "A.jar",
    "classes"
  )

  @Test def defaults(): Unit =
    assertEquals(LinkerOptions(), parse())

  @Test def scalaCliInvocation(): Unit = {
    val c = config(scalaCliArgs: _*)
    val nc = c.compilerConfig
    assertEquals(Some("Main"), c.mainClass)
    assertEquals(Seq(Paths.get("A.jar"), Paths.get("classes")), c.classPath)
    assertEquals(Paths.get("work").toAbsolutePath, c.baseDir)
    assertEquals("app", nc.baseName)
    assertEquals(GC.immix, nc.gc)
    assertEquals(Mode.releaseFast, nc.mode)
    assertEquals(LTO.thin, nc.lto)
    assertEquals(BuildTarget.libraryDynamic, nc.buildTarget)
    assertEquals(Paths.get("/usr/bin/clang"), nc.clang)
    assertEquals(Paths.get("/usr/bin/clang++"), nc.clangPP)
    assertEquals(
      Seq("-lpython3", "-lm", "-Wl,-soname,libfoo.so"),
      nc.linkingOptions
    )
    assertEquals(Seq("-O2"), nc.compileOptions)
    assertEquals(Seq("-DC"), nc.cOptions)
    assertEquals(Seq("-DCPP"), nc.cppOptions)
    assertTrue(nc.embedResources)
    assertEquals(Some(false), nc.multithreading)
    assertEquals(2, parse(scalaCliArgs: _*).verbose)
  }

  @Test def completedDefaults(): Unit = {
    val nc = config("--outpath", "dir/app.out", "A.jar").compilerConfig
    assertEquals("app", nc.baseName)
    assertEquals(Seq("**"), nc.resourceIncludePatterns)
    assertFalse(nc.useIncrementalCompilation)
    assertEquals("scala-native", config("A.jar").compilerConfig.baseName)
  }

  @Test def configOptions(): Unit = {
    assertEquals(Some("out"), parse("-o", "out").outpath)
    assertEquals(Some("out"), parse("--outpath=out").outpath)
    assertEquals(Some("a.Main"), parse("--main=a.Main").config.mainClass)
  }

  @Test def enumOptions(): Unit = {
    def mode(v: String) = parse("--mode", v).nativeConfig.mode
    assertEquals(Mode.debug, mode("debug"))
    assertEquals(Mode.releaseFast, mode("release-fast"))
    assertEquals(Mode.releaseSize, mode("release-size"))
    assertEquals(Mode.releaseFull, mode("release-full"))

    def target(v: String) = parse("--build-target", v).nativeConfig.buildTarget
    assertEquals(BuildTarget.application, target("application"))
    assertEquals(BuildTarget.application, target("app"))
    assertEquals(BuildTarget.application, target("default"))
    assertEquals(BuildTarget.libraryDynamic, target("library-dynamic"))
    assertEquals(BuildTarget.libraryDynamic, target("library-shared"))
    assertEquals(BuildTarget.libraryStatic, target("library-static"))

    def lto(v: String) = parse("--lto", v).nativeConfig.lto
    assertEquals(LTO.none, lto("none"))
    assertEquals(LTO.thin, lto("thin"))
    assertEquals(LTO.full, lto("full"))

    def gc(v: String) = parse("--gc", v).nativeConfig.gc
    assertEquals(GC.immix, gc("immix"))
    assertEquals(GC.commix, gc("commix"))
    assertEquals(GC.boehm, gc("boehm"))
    assertEquals(GC.none, gc("none"))
  }

  @Test def invalidEnumValuesAreRejected(): Unit = {
    rejects("--mode", "fast")
    rejects("--build-target", "lib")
    rejects("--lto", "partial")
    rejects("--gc", "fast")
  }

  @Test def nativeConfigFlags(): Unit = {
    val nc = parse(
      "--link-stubs",
      "--check",
      "--check-fatal-warnings",
      "--check-features",
      "false",
      "--dump",
      "--no-optimize",
      "--incremental-compilation",
      "--emit-textual-ir",
      "true",
      "--base-name",
      " app ",
      "--target-triple",
      "x86_64-unknown-linux-gnu",
      "--sanitizer",
      "address"
    ).nativeConfig
    assertTrue(nc.linkStubs)
    assertTrue(nc.check)
    assertTrue(nc.checkFatalWarnings)
    assertFalse(nc.checkFeatures)
    assertTrue(nc.dump)
    assertFalse(nc.optimize)
    assertTrue(nc.useIncrementalCompilation)
    assertTrue(nc.emitTextualIR)
    assertEquals("app", nc.baseName)
    assertEquals(Some("x86_64-unknown-linux-gnu"), nc.targetTriple)
    assertEquals(Some(Sanitizer.AddressSanitizer), nc.sanitizer)
  }

  @Test def ignoresUnsupportedValues(): Unit = {
    val nc = parse(
      "--sanitizer",
      "memory",
      "--service-providers",
      "missing-separator",
      "--embed-resources-merge",
      "**=unknown",
      "--embed-resources-merge",
      "missing-separator",
      "--base-name",
      "  "
    ).nativeConfig
    assertEquals(None, nc.sanitizer)
    assertEquals(Map.empty, nc.serviceProviders)
    assertEquals(Seq.empty, nc.resourceMergeStrategies)
    assertEquals("", nc.baseName)
  }

  @Test def repeatableOptions(): Unit = {
    val nc = parse(
      "--embed-resources-include",
      "a/**",
      "--embed-resources-include",
      "b/**",
      "--embed-resources-exclude",
      "c/**",
      "--embed-resources-merge",
      "a=b.conf=concat",
      "--embed-resources-merge",
      "**=first",
      "--ltp",
      "a=1",
      "--ltp",
      "b=true",
      "--service-providers",
      "S:I1",
      "--service-providers",
      "S:I2"
    ).nativeConfig
    // Released behaviour: resource patterns are prepended
    assertEquals(Seq("b/**", "a/**"), nc.resourceIncludePatterns)
    assertEquals(Seq("c/**"), nc.resourceExcludePatterns)
    assertEquals(
      Seq(
        "a=b.conf" -> ResourceMergeStrategy.concat,
        "**" -> ResourceMergeStrategy.first
      ),
      nc.resourceMergeStrategies
    )
    assertEquals(Map("a" -> "1", "b" -> "true"), nc.linktimeProperties)
    assertEquals(Seq("I1", "I2"), nc.serviceProviders("S").toSeq)
  }

  @Test def shortAliases(): Unit = {
    val nc = parse(
      "--mt",
      "true",
      "--copt",
      "-DC",
      "--cppopt",
      "-DCPP",
      "--clang++",
      "/bin/clang++"
    ).nativeConfig
    assertEquals(Some(true), nc.multithreading)
    assertEquals(Seq("-DC"), nc.cOptions)
    assertEquals(Seq("-DCPP"), nc.cppOptions)
    assertEquals(Paths.get("/bin/clang++"), nc.clangPP)
  }

  @Test def optimizerOptions(): Unit = {
    val oc = parse(
      "--max-inline-depth",
      "1",
      "--max-caller-size",
      "2",
      "--max-callee-size",
      "3",
      "--max-inline-size",
      "4"
    ).nativeConfig.optimizerConfig
    assertEquals(1, oc.maxInlineDepth)
    assertEquals(2, oc.maxCallerSize)
    assertEquals(3, oc.maxCalleeSize)
    assertEquals(4, oc.smallFunctionSize)
  }

  @Test def semanticsOptions(): Unit = {
    def finalFields(v: String) =
      parse(
        "--final-fields-semantics",
        v
      ).nativeConfig.semanticsConfig.finalFields
    assertEquals(JVMMemoryModelCompliance.None, finalFields("none"))
    assertEquals(JVMMemoryModelCompliance.Relaxed, finalFields("relaxed"))
    assertEquals(JVMMemoryModelCompliance.Strict, finalFields("strict"))
    assertTrue(
      parse(
        "--strict-extern-call-semantics",
        "true"
      ).nativeConfig.semanticsConfig.strictExternCallSemantics
    )
    assertFalse(
      parse(
        "--strict-array-casts",
        "false"
      ).nativeConfig.semanticsConfig.strictArrayCasts
    )
  }

  @Test def sourceLevelDebuggingOptions(): Unit = {
    def debugging(args: String*) =
      parse(args: _*).nativeConfig.sourceLevelDebuggingConfig
    for (all <- Seq(debugging("-g"), debugging("--debug-all"))) {
      assertTrue(all.enabled)
      assertTrue(all.generateFunctionSourcePositions)
      assertTrue(all.generateLocalVariables)
    }
    assertTrue(debugging("--debug-info", "true").enabled)
    val dc = debugging(
      "--debug-info",
      "true",
      "--debug-function-source-positions",
      "true",
      "--debug-local-variables",
      "false",
      "--debug-source-root",
      "a",
      "--debug-source-root",
      "b"
    )
    assertTrue(dc.generateFunctionSourcePositions)
    assertFalse(dc.generateLocalVariables)
    assertEquals(Seq(Paths.get("b"), Paths.get("a")), dc.customSourceRoots)
  }

  @Test def garbageCollectorOptions(): Unit = {
    val gc = parse(
      "--gc-initial-heap-size",
      "64m",
      "--gc-max-heap-size",
      "2g",
      "--gc-thread-heap-block-size",
      "512k",
      "--gc-threads",
      "4",
      "--gc-time-ratio",
      "0.1",
      "--gc-free-ratio",
      "0.2",
      "--gc-max-free-ratio",
      "0.3",
      "--gc-sync-timeout",
      "1500",
      "--gc-sync-warning-interval",
      "250",
      "--gc-log-level",
      "warn",
      "--gc-log-file",
      "gc.log",
      "--gc-stats-file",
      "gc.stats",
      "--gc-stats-enabled",
      "true",
      "--gc-metrics-enabled",
      "false",
      "--gc-trap-based-yieldpoints",
      "true"
    ).nativeConfig.garbageCollectorConfig
    assertEquals(
      GarbageCollectorConfig.default
        .withInitialHeapSize(MemorySize.mb(64))
        .withMaxHeapSize(MemorySize.gb(2))
        .withThreadHeapBlockSize(MemorySize.kb(512))
        .withThreads(4)
        .withTimeRatio(0.1)
        .withFreeRatio(0.2)
        .withMaxFreeRatio(0.3)
        .withSyncTimeout(1500.millis)
        .withSyncWarningInterval(250.millis)
        .withLogLevel(LogLevel.Warn)
        .withLogFile(Paths.get("gc.log"))
        .withStatsFile(Paths.get("gc.stats"))
        .withStatsEnabled(true)
        .withMetricsEnabled(false)
        .withTrapBasedYieldPoints(true),
      gc
    )
  }

  @Test def unknownOptionsAreTolerated(): Unit = {
    val opts = parse("--unspecified", "--main", "Main", "A.jar")
    assertEquals(Some("Main"), opts.config.mainClass)
    assertEquals(List("A.jar"), opts.classpath)
  }

  @Test def helpAndVersionStopParsing(): Unit = {
    def outcome(args: String*) =
      ScalaNativeLd.settings.parse(args, LinkerOptions())
    assertEquals(Parsed.Help, outcome("--gc", "fast", "-h", "--main"))
    assertEquals(Parsed.Help, outcome("--help"))
    assertEquals(Parsed.Version, outcome("--version", "--gc", "fast"))
    assertTrue(ScalaNativeLd.settings.usage.contains("--gc <gc>"))
  }

  @Test def doubleDashEndsOptions(): Unit = {
    val opts = parse("--main", "Main", "--", "--gc", "A.jar")
    assertEquals(GC.immix, opts.nativeConfig.gc)
    assertEquals(List("--gc", "A.jar"), opts.classpath)
  }

  @Test def valuesMayStartWithDash(): Unit = {
    val opts = parse("--linking-option", "-lm", "--main", "-Main")
    assertEquals(Seq("-lm"), opts.nativeConfig.linkingOptions)
    assertEquals(Some("-Main"), opts.config.mainClass)
  }

  // Released behaviour: the second occurrence is an unknown option
  @Test def repeatedSingleOption(): Unit = {
    val opts = parse("--main", "A", "--main", "B", "X.jar")
    assertEquals(Some("A"), opts.config.mainClass)
    assertEquals(List("B", "X.jar"), opts.classpath)
  }

  @Test def hexadecimalNumbers(): Unit = {
    val opts = parse("--max-inline-depth", "0x10", "--gc-sync-timeout", "0x20")
    val nc = opts.nativeConfig
    assertEquals(16, nc.optimizerConfig.maxInlineDepth)
    assertEquals(Some(32.millis), nc.garbageCollectorConfig.syncTimeout)
  }

  @Test def groupedShortFlags(): Unit = {
    val opts = parse("-gv")
    assertEquals(1, opts.verbose)
    assertTrue(opts.nativeConfig.sourceLevelDebuggingConfig.enabled)
  }

  @Test def groupedInlineOptions(): Unit = {
    // Released behaviour: a value option in a group gets an empty value
    val opts = parse("-vo=app", "-gv:x")
    assertEquals(2, opts.verbose)
    assertEquals(Some(""), opts.outpath)
    assertTrue(opts.nativeConfig.sourceLevelDebuggingConfig.enabled)
  }

  @Test def everyDoubleDashIsDropped(): Unit =
    assertEquals(List("A.jar"), parse("--", "--", "A.jar", "--").classpath)

  @Test def verbosityIsCumulative(): Unit = {
    assertEquals(3, parse("-v", "--verbose", "-v").verbose)
    assertEquals(2, parse("-vv").verbose)
  }
}
