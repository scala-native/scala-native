package scala.scalanative.build

import java.nio.file.{Files, Paths}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

class ConfigTest {
  import ConfigTest.withClangTargeting

  @Test def relativeBaseDirIsMadeAbsolute(): Unit = {
    val config = Config.empty.withBaseDir(Paths.get("link/../native"))
    val expected = Paths.get("link/../native").toAbsolutePath()
    assertEquals(expected, config.baseDir)
    assertTrue(config.workDir.isAbsolute())
    assertEquals(expected.resolve("native"), config.workDir)
  }

  @Test def defaultBaseDirIsAbsolute(): Unit = {
    assertTrue(Config.empty.baseDir.isAbsolute())
    assertTrue(Config.empty.workDir.isAbsolute())
  }

  private def targets(config: Config) = (
    config.targetsLinux,
    config.targetsApple,
    config.targetsWindows,
    config.targetsFreeBSD
  )

  // Issue #5597
  @Test def targetIsTakenFromClangWhenNoTripleIsConfigured(): Unit =
    for {
      (triple, expected) <- Seq(
        "aarch64-unknown-linux-gnu" -> ((true, false, false, false)),
        "arm64-apple-darwin25.6.0" -> ((false, true, false, false)),
        "x86_64-pc-windows-msvc" -> ((false, false, true, false)),
        "x86_64-unknown-freebsd14.1" -> ((false, false, false, true))
      )
    } withClangTargeting(triple) { config =>
      assertEquals(triple, expected, targets(config))
    }

  @Test def configuredTripleWinsOverTheOneOfClang(): Unit =
    withClangTargeting("arm64-apple-darwin25.6.0") { config =>
      val configured = config.withCompilerConfig(
        _.withTargetTriple("x86_64-unknown-linux-gnu")
      )
      assertEquals((true, false, false, false), targets(configured))
    }

  @Test def msysAndCygwinAreDetectedFromClang(): Unit =
    for {
      (triple, expected) <- Seq(
        "x86_64-pc-windows-msys" -> ((true, false)),
        "x86_64-pc-windows-cygnus" -> ((false, true)),
        "x86_64-pc-windows-msvc" -> ((false, false))
      )
    } withClangTargeting(triple) { config =>
      assertTrue(triple, config.targetsWindows)
      assertEquals(
        triple,
        expected,
        (config.targetsMsys, config.targetsCygwin)
      )
    }

  @Test def targetIsTakenFromCompileOptions(): Unit = {
    val linux = "--target=aarch64-unknown-linux-gnu"
    def withOptions(options: String*)(config: Config) =
      config.withCompilerConfig(_.withCompileOptions(options))

    assertEquals(
      (true, false, false, false),
      targets(withOptions("-O2", linux)(Config.empty))
    )
    assertEquals(
      "the last option is used",
      (false, false, true, false),
      targets(
        withOptions(linux, "-target", "x86_64-pc-windows-msvc")(Config.empty)
      )
    )
    withClangTargeting("arm64-apple-darwin25.6.0") { config =>
      assertEquals(
        "option wins over clang",
        (true, false, false, false),
        targets(withOptions(linux)(config))
      )
      assertEquals(
        "configured triple wins over option",
        (false, false, false, true),
        targets(
          withOptions(linux)(config).withCompilerConfig(
            _.withTargetTriple("x86_64-unknown-freebsd14.1")
          )
        )
      )
    }
  }

  @Test def hostIsTargetedWithoutClang(): Unit = assertEquals(
    (Platform.isLinux, Platform.isMac, Platform.isWindows, Platform.isFreeBSD),
    targets(Config.empty)
  )
}

object ConfigTest {

  /** Runs the test with a config using a clang which reports given target, like
   *  a cross compiling wrapper does. No target triple is configured.
   */
  def withClangTargeting(triple: String)(test: Config => Unit): Unit = {
    assumeFalse("requires a shell script", Platform.isWindows)
    val dir = Files.createTempDirectory("scalanative-cross-clang")
    val clang = dir.resolve("clang")
    try {
      IO.write(
        clang,
        s"""|#!/bin/sh
            |echo "clang version 20.1.0"
            |echo "Target: $triple"
            |""".stripMargin
      )
      assertTrue(clang.toFile().setExecutable(true))
      test(Config.empty.withCompilerConfig(_.withClang(clang)))
    } finally IO.deleteRecursive(dir)
  }
}
