package org.scalanative.testsuite.javalib.lang

import java.io.IOException
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.util.concurrent.TimeUnit

import scala.io.{Codec, Source}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{After, Before, Test}

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform._

import scala.scalanative.junit.utils.CollectionConverters._

class ProcessBatchFileTest {
  import ProcessUtils.readInputStream

  private var dir: Path = _

  // `echo([%1]` is only safe if arguments with special characters are quoted
  private val script = Seq(
    "@echo off",
    "chcp 65001 >nul",
    ":next",
    "if [%1]==[] goto :eof",
    "echo([%1]",
    "shift",
    "goto next"
  ).mkString("", "\r\n", "\r\n")

  private def marker = dir.resolve("marker").toFile()

  @Before def setUp(): Unit = {
    assumeTrue("batch files are a Windows feature", isWindows)
    dir = Files.createTempDirectory("process-batch")
    Files.write(dir.resolve("echo.bat"), script.getBytes(UTF_8))
    Files.write(dir.resolve("echo.cmd"), script.getBytes(UTF_8))
  }

  @After def tearDown(): Unit = if (dir != null) {
    dir.toFile().listFiles().foreach(_.delete())
    Files.delete(dir)
  }

  private def start(program: String, args: Seq[String]): Process = {
    val command = (program +: args).toJavaList
    new ProcessBuilder(command).directory(dir.toFile()).start()
  }

  private def run(program: String, args: Seq[String]): Seq[String] = {
    val proc = start(program, args)
    val out = Source.fromInputStream(proc.getInputStream())(Codec.UTF8).mkString
    val err = readInputStream(proc.getErrorStream())
    assertTrue("timeout", proc.waitFor(30, TimeUnit.SECONDS))
    assertEquals("stderr", "", err)
    assertEquals("exit code", 0, proc.exitValue())
    out.split("\r\n").toSeq.filter(_.nonEmpty).map { line =>
      assertTrue(line, line.startsWith("[") && line.endsWith("]"))
      unquoted(line.substring(1, line.length - 1))
    }
  }

  private def unquoted(arg: String) =
    if (arg.length >= 2 && arg.startsWith("\"") && arg.endsWith("\""))
      arg.substring(1, arg.length - 1)
    else arg

  private def assertRoundTrip(program: String, args: Seq[String]): Unit = {
    assertEquals(args.map(unquoted), run(program, args))
    assertFalse("injected command ran", marker.exists())
  }

  private def batchPath(name: String) = dir.resolve(name).toString

  @Test def ordinaryArguments(): Unit = {
    val args = Seq(
      "plain",
      "two words",
      " ",
      "",
      "tab\tseparated",
      "\"already quoted\"",
      """C:\some dir\file.txt""",
      """trailing\"""
    )
    assertRoundTrip(batchPath("echo.bat"), args)
    assertRoundTrip(batchPath("echo.cmd"), args)
  }

  @Test def missingBatchFile(): Unit = {
    assertThrows(
      classOf[IOException],
      start(batchPath("missing.bat"), Seq("x"))
    )
  }

  // The JVM passes these to cmd.exe unescaped unless
  // -Djdk.lang.Process.allowAmbiguousCommands=false is set.
  private def assumeNotJVM() =
    assumeFalse("JVM passes cmd.exe metacharacters through", executingInJVM)

  private val specialArguments = Seq(
    "a&cd>marker",
    "&cd>marker",
    "|cd>marker",
    "a>marker",
    "a<b",
    "(x)",
    "^",
    "a^b",
    "a^&b",
    "%PATH%",
    "%CD%",
    "50%",
    "%",
    "%%",
    "%~1",
    "%%PATH%%",
    "!PATH!",
    ",",
    ";",
    "=",
    "a,b;c=d",
    """a b\""",
    """a\ b\\""",
    "\"&cd>marker\"",
    "\"%PATH%\"",
    "zażółć gęślą jaźń"
  )

  @Test def specialCharactersAreLiteral(): Unit = {
    assumeNotJVM()
    assertRoundTrip(batchPath("echo.bat"), specialArguments)
  }

  @Test def batchFileDetection(): Unit = {
    assumeNotJVM()
    val args = Seq("a&cd>marker", "%PATH%")
    for (name <- Seq("ECHO.BAT", "Echo.Cmd", "echo.bat.", "echo.cmd. .")) {
      assertRoundTrip(batchPath(name), args)
    }
  }

  @Test def unsafeArgumentsAreRejected(): Unit = {
    assumeNotJVM()
    val rejected = Seq(
      "\"",
      "a\"b",
      "a\"\"b",
      "\"&cd>marker",
      "a\"&cd>marker\"",
      "x\\\"",
      "\"a\"b\"",
      "a\nb",
      "a\n cd>marker",
      "a\rb",
      "a\u0000b"
    )
    for (arg <- rejected) {
      assertThrows(
        classOf[IOException],
        start(batchPath("echo.bat"), Seq("ok", arg))
      )
    }
    assertFalse("injected command ran", marker.exists())
  }
}
