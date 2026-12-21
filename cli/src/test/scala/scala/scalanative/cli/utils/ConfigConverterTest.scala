package scala.scalanative.cli

import java.nio.file.Paths

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.build.{BuildTarget, GC, LTO, Mode}
import scala.scalanative.cli.options.{
  ConfigOptions, LinkerOptions, NativeConfigOptions
}
import scala.scalanative.cli.utils.{
  ConfigConverter, NativeConfigParserImplicits
}

class ConfigConverterTest {
  val dummyConfigOptions = ConfigOptions(main = Some("Main"))

  val dummyArguments =
    Seq("A.jar", "B.jar")
  val dummyMain = "Main"

  val dummyLinkerOptions = LinkerOptions(
    classpath = dummyArguments.toList,
    config = dummyConfigOptions
  )

  @Test def parseDefaultOptions(): Unit = {
    val config =
      ConfigConverter.convert(dummyLinkerOptions, dummyMain, dummyArguments)
    assertTrue(config.isRight)
  }

  @Test def reportIncompleteArguments(): Unit = {
    val noArgs = Seq()
    val mainOnlyResult =
      ConfigConverter.convert(dummyLinkerOptions, dummyMain, noArgs)
    assertTrue(
      mainOnlyResult.left.exists(_.isInstanceOf[IllegalArgumentException])
    )
  }

  @Test def parseClasspathStringsCorrectly(): Unit = {
    val classPathStrings = Seq(
      "/home/dir/file",
      "/home/dirfile2",
      "/home/dir/with spaces/"
    )
    val expected = Seq(
      Paths.get("/home/dir/file"),
      Paths.get("/home/dirfile2"),
      Paths.get("/home/dir/with spaces/")
    )

    val config =
      ConfigConverter.convert(dummyLinkerOptions, dummyMain, classPathStrings)

    assertTrue(config.exists(_.config.classPath.sameElements(expected)))
  }

  @Test def handleNativeConfigGCCorrectly(): Unit = {
    def gcAssertion(gcString: String, expectedGC: GC) = {
      val gc = NativeConfigParserImplicits.gcRead.reads(gcString)
      val options = LinkerOptions(
        classpath = dummyArguments.toList,
        config = dummyConfigOptions,
        nativeConfig = NativeConfigOptions(gc = gc)
      )
      val parsed =
        ConfigConverter
          .convert(options, dummyMain, dummyArguments)
          .map(_.config.gc)

      assertTrue(parsed.contains(expectedGC))
    }
    gcAssertion("immix", GC.immix)
    gcAssertion("commix", GC.commix)
    gcAssertion("none", GC.none)
    gcAssertion("boehm", GC.boehm)
  }

  @Test def handleNativeConfigModeCorrectly(): Unit = {
    def modeAssertion(modeString: String, expectedMode: Mode) = {
      val mode = NativeConfigParserImplicits.modeRead.reads(modeString)
      val options = LinkerOptions(
        classpath = dummyArguments.toList,
        config = dummyConfigOptions,
        nativeConfig = NativeConfigOptions(mode = mode)
      )
      val parsed =
        ConfigConverter
          .convert(options, dummyMain, dummyArguments)
          .map(_.config.compilerConfig.mode)
      assertTrue(parsed.contains(expectedMode))
    }
    modeAssertion("debug", Mode.debug)
    modeAssertion("release-fast", Mode.releaseFast)
    modeAssertion("release-full", Mode.releaseFull)
    modeAssertion("release-size", Mode.releaseSize)
  }

  @Test def handleNativeConfigLTOCorrectly(): Unit = {
    def ltoAssertion(ltoString: String, expectedLto: LTO) = {
      val lto = NativeConfigParserImplicits.ltoRead.reads(ltoString)
      val options = LinkerOptions(
        classpath = dummyArguments.toList,
        config = dummyConfigOptions,
        nativeConfig = NativeConfigOptions(lto = lto)
      )
      val parsed =
        ConfigConverter
          .convert(options, dummyMain, dummyArguments)
          .map(_.config.compilerConfig.lto)

      assertTrue(parsed.contains(expectedLto))
    }
    ltoAssertion("none", LTO.none)
    ltoAssertion("thin", LTO.thin)
    ltoAssertion("full", LTO.full)
  }

  @Test def handleNativeConfigBuildtargetCorrectly(): Unit = {
    def checkParser(stringValue: String, expected: BuildTarget) = {
      import NativeConfigParserImplicits.buildTargetRead
      val target = implicitly[scopt.Read[BuildTarget]].reads(stringValue)
      val options = LinkerOptions(
        classpath = dummyArguments.toList,
        config = dummyConfigOptions,
        nativeConfig = NativeConfigOptions(buildTarget = target)
      )
      val parsed =
        ConfigConverter
          .convert(options, dummyMain, dummyArguments)
          .map(_.config.compilerConfig.buildTarget)

      assertTrue(parsed.contains(expected))
    }
    checkParser("application", BuildTarget.application)
    checkParser("app", BuildTarget.application)
    checkParser("library-dynamic", BuildTarget.libraryDynamic)
    checkParser("library-static", BuildTarget.libraryStatic)
  }

  @Test def setClangAndClangCorrectly(): Unit = {
    val clangString = "/tmp/clang"
    val clangPPString = "tmp/clang++"

    val expectedClangPath = Paths.get(clangString)
    val expectedClangPPPath = Paths.get(clangPPString)

    val options = LinkerOptions(
      classpath = dummyArguments.toList,
      config = dummyConfigOptions,
      nativeConfig = NativeConfigOptions(
        clang = Some(clangString),
        clangPP = Some(clangPPString)
      )
    )

    ConfigConverter
      .convert(options, dummyMain, dummyArguments)
      .map(_.config.compilerConfig)
      .fold(
        e => throw e,
        { config =>
          assertEquals(expectedClangPath, config.clang)
          assertEquals(expectedClangPPPath, config.clangPP)
        }
      )

  }

  @Test def parseBooleanOptionsAsOppositeOfDefault(): Unit = {
    val options = LinkerOptions(
      classpath = dummyArguments.toList,
      config = dummyConfigOptions,
      nativeConfig = NativeConfigOptions(
        check = true,
        dump = true,
        noOptimize = true,
        linkStubs = true,
        checkFatalWarnings = true
      )
    )
    val parsed = for {
      default <- ConfigConverter
        .convert(dummyLinkerOptions, dummyMain, dummyArguments)
        .map(_.config.compilerConfig)
      nonDefault <- ConfigConverter
        .convert(options, dummyMain, dummyArguments)
        .map(_.config.compilerConfig)
    } yield (default, nonDefault)

    parsed.fold(
      e => throw e,
      {
        case (default, nonDefault) =>
          assertTrue(nonDefault.check != default.check)
          assertTrue(nonDefault.dump != default.dump)
          assertTrue(nonDefault.optimize != default.optimize)
          assertTrue(nonDefault.linkStubs != default.linkStubs)
          assertTrue(
            nonDefault.checkFatalWarnings != default.checkFatalWarnings
          )
      }
    )
  }

  @Test def setsBooleanOptions(): Unit = {
    val optionsPositive = LinkerOptions(
      classpath = dummyArguments.toList,
      config = dummyConfigOptions,
      nativeConfig = NativeConfigOptions(
        multithreading = Some(true),
        incrementalCompilation = true,
        emitTextualIR = Some(true)
      )
    )
    val optionsNegative = LinkerOptions(
      classpath = dummyArguments.toList,
      config = dummyConfigOptions,
      nativeConfig = NativeConfigOptions(
        multithreading = Some(false),
        incrementalCompilation = false,
        emitTextualIR = Some(false)
      )
    )
    val parsed = for {
      positive <- ConfigConverter
        .convert(optionsPositive, dummyMain, dummyArguments)
        .map(_.config.compilerConfig)
      negative <- ConfigConverter
        .convert(optionsNegative, dummyMain, dummyArguments)
        .map(_.config.compilerConfig)
    } yield (positive, negative)

    parsed.fold(
      e => throw e,
      {
        case (positive, negative) =>
          assertTrue(positive.multithreading != negative.multithreading)
          assertTrue(
            positive.useIncrementalCompilation != negative.useIncrementalCompilation
          )
          assertTrue(positive.emitTextualIR != negative.emitTextualIR)
      }
    )
  }

  @Test def handlesBaseNameResolvingFromOutpath(): Unit = {
    for (path <- Seq(
          "foo/bar/baz.exe",
          "foo\\bar\\baz.exe",
          "baz",
          "baz.exe",
          "baz.so",
          "baz.dll"
        )) {
      val options = LinkerOptions(
        classpath = dummyArguments.toList,
        config = dummyConfigOptions.copy(outpath = Some(path)),
        nativeConfig = NativeConfigOptions(baseName = None)
      )
      val resolved = ConfigConverter
        .convert(options, dummyMain, dummyArguments)
        .map(_.config.compilerConfig)
        .fold(
          e => throw new AssertionError(s"failed to convert path=$path", e),
          identity
        )
      assertEquals("baz", resolved.baseName)
    }
  }
  @Test def prioritizeBaseNameOverOutpath(): Unit = {
    val options = LinkerOptions(
      classpath = dummyArguments.toList,
      config = dummyConfigOptions.copy(outpath = Some("my-bin.exe")),
      nativeConfig = NativeConfigOptions(baseName = Some("my-app"))
    )
    val resolved = ConfigConverter
      .convert(options, dummyMain, dummyArguments)
      .map(_.config)
      .fold(e => throw new AssertionError("failed to convert", e), identity)
    assertEquals("my-app", resolved.baseName)
  }

  @Test def setGarbageCollectorConfig(): Unit = {
    import scala.scalanative.build.MemorySize
    import scala.scalanative.build.GarbageCollectorConfig.LogLevel
    import scala.scalanative.cli.options.GarbageCollectorConfigOptions
    import scala.concurrent.duration._

    val options = dummyLinkerOptions.copy(
      gcConfig = GarbageCollectorConfigOptions(
        initialHeapSize =
          Some(GarbageCollectorConfigOptions.memorySizeRead.reads("64m")),
        maxHeapSize = Some(MemorySize.gb(2)),
        syncTimeoutMs = Some(1500),
        logLevel =
          Some(GarbageCollectorConfigOptions.logLevelRead.reads("warn")),
        statsEnabled = Some(true),
        metricsEnabled = Some(false)
      )
    )
    val parsed = ConfigConverter
      .convert(options, dummyMain, dummyArguments)
      .map(_.config.compilerConfig.garbageCollectorConfig)
      .fold(throw _, identity)

    assertTrue(parsed.initialHeapSize.contains(MemorySize.mb(64)))
    assertTrue(parsed.maxHeapSize.contains(MemorySize.gb(2)))
    assertTrue(parsed.syncTimeout.contains(1500.millis))
    assertTrue(parsed.logLevel.contains(LogLevel.Warn))
    assertTrue(parsed.statsEnabled.contains(true))
    assertTrue(parsed.metricsEnabled.contains(false))
    assertTrue(parsed.threads.isEmpty)
  }
}
