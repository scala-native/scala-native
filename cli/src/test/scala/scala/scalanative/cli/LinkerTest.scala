package scala.scalanative.cli

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}

import org.junit.Assert._
import org.junit.{AfterClass, BeforeClass, Test}

import scala.scalanative.NIRCompiler
import scala.scalanative.build.IO
import scala.scalanative.buildinfo.{ScalaNativeBuildInfo => ToolsBuildInfo}

/** Links programs through `scala-native-ld` the same way scala-cli does. */
class LinkerTest {
  import LinkerTest._

  private def isWindows =
    System.getProperty("os.name").toLowerCase.startsWith("windows")

  private def ld(args: String*): Int =
    ScalaNativeLd.run((args ++ classpath).toArray)

  private def withWorkdir(body: Path => Unit): Unit = {
    val dir = Files.createTempDirectory("scala-native-cli-test")
    try body(dir)
    finally IO.deleteRecursive(dir)
  }

  @Test def linkAndRunApplication(): Unit = withWorkdir { dir =>
    val out = dir.resolve(if (isWindows) "app.exe" else "app")
    val code = ld(
      "--outpath",
      out.toString,
      "--workdir",
      dir.toString,
      "--dump",
      "--unspecified",
      "--main",
      "Main"
    )
    assertEquals(0, code)
    assertTrue(Files.exists(dir.resolve("native").resolve("optimized.hnir")))
    assertPrintsHello(dir, out)
  }

  @Test def linkInSeparateProcess(): Unit = withWorkdir { dir =>
    val out = dir.resolve(if (isWindows) "app.exe" else "app")
    val args = Seq("--outpath", out.toString, "--workdir", dir.toString)
    val (code, log) =
      runCli(ldMain, args ++ Seq("--main", "Main") ++ classpath: _*)
    assertEquals(log, 0, code)
    assertPrintsHello(dir, out)
  }

  private def assertPrintsHello(dir: Path, out: Path): Unit = {
    assertTrue(Files.exists(out))
    val log = dir.resolve("run.log")
    val proc = new ProcessBuilder(out.toString)
      .redirectErrorStream(true)
      .redirectOutput(log.toFile)
      .start()
    assertEquals(0, proc.waitFor())
    val output = new String(Files.readAllBytes(log), StandardCharsets.UTF_8)
    assertEquals("Hello, World!", output.trim)
  }

  @Test def failsWithoutMain(): Unit = withWorkdir { dir =>
    assertEquals(1, ld("--outpath", dir.resolve("out").toString))
  }

  @Test def failsWithInvalidOption(): Unit = withWorkdir { dir =>
    val out = dir.resolve("out").toString
    assertEquals(1, ld("--outpath", out, "--gc", "fast", "--main", "Main"))
  }

  @Test def failsOnBuildError(): Unit = withWorkdir { dir =>
    val out = dir.resolve("out").toString
    val clang = dir.resolve("no-clang").toString
    assertEquals(1, ld("--outpath", out, "--clang", clang, "--main", "Main"))
  }

  @Test def failsOnOutpathWithoutFileName(): Unit = withWorkdir { dir =>
    assertEquals(1, ld("--outpath", "/", "--main", "Main"))
  }

  @Test def failsWithoutClasspath(): Unit =
    assertEquals(1, ScalaNativeLd.run(Array("--main", "Main")))

  // Runs `main`, which exits the process
  private def runCli(mainClass: String, args: String*): (Int, String) =
    withOutput { log =>
      val program = nativeLd.map(Seq(_)).getOrElse {
        val java = Paths.get(System.getProperty("java.home"), "bin", "java")
        val cp = System.getProperty("scalanative.cli.classpath")
        Seq(java.toString, "-cp", cp, mainClass)
      }
      new ProcessBuilder((program ++ args): _*)
        .redirectErrorStream(true)
        .redirectOutput(log.toFile)
        .start()
        .waitFor()
    }

  private def withOutput(run: Path => Int): (Int, String) = {
    val log = Files.createTempFile("scala-native-cli", ".log")
    try {
      val code = run(log)
      (code, new String(Files.readAllBytes(log), StandardCharsets.UTF_8))
    } finally Files.delete(log)
  }

  @Test def printsVersionAndHelp(): Unit =
    for (main <- ldMain +: Seq(printerMain).filter(_ => nativeLd.isEmpty)) {
      val (versionCode, version) = runCli(main, "--version")
      assertEquals(version, 0, versionCode)
      assertTrue(version, version.contains(ScalaNativeBuildInfo.version))
      val (helpCode, help) = runCli(main, "--help")
      assertEquals(help, 0, helpCode)
      assertTrue(help, help.contains("Usage:"))
    }

  private def printer(args: String*): String = {
    val out = new java.io.ByteArrayOutputStream()
    val code = Console.withOut(new java.io.PrintStream(out, true, "UTF-8")) {
      ScalaNativeP.run(args.toArray)
    }
    assertEquals(0, code)
    out.toString("UTF-8")
  }

  @Test def printerFailures(): Unit = {
    assertEquals(1, ScalaNativeP.run(Array("--cp", classesDir.toString)))
    assertEquals(
      1,
      ScalaNativeP.run(Array("--cp", classesDir.toString, "Nope"))
    )
    assertEquals(
      1,
      ScalaNativeP.run(
        Array("--from-path", "--cp", classesDir.toString, "Nope.nir")
      )
    )
  }

  @Test def printerFailsOnMalformedNIR(): Unit = withWorkdir { dir =>
    Files.write(dir.resolve("Bad.nir"), Array[Byte](1, 2, 3, 4))
    val notADir = dir.resolve("entry.txt")
    Files.write(notADir, Array[Byte](0))
    val bad = Array("--from-path", "--cp", dir.toString, "Bad.nir")
    assertEquals(1, ScalaNativeP.run(bad))
    val unsupported = Array("--from-path", "--cp", notADir.toString, "X.nir")
    assertEquals(1, ScalaNativeP.run(unsupported))
  }

  @Test def printNIRByName(): Unit = {
    val out = printer("--cp", classesDir.toString, "Main$")
    assertTrue(out, out.contains("Main$"))
    assertFalse(out, out.contains("println"))
    val verbose = printer("--cp", classesDir.toString, "-v", "Main$")
    assertTrue(verbose, verbose.contains("println"))
  }

  @Test def printNIRFromPath(): Unit = {
    val out =
      printer("--from-path", "--cp", classesDir.toString, "Main$.nir")
    assertTrue(out, out.contains("Main$"))
  }

  @Test def printNIRFromPathInJar(): Unit = withWorkdir { dir =>
    val jar = dir.resolve("classes.jar")
    val out = new java.util.jar.JarOutputStream(Files.newOutputStream(jar))
    try {
      out.putNextEntry(new java.util.jar.JarEntry("pkg/Main$.nir"))
      out.write(Files.readAllBytes(classesDir.resolve("Main$.nir")))
      out.closeEntry()
    } finally out.close()
    val printed = printer("--from-path", "--cp", jar.toString, "pkg/Main$.nir")
    assertTrue(printed, printed.contains("Main$"))
  }

  @Test def linkDynamicLibrary(): Unit = linkLibrary("library-dynamic")

  @Test def linkStaticLibrary(): Unit = linkLibrary("library-static")

  private def linkLibrary(target: String): Unit = withWorkdir { dir =>
    val out = dir.resolve("lib.out")
    val code = ld(
      "--outpath",
      out.toString,
      "--workdir",
      dir.toString,
      s"--build-target=$target"
    )
    assertEquals(0, code)
    assertTrue(Files.exists(out))
  }
}

object LinkerTest {
  private val ldMain = "scala.scalanative.cli.ScalaNativeLd"
  private val printerMain = "scala.scalanative.cli.ScalaNativeP"
  // Set only on Native, there is no linked program of the printer
  private val nativeLd = Option(System.getenv("SCALANATIVE_LD"))
  private var classesDir: Path = _
  private var classpath: Seq[String] = _

  @BeforeClass def compileSources(): Unit = {
    classesDir = Files.createTempDirectory("scala-native-cli-classes")
    NIRCompiler
      .getCompiler(classesDir)
      .compile(
        """|object Main {
           |  def main(args: Array[String]): Unit = println("Hello, World!")
           |}
           |object Lib {
           |  @scala.scalanative.unsafe.exported
           |  def answer(): Int = 42
           |}
           |""".stripMargin
      )
    classpath = ToolsBuildInfo.nativeRuntimeClasspath.split(File.pathSeparator).toSeq :+
      classesDir.toString
  }

  @AfterClass def cleanup(): Unit =
    if (classesDir != null) IO.deleteRecursive(classesDir)
}
