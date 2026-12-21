package scala.scalanative.cli

import java.nio.file.Paths

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.build.GarbageCollectorConfig.LogLevel
import scala.scalanative.build.{BuildTarget, Config, GC, LTO, MemorySize, Mode}
import scala.scalanative.cli.options._
import scala.scalanative.cli.settings.Parsed
import scala.scalanative.cli.utils.ConfigConverter

/** Pins the `scala-native-ld` flags released up to 0.5.14.
 *
 *  scala-cli passes these flags to every Scala Native version it supports, so
 *  they can be added to but never renamed, removed or reinterpreted.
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
      .convert(opts, opts.config.main, opts.classpath)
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
    val opts = parse(scalaCliArgs: _*)
    val nc = opts.nativeConfig
    assertEquals(List("A.jar", "classes"), opts.classpath)
    assertEquals(
      ConfigOptions(
        main = Some("Main"),
        outpath = Some("out/app"),
        workdir = "work"
      ),
      opts.config
    )
    assertEquals(2, opts.verbose)
    assertEquals(GC.immix, nc.gc)
    assertEquals(Mode.releaseFast, nc.mode)
    assertEquals(LTO.thin, nc.lto)
    assertEquals(BuildTarget.libraryDynamic, nc.buildTarget)
    assertEquals(Some("/usr/bin/clang"), nc.clang)
    assertEquals(Some("/usr/bin/clang++"), nc.clangPP)
    assertEquals(
      List("-lpython3", "-lm", "-Wl,-soname,libfoo.so"),
      nc.linkingOption
    )
    // Released behaviour: --compile-option is collected as a C option, and
    // --cpp-compile-option replaces the C options
    assertEquals(Nil, nc.compileOption)
    assertEquals(List("-DCPP"), nc.cCompileOptions)
    assertEquals(Nil, nc.cppCompileOptions)
    assertTrue(nc.embedResources)
    assertEquals(Some(false), nc.multithreading)
  }

  // Independent of how the options are parsed
  @Test def scalaCliInvocationConfig(): Unit = {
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
    // Released behaviour, see scalaCliInvocation
    assertEquals(Nil, nc.compileOptions)
    assertEquals(Seq("-DCPP"), nc.cOptions)
    assertEquals(Nil, nc.cppOptions)
    assertTrue(nc.embedResources)
    assertEquals(Some(false), nc.multithreading)
  }

  @Test def configOptions(): Unit = {
    assertEquals(Some("out"), parse("-o", "out").config.outpath)
    assertEquals(Some("out"), parse("--outpath=out").config.outpath)
    assertEquals(Some("a.Main"), parse("--main=a.Main").config.main)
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
    assertEquals(Some(false), nc.checkFeatures)
    assertTrue(nc.dump)
    assertTrue(nc.noOptimize)
    assertTrue(nc.incrementalCompilation)
    assertEquals(Some(true), nc.emitTextualIR)
    assertEquals(Some("app"), nc.baseName)
    assertEquals(Some("x86_64-unknown-linux-gnu"), nc.targetTriple)
    assertEquals(Some("address"), nc.sanitizer)
  }

  @Test def ignoresUnsupportedValues(): Unit = {
    val nc = parse(
      "--sanitizer",
      "memory",
      "--service-providers",
      "missing-separator",
      "--base-name",
      "  "
    ).nativeConfig
    assertEquals(None, nc.sanitizer)
    assertEquals(Nil, nc.serviceProviders)
    assertEquals(None, nc.baseName)
  }

  @Test def repeatableOptions(): Unit = {
    val nc = parse(
      "--embed-resources-include",
      "a/**",
      "--embed-resources-include",
      "b/**",
      "--embed-resources-exclude",
      "c/**",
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
    assertEquals(List("b/**", "a/**"), nc.resourceIncludePatterns)
    assertEquals(List("c/**"), nc.resourceExcludePatterns)
    assertEquals(List("a=1", "b=true"), nc.ltp)
    assertEquals(List("S" -> "I1", "S" -> "I2"), nc.serviceProviders)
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
    assertEquals(List("-DCPP"), nc.cCompileOptions)
    assertEquals(Nil, nc.cppCompileOptions)
    assertEquals(Some("/bin/clang++"), nc.clangPP)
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
    ).optimizerConifg
    assertEquals(OptimizerConfigOptions(Some(1), Some(3), Some(2), Some(4)), oc)
  }

  @Test def semanticsOptions(): Unit = {
    def finalFields(v: String) =
      parse("--final-fields-semantics", v).semanticsConfig.finalFields
    assertEquals(Some(JVMMemoryModelCompliance.None), finalFields("none"))
    assertEquals(Some(JVMMemoryModelCompliance.Relaxed), finalFields("relaxed"))
    assertEquals(Some(JVMMemoryModelCompliance.Strict), finalFields("strict"))
    assertEquals(
      Some(true),
      parse(
        "--strict-extern-call-semantics",
        "true"
      ).semanticsConfig.strictExternCalls
    )
  }

  @Test def sourceLevelDebuggingOptions(): Unit = {
    val all = SourceLevelDebuggingConfigOptions(
      enabled = Some(true),
      genFunctionSourcePositions = Some(true),
      genLocalVariables = Some(true)
    )
    assertEquals(all, parse("-g").sourceLevelDebuggingConfig)
    assertEquals(all, parse("--debug-all").sourceLevelDebuggingConfig)
    // Released with a leading dash in the option name
    assertEquals(
      Some(false),
      parse("---debug-info", "false").sourceLevelDebuggingConfig.enabled
    )
    val dc = parse(
      "--debug-function-source-positions",
      "true",
      "--debug-local-variables",
      "false",
      "--debug-source-root",
      "a",
      "--debug-source-root",
      "b"
    ).sourceLevelDebuggingConfig
    assertEquals(Some(true), dc.genFunctionSourcePositions)
    assertEquals(Some(false), dc.genLocalVariables)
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
    ).gcConfig
    assertEquals(
      GarbageCollectorConfigOptions(
        initialHeapSize = Some(MemorySize.mb(64)),
        maxHeapSize = Some(MemorySize.gb(2)),
        threadHeapBlockSize = Some(MemorySize.kb(512)),
        threads = Some(4),
        timeRatio = Some(0.1),
        freeRatio = Some(0.2),
        maxFreeRatio = Some(0.3),
        syncTimeoutMs = Some(1500L),
        syncWarningIntervalMs = Some(250L),
        logLevel = Some(LogLevel.Warn),
        logFile = Some("gc.log"),
        statsFile = Some("gc.stats"),
        statsEnabled = Some(true),
        metricsEnabled = Some(false),
        trapBasedYieldPoints = Some(true)
      ),
      gc
    )
  }

  @Test def unknownOptionsAreTolerated(): Unit = {
    val opts = parse("--unspecified", "--main", "Main", "A.jar")
    assertEquals(Some("Main"), opts.config.main)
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
    assertEquals(List("-lm"), opts.nativeConfig.linkingOption)
    assertEquals(Some("-Main"), opts.config.main)
  }

  // Released behaviour: the second occurrence is an unknown option
  @Test def repeatedSingleOption(): Unit = {
    val opts = parse("--main", "A", "--main", "B", "X.jar")
    assertEquals(Some("A"), opts.config.main)
    assertEquals(List("B", "X.jar"), opts.classpath)
  }

  @Test def hexadecimalNumbers(): Unit = {
    val opts = parse("--max-inline-depth", "0x10", "--gc-sync-timeout", "0x20")
    assertEquals(Some(16), opts.optimizerConifg.maxInlineDepth)
    assertEquals(Some(32L), opts.gcConfig.syncTimeoutMs)
  }

  @Test def groupedShortFlags(): Unit = {
    val opts = parse("-gv")
    assertEquals(1, opts.verbose)
    assertEquals(Some(true), opts.sourceLevelDebuggingConfig.enabled)
  }

  @Test def verbosityIsCumulative(): Unit = {
    assertEquals(3, parse("-v", "--verbose", "-v").verbose)
    assertEquals(2, parse("-vv").verbose)
  }
}
