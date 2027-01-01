package scala.scalanative.build

import java.nio.file.{Files, Path}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

class ThinLTOCacheTest {

  private def config(
      triple: String
  )(f: NativeConfig => NativeConfig): Config =
    Config.empty.withCompilerConfig(
      f(
        NativeConfig.empty
          .withClang(Discover.clang())
          .withClangPP(Discover.clangpp())
          .withTargetTriple(triple)
          .withLTO(LTO.thin)
      )
    )

  private val dir = "/work dir, 1/thinlto-cache"
  private val policy = "prune_after=72h:cache_size_bytes=1g"
  private val linux = "x86_64-unknown-linux-gnu"
  private val mac = "arm64-apple-macosx14.0.0"
  private val windows = "x86_64-pc-windows-msvc"

  private def options(triple: String, version: String, linker: String*) =
    ThinLTOCache.linkerOptions(linker, version, dir)(config(triple)(identity))

  private val appleOptions = Seq(
    "-cache_path_lto",
    dir,
    "-prune_after_lto",
    "259200",
    "-max_relative_cache_size_lto",
    "1"
  )
  private val lldOptions =
    Seq(s"--thinlto-cache-dir=$dir", s"--thinlto-cache-policy=$policy")
  private val pluginOptions =
    Seq(s"-plugin-opt=cache-dir=$dir", s"-plugin-opt=cache-policy=$policy")

  @Test def appleLinkers(): Unit = {
    val ld = "@(#)PROGRAM:ld PROJECT:ld-1167.5"
    assertEquals(appleOptions, options(mac, ld, "/usr/bin/ld"))
    val lld = "ld64.lld: error: must specify -arch"
    assertEquals(appleOptions, options(mac, lld, "/llvm/bin/ld64.lld"))
    assertEquals(Nil, options(mac, "mold 1.11 (sold)", "/bin/ld64.mold"))
  }

  @Test def elfLinkers(): Unit = {
    val lld = "Ubuntu LLD 18.1.3 (compatible with GNU linkers)"
    assertEquals(lldOptions, options(linux, lld, "/llvm/bin/ld.lld"))
    // The system linker of the BSDs, which clang takes for a GNU one
    assertEquals(lldOptions, options(linux, lld, "/usr/bin/ld", "-plugin"))

    for (version <- Seq(
          "GNU ld (GNU Binutils for Ubuntu) 2.42",
          "GNU gold (GNU Binutils for Ubuntu 2.42) 1.16",
          "mold 2.30.0 (compatible with GNU ld)"
        )) {
      assertEquals(
        pluginOptions,
        options(linux, version, "/usr/bin/ld", "-plugin", "LLVMgold.so")
      )
      assertEquals(Nil, options(linux, version, "/usr/bin/ld"))
    }
    assertEquals(Nil, options(linux, "wild 0.5", "/bin/wild", "-plugin"))
    assertEquals(Nil, options(linux, "", "/usr/bin/ld", "-plugin"))
  }

  @Test def windowsLinkers(): Unit = {
    val expected =
      Seq(s"/lldltocache:$dir", s"/lldltocachepolicy:$policy")
    assertEquals(expected, options(windows, "", "lld-link"))
    assertEquals(
      expected,
      options(windows, "", "C:\\Program Files\\LLVM\\bin\\lld-link.exe")
    )
    assertEquals(Nil, options(windows, "", "C:\\VC\\bin\\link.exe"))
    assertEquals(Nil, options(windows, "", "/usr/bin/ld.lld"))
  }

  @Test def parsesLinkerOfDriver(): Unit = {
    val output = Seq(
      "clang version 22.1.8",
      "Target: x86_64-pc-windows-msvc",
      " \"/first/command\" \"-cc1\"",
      " \"C:\\\\LLVM\\\\lld-link\" \"-out:a b.exe\" \"say \\\"hi\\\"\""
    )
    assertEquals(
      Some(Seq("C:\\LLVM\\lld-link", "-out:a b.exe", "say \"hi\"")),
      ThinLTOCache.parseLinker(output)
    )
    assertEquals(None, ThinLTOCache.parseLinker(Seq("error: unknown '-###'")))
  }

  @Test def librariesDoNotTellCachesApart(): Unit = {
    val precision = "-limit-float-precision=12"
    assertEquals(
      Seq("ld", "-mllvm", precision, "-o", "app"),
      ThinLTOCache.withoutLibraries(
        Seq("ld", "-lm", "-mllvm", precision, "-lpthread", "-o", "app")
      )
    )
    assertEquals(
      Seq("lld-link", "-out:app.exe", "-opt:lldlto=3"),
      ThinLTOCache.withoutLibraries(
        Seq("lld-link", "-out:app.exe", "m.lib", "-opt:lldlto=3", "dbghelp.lib")
      )
    )
  }

  private def withHostConfig(f: Config => Unit): Unit = {
    val base = Files.createTempDirectory("thin lto, cache")
    try {
      val host = config(Discover.targetTriple(Discover.clang()))(identity)
        .withBaseDir(base)
        .withModuleName("app")
        .withLogger(Logger.nullLogger)
      Files.createDirectories(host.workDir)
      f(host)
    } finally IO.deleteRecursive(base)
  }

  private def cacheDirs(config: Config): Seq[Path] =
    Option(config.workDir.resolve("thinlto-cache").toFile.listFiles()).toSeq
      .flatMap(_.toSeq)
      .map(_.toPath)

  private def cacheOptions(
      config: Config,
      libraries: Seq[String] = Seq("-lm")
  ): Seq[String] =
    ThinLTOCache.driverOptions(
      IO.RichPath(config.clang).abs,
      config.linkingOptions ++ libraries
    )(config)

  @Test def usedOnlyWhenWanted(): Unit = withHostConfig { host =>
    def update(f: NativeConfig => NativeConfig) = host.withCompilerConfig(f)
    val withoutCache = Seq(
      update(_.withLTO(LTO.none)),
      update(_.withLTO(LTO.full)),
      update(_.withIncrementalCompilation(false))
    ) ++ Seq(
      "-Wl,-cache_path_lto,/own",
      "-Wl,--thinlto-cache-dir=/own",
      "-Wl,/lldltocache:/own",
      "-Wl,-plugin-opt=cache-dir=/own"
    ).map(option => update(_.withLinkingOptions(Seq(option))))

    withoutCache.foreach { config =>
      assertEquals(Nil, cacheOptions(config))
      assertEquals(Nil, cacheDirs(config))
    }
  }

  @Test def newCacheWhenLinkOptionsChange(): Unit = withHostConfig { host =>
    val first = cacheOptions(host)
    assumeTrue("The linker supports the cache", first.nonEmpty)
    val Seq(dir) = cacheDirs(host)
    assertTrue(first.exists(_.contains(IO.RichPath(dir).abs)))

    assertEquals(first, cacheOptions(host))
    assertEquals(first, cacheOptions(host, Seq("-lm", "-lpthread")))
    assertEquals(Seq(dir), cacheDirs(host))

    def withPrecision(bits: Int) = cacheOptions(
      host.withCompilerConfig(
        _.withLinkingOptions(
          Seq(s"-Wl,-mllvm,-limit-float-precision=$bits")
        )
      )
    )
    val changed = withPrecision(12)
    assertNotEquals(first, changed)
    val Seq(changedDir) = cacheDirs(host)
    assertNotEquals(dir, changedDir)
    assertNotEquals(changed, withPrecision(16))
  }
}
