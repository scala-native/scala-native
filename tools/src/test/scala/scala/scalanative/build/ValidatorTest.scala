package scala.scalanative.build

import java.nio.file.{Files, Path}

import org.junit.Assert._
import org.junit.Test

import Validator.windowsTargetTriple

class ValidatorTest {

  private def validate(
      clang: Path,
      clangPP: Path,
      triple: Option[String],
      compileOptions: Seq[String] = Nil
  ): String = {
    val config = Config.empty
      .withMainClass(Some("Main"))
      .withLogger(Logger.nullLogger)
      .withCompilerConfig(
        _.withClang(clang)
          .withClangPP(clangPP)
          .withTargetTriple(triple)
          .withCompileOptions(compileOptions)
      )
    try {
      Validator.validate(config)
      fail("expected BuildException")
      ""
    } catch { case ex: BuildException => ex.getMessage() }
  }

  private def withMissingToolchain(test: (Path, Path) => Unit): Unit = {
    val dir = Files.createTempDirectory("scalanative-missing-llvm")
    try test(dir.resolve("clang"), dir.resolve("clang++"))
    finally Files.delete(dir)
  }

  @Test def missingClangPathsFail(): Unit = withMissingToolchain {
    (clang, clangPP) =>
      for (triple <- Seq(None, Some("x86_64-unknown-linux-gnu"))) {
        val msg = validate(clang, clangPP, triple)
        assertTrue(msg, msg.contains(s"clang path '$clang' does not exist"))
        assertTrue(
          msg,
          msg.contains(s"clang++ path '$clangPP' does not exist")
        )
      }
  }

  private def withLlvmPrefix(test: (Path, Path) => Unit): Unit = {
    val root = Files.createTempDirectory("scalanative-llvm")
    try {
      val bin = Files.createDirectories(root.resolve("bin"))
      Files.createDirectories(root.resolve("include"))
      Files.createFile(bin.resolve("llvm-config"))
      test(root, Files.createFile(bin.resolve("clang")))
    } finally {
      Files
        .walk(root)
        .sorted(java.util.Comparator.reverseOrder[Path]())
        .forEach(Files.delete(_))
    }
  }

  @Test def llvmDirsOfConfiguredClangAreAccepted(): Unit = withLlvmPrefix {
    (prefix, clang) =>
      val options = Seq(s"-I${prefix.resolve("include")}", "-Qunused-arguments")
      assertEquals(Nil, Validator.mismatchedLlvmDirs(clang, options))
  }

  @Test def llvmDirsOfOtherToolchainAreReported(): Unit = withLlvmPrefix {
    (prefix, _) =>
      withLlvmPrefix { (_, otherClang) =>
        val include = s"-I${prefix.resolve("include")}"
        val lib = s"-L${prefix.resolve("lib")}"
        assertEquals(
          Seq(include -> prefix, lib -> prefix),
          Validator.mismatchedLlvmDirs(otherClang, Seq(include, lib, "-I/x"))
        )
      }
  }

  @Test def targetOf32BitWindowsInCompileOptionsFails(): Unit =
    ConfigTest.withClangTargeting("x86_64-pc-windows-msvc") { config =>
      val clang = config.compilerConfig.clang
      val msg = validate(
        clang,
        clang,
        triple = None,
        compileOptions = Seq("--target=i686-pc-windows-msvc")
      )
      assertTrue(msg, msg.contains("32-bit Windows target"))
    }

  @Test def nonWindowsOr64BitTargetsAreKept(): Unit = {
    for {
      triple <- Seq(
        "x86_64-pc-windows-msvc",
        "aarch64-pc-windows-msvc",
        "i686-unknown-linux-gnu"
      )
      configured <- Seq(false, true)
      host <- Seq[Option[String]](None, Some("x86_64"))
    } assertEquals(Right(None), windowsTargetTriple(triple, configured, host))
  }

  @Test def default32BitWindowsTargetUsesHostArch(): Unit = {
    assertEquals(
      Right(Some("x86_64-pc-windows-msvc")),
      windowsTargetTriple("i686-pc-windows-msvc", false, Some("x86_64"))
    )
    assertEquals(
      Right(Some("x86_64-pc-windows-msvc19.37.32824")),
      windowsTargetTriple(
        "i686-pc-windows-msvc19.37.32824",
        false,
        Some("x86_64")
      )
    )
    assertEquals(
      Right(Some("aarch64-w64-windows-gnu")),
      windowsTargetTriple("i386-w64-windows-gnu", false, Some("aarch64"))
    )
  }

  @Test def unsupported32BitWindowsTargetFails(): Unit = {
    for {
      (configured, host) <- Seq[(Boolean, Option[String])](
        true -> Some("x86_64"),
        false -> Some("i386"),
        false -> None
      )
    } {
      val result =
        windowsTargetTriple("i686-pc-windows-msvc", configured, host)
      assertTrue(
        result.toString,
        result.left.exists(_.contains("32-bit Windows target"))
      )
    }
  }
}
