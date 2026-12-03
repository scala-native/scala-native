package scala.scalanative.build

import java.nio.file.{Files, Path}

import org.junit.Assert._
import org.junit.Test

class ValidatorTest {

  private def validate(
      clang: Path,
      clangPP: Path,
      triple: Option[String]
  ): String = {
    val config = Config.empty
      .withMainClass(Some("Main"))
      .withLogger(Logger.nullLogger)
      .withCompilerConfig(
        _.withClang(clang).withClangPP(clangPP).withTargetTriple(triple)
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

  private def windowsTarget(
      configured: Option[String],
      detected: String,
      hostArch: Option[String]
  ) = Validator.windowsTargetTriple(configured, detected, hostArch)

  @Test def nonWindowsOr64BitTargetsAreKept(): Unit = {
    for {
      (configured, detected) <- Seq(
        None -> "x86_64-pc-windows-msvc",
        None -> "aarch64-pc-windows-msvc",
        None -> "i686-unknown-linux-gnu",
        Some("x86_64-pc-windows-msvc") -> "i686-pc-windows-msvc"
      )
      host <- Seq(None, Some("x86_64"))
    } assertEquals(Right(None), windowsTarget(configured, detected, host))
  }

  @Test def default32BitWindowsTargetUsesHostArch(): Unit = {
    assertEquals(
      Right(Some("x86_64-pc-windows-msvc")),
      windowsTarget(None, "i686-pc-windows-msvc", Some("x86_64"))
    )
    assertEquals(
      Right(Some("x86_64-pc-windows-msvc19.37.32824")),
      windowsTarget(None, "i686-pc-windows-msvc19.37.32824", Some("x86_64"))
    )
    assertEquals(
      Right(Some("aarch64-w64-windows-gnu")),
      windowsTarget(None, "i386-w64-windows-gnu", Some("aarch64"))
    )
  }

  @Test def explicit32BitWindowsTargetFails(): Unit = {
    for {
      (configured, host) <- Seq(
        Some("i686-pc-windows-msvc") -> Some("x86_64"),
        None -> Some("i386"),
        None -> None
      )
    } {
      val result = windowsTarget(configured, "i686-pc-windows-msvc", host)
      assertTrue(
        result.toString,
        result.left.exists(_.contains("32-bit Windows target"))
      )
    }
  }
}
