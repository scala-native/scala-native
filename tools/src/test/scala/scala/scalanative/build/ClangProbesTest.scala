package scala.scalanative.build

import java.nio.file.attribute.FileTime
import java.nio.file.{Files, Path, Paths}
import java.util.concurrent.Executors

import scala.concurrent.duration.Duration
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.sys.process.Process

import org.junit.Assert._
import org.junit.Assume.assumeFalse
import org.junit.{After, Before, Test}

import scala.scalanative.build.IO.RichPath
import scala.scalanative.util.Scope

/** Counts the processes started to ask a fake clang for its version */
class ClangProbesTest extends scala.scalanative.LinkerSpec {

  private var dir: Path = _
  private def clang: Path = dir.resolve("clang")
  private def log: Path = dir.resolve("calls.log")

  /** Contains the default target of the fake clang, if it exists */
  private def defaultTarget: Path = dir.resolve("target")

  /** The fake clang fails while this file exists */
  private def broken: Path = dir.resolve("broken")

  @Before def setup(): Unit = {
    assumeFalse("The fake clang is a shell script", Platform.isWindows)
    dir = Files.createTempDirectory("clang-probes")
    install(version = 18)
  }

  @After def cleanup(): Unit =
    if (dir != null) IO.deleteRecursive(dir)

  private def writeExecutable(path: Path, content: String): Unit = {
    IO.write(path, content)
    assertTrue(path.toFile().setExecutable(true))
  }

  /** Its target is the one of a `--target=` option, if given. Creates an empty
   *  output when it is asked to compile or link.
   */
  private def install(version: Int, path: Path = clang): Unit = {
    // Slow enough for concurrent callers to overlap
    writeExecutable(
      path,
      s"""|#!/bin/sh
          |output=
          |previous=
          |for arg in "$$@"; do
          |  if [ "$$previous" = -o ]; then output="$$arg"; fi
          |  case "$$arg" in
          |    @*) output=$$(sed -n '/^-o$$/{n;s/^"//;s/"$$//;p;}' "$${arg#@}");;
          |  esac
          |  previous="$$arg"
          |done
          |if [ -n "$$output" ]; then echo > "$$output"; exit; fi
          |echo "$$*" >> "$log"
          |sleep 0.1
          |if [ -f "$broken" ]; then exit 1; fi
          |target=x86_64-unknown-linux-gnu
          |if [ -f "$defaultTarget" ]; then target=$$(cat "$defaultTarget"); fi
          |for arg in "$$@"; do
          |  case "$$arg" in --target=*) target="$${arg#--target=}";; esac
          |done
          |echo "clang version $version.1.0"
          |echo "Target: $$target"
          |""".stripMargin
    )
    // Distinct for each version, whatever the resolution of the file system is
    Files.setLastModifiedTime(path, FileTime.fromMillis(version * 100000L))
  }

  private def calls: Seq[String] =
    IO.readFully(log).toList.flatMap(_.split('\n'))

  private def config(options: String*): NativeConfig =
    NativeConfig.empty.withClang(clang).withCompileOptions(options)

  private def hasThreadLocalAddress(config: NativeConfig): Boolean =
    Discover.features.threadLocalAddress(config).isAvailable

  @Test def configsOfOneBuildShareTheAnswer(): Unit = {
    val configs = (1 to 8).map(n => config(s"-DLIBRARY=$n", s"-I/lib$n"))
    val executor = Executors.newFixedThreadPool(configs.size)
    try {
      implicit val ec: ExecutionContext =
        ExecutionContext.fromExecutor(executor)
      val answers = Future.traverse(configs) { config =>
        Future((Discover.targetTriple(config), hasThreadLocalAddress(config)))
      }
      assertEquals(
        Set(("x86_64-unknown-linux-gnu", true)),
        Await.result(answers, Duration.Inf).toSet
      )
    } finally executor.shutdown()
    Discover.checkClangVersion(clang, Logger.nullLogger)
    assertTrue(hasThreadLocalAddress(config()))
    // A script is asked again by the check, which starts a build
    assertEquals(Seq("--version", "--version"), calls)
  }

  @Test def targetOptionsAreAskedSeparately(): Unit = {
    val arm = "--target=aarch64-linux-gnu"
    val riscv = "--target=riscv64-linux-gnu"
    for (_ <- 1 to 3) {
      assertEquals(
        "x86_64-unknown-linux-gnu",
        Discover.targetTriple(config("-O2"))
      )
      assertEquals(
        "aarch64-linux-gnu",
        Discover.targetTriple(config(arm, "-O2"))
      )
      assertEquals("riscv64-linux-gnu", Discover.targetTriple(config(riscv)))
    }
    assertEquals(
      Seq("--version", s"$arm --version", s"$riscv --version"),
      calls
    )
  }

  @Test def checkDoesNotAskUnchangedBinaryAgain(): Unit = {
    val source = dir.resolve("clang.c")
    IO.write(
      source,
      s"""|#include <stdio.h>
          |int main(void) {
          |  FILE *log = fopen("$log", "a");
          |  fputs("binary\\n", log);
          |  fclose(log);
          |  puts("clang version 18.1.0\\nTarget: x86_64-unknown-linux-gnu");
          |  return 0;
          |}
          |""".stripMargin
    )
    val compile =
      Seq(Discover.clang().abs, source.abs, "-o", dir.resolve("clang-18").abs)
    assertEquals(0, Process(compile).!)
    Files.delete(clang)
    Files.createSymbolicLink(clang, dir.resolve("clang-18"))

    for (_ <- 1 to 3) Discover.checkClangVersion(clang, Logger.nullLogger)
    assertTrue(hasThreadLocalAddress(config()))
    assertEquals(Seq("binary"), calls)
  }

  @Test def replacedCompilerIsAskedAgain(): Unit = {
    assertTrue(hasThreadLocalAddress(config()))
    install(version = 15)
    assertFalse(hasThreadLocalAddress(config()))
    assertFalse(hasThreadLocalAddress(config("-O2")))
    assertEquals(2, calls.size)
  }

  @Test def compilerReplacedThroughSymlinkIsAskedAgain(): Unit = {
    val current = dir.resolve("current")
    def select(target: Path) = {
      Files.deleteIfExists(current)
      Files.createSymbolicLink(current, target)
    }
    val other = dir.resolve("clang-15")
    install(version = 15, other)

    val config = NativeConfig.empty.withClang(current)
    select(clang)
    assertTrue(hasThreadLocalAddress(config))
    select(other)
    assertFalse(hasThreadLocalAddress(config))
    assertEquals(2, calls.size)
  }

  @Test def failureIsNotKept(): Unit = {
    Files.createFile(broken)
    for (_ <- 1 to 2)
      assertThrows(
        classOf[BuildException],
        () => { Discover.targetTriple(config()); () }
      )
    assertFalse(hasThreadLocalAddress(config()))
    Files.delete(broken)
    assertEquals("x86_64-unknown-linux-gnu", Discover.targetTriple(config()))
    assertTrue(hasThreadLocalAddress(config()))
    assertEquals(4, calls.size)
  }

  @Test def buildSeesNewTargetOfLauncher(): Unit = {
    val config = Config.empty
      .withLogger(Logger.nullLogger)
      .withBaseDir(dir)
      .withModuleName("test")
      .withMainClass(Some("Main"))
      .withCompilerConfig(_.withClang(clang).withClangPP(clang))
    // Read before the build, as the lookup of an earlier result does
    assertFalse(config.targetsWindows)
    IO.write(defaultTarget, "x86_64-pc-windows-msvc")

    val validated = Validator.validate(config)
    assertTrue(validated.targetsWindows)
    assertEquals("Main.exe", validated.buildPath.getFileName().toString())
    assertEquals(2, calls.size)
  }

  @Test def cachedBuildReturnsArtifactOfNewTarget(): Unit =
    link("A", "object A { def main(args: Array[String]): Unit = () }") {
      (linkedConfig, _) =>
        import scala.concurrent.ExecutionContext.Implicits.global
        var skipped = 0
        val logger = Logger(
          traceFn = _ => (),
          debugFn = _ => (),
          infoFn = msg => if (msg.startsWith("Build skipped")) skipped += 1,
          warnFn = _ => (),
          errorFn = _ => ()
        )
        val config = linkedConfig
          .withLogger(logger)
          .withBaseDir(dir)
          .withModuleName("test")
          .withCompilerConfig(
            _.withTargetTriple(None)
              .withClang(clang)
              .withClangPP(clang)
              .withBuildTarget(BuildTarget.libraryDynamic)
          )
        def build(config: Config): String = Scope { implicit scope =>
          val artifact = Await.result(Build.buildCached(config), Duration.Inf)
          artifact.getFileName().toString()
        }

        // Left by an earlier build, for the target that the config has detected
        assertEquals("libtest.so", config.artifactPath.getFileName().toString())
        IO.write(config.artifactPath, "old")
        IO.write(defaultTarget, "x86_64-apple-darwin20.0.0")

        assertEquals("libtest.dylib", build(config))
        // Told apart by their paths, not only by the time of the build
        Files.setLastModifiedTime(
          config.artifactPath,
          Files.getLastModifiedTime(dir.resolve("libtest.dylib"))
        )
        assertEquals("libtest.dylib", build(config))
        assertEquals(0, skipped)
        // A config that detects the new target finds what was built
        val newConfig = config.withCompilerConfig(_.withClang(clang))
        assertEquals("libtest.dylib", build(newConfig))
        assertEquals(1, skipped)
    }

  @Test def launchersAreToldFromCompilers(): Unit = {
    def launcher(name: String) = Discover.isCompilerLauncher(dir.resolve(name))
    assertTrue("script", launcher("clang"))
    writeExecutable(dir.resolve("clang-18"), "\u007fELF")
    assertFalse("compiler", launcher("clang-18"))
    Files.createSymbolicLink(dir.resolve("cc"), dir.resolve("clang-18"))
    assertFalse("symlink to a compiler", launcher("cc"))
    writeExecutable(dir.resolve("ccache"), "\u007fELF")
    Files.createSymbolicLink(dir.resolve("clang++"), dir.resolve("ccache"))
    assertTrue("symlink to ccache", launcher("clang++"))
    assertTrue("missing", launcher("clang-19"))
  }

  @Test def programsAreFoundAsByWhich(): Unit = {
    val first = Files.createDirectory(dir.resolve("first"))
    val second = Files.createDirectory(dir.resolve("second"))
    val dirs = Seq(dir.resolve("missing"), first, second).map(_.toString)
    Files.createFile(first.resolve("tool")) // not executable
    Files.createDirectory(first.resolve("other"))
    writeExecutable(second.resolve("tool"), "")
    assertEquals(Some(second.resolve("tool")), Discover.which("tool", dirs))
    assertEquals(None, Discover.which("other", dirs))
    assertEquals(None, Discover.which("tool", Nil))
  }

  @Test def emptyPathEntryIsTheCurrentDirectory(): Unit = {
    assertEquals(Seq("/a", "", "/b", ""), Discover.searchDirs("/a::/b:"))
    // Relative to the directory of the build, where the tests run
    val program = Files.createTempFile(Paths.get(""), "program", "")
    try {
      assertTrue(program.toFile().setExecutable(true))
      val name = program.getFileName().toString()
      val found = Discover.which(name, Discover.searchDirs(s"$dir:"))
      assertEquals(
        Some(program.toAbsolutePath()),
        found.map(_.toAbsolutePath())
      )
    } finally Files.delete(program)
  }
}
