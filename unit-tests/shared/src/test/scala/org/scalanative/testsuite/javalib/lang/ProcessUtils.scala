package org.scalanative.testsuite.javalib.lang

import java.io.InputStream
import java.lang._
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Paths}
import java.util.concurrent.TimeUnit

import scala.io.Source

import org.junit.Assert._

import org.scalanative.testsuite.utils.Platform._

object ProcessUtils {
  def readInputStream(s: InputStream) = Source.fromInputStream(s).mkString

  final val EOL = System.lineSeparator()

  // Termux has no /bin. Use its installed shell for both JVM and native tests.
  val unixBinDir = sys.env
    .get("PREFIX")
    .filter(_ => !Files.isExecutable(Paths.get("/bin/sh")))
    .map(prefix => s"$prefix/bin")
    .getOrElse("/bin")

  val shellCommand = s"$unixBinDir/sh"

  private val originalResourceDir = Paths
    .get(
      System.getProperty("user.dir"),
      if (executingInJVM) "../.." else "unit-tests",
      "shared",
      "src",
      "test",
      "resources",
      "process",
      if (isWindows) "windows" else "unix"
    )
    .toFile()
    .getCanonicalFile

  val resourceDir = {
    if (!isWindows && unixBinDir != "/bin") {
      // Keep executable fixtures and PATH-override tests working without
      // changing checked-in resources or adding a synthetic /bin to Termux.
      val dir = Files.createTempDirectory("process-fixtures")
      dir.toFile.deleteOnExit()
      originalResourceDir.listFiles().foreach { source =>
        val text = new String(Files.readAllBytes(source.toPath), UTF_8)
          .replace("#!/bin/sh", s"#!$shellCommand")
          .replace("/bin:/usr/bin", unixBinDir)
        val destination = dir.resolve(source.getName).toFile
        Files.write(destination.toPath, text.getBytes(UTF_8))
        destination.setExecutable(true)
        destination.deleteOnExit()
      }
      dir.toFile.getCanonicalPath
    } else originalResourceDir.getCanonicalPath
  }

  val scripts = Scripts.values.map(_.filename)

  def processForCommand(args: String*): ProcessBuilder = {
    if (isWindows)
      new ProcessBuilder((Seq("cmd", "/c") ++ args): _*)
    else
      new ProcessBuilder(args: _*)
  }

  def processSleep(seconds: Double): ProcessBuilder = {
    if (isWindows) {
      /* `cmd /c timeout` fails with redirected stdin, and `powershell` can
       * take ~25s just to start on Windows arm64 CI runners. Native
       * `ping` sends one echo per second, so n echoes take ~(n - 1)s;
       * sub-second sleeps round to a near-immediate exit.
       */
      val echoes = 1L + Math.max(0L, Math.round(seconds))
      new ProcessBuilder(
        "ping",
        "-n",
        echoes.toString(),
        "-w",
        "1000",
        "127.0.0.1"
      )
    } else processForCommand("sleep", seconds.toString())
  }

  /** A process that runs until it is destroyed. Its output shows that it has
   *  started: NetBSD can lose a signal sent before that. See issue #2759.
   */
  def processForDestruction(): Process =
    if (isWindows) {
      val proc = processForCommand("ping", "-n", "20", "127.0.0.1").start()
      // `cmd` has started `ping` when there is a byte of output.
      proc.getInputStream().read()
      proc
    } else {
      val proc = processForCommand("cat").start()
      proc.getOutputStream().write('x')
      proc.getOutputStream().flush()
      assertEquals("echo of cat", 'x'.toInt, proc.getInputStream().read())
      proc
    }

  // `sleep` may be a link to a multicall binary, e.g. on Termux
  private lazy val sleepPaths: Set[String] =
    (sys.env.getOrElse("PATH", "").split(':') :+ unixBinDir)
      .map(dir => Paths.get(dir, "sleep"))
      .filter(p => Files.exists(p))
      .map(_.toRealPath().toString)
      .toSet

  /** Is `cmd`, as reported by `ProcessHandle.Info`, the Unix `sleep` program */
  def isSleep(cmd: String): scala.Boolean =
    cmd.contains("sleep") || sleepPaths(cmd)

  def processForScript(script: Scripts.Entry, args: String*): ProcessBuilder =
    processForCommand(
      (Paths.get(resourceDir, script.filename).toString +: args): _*
    )

  def processForCommand(script: Scripts.Entry, args: String*): ProcessBuilder =
    processForCommand((script.cmd +: args): _*)

  def assertProcessExitOrTimeout(process: Process): Unit = {
    // Suspend execution of the test until either the specified
    // process has exited or a reasonable wait period has timed out.
    //
    // A waitFor() prevents zombie processes and makes the exit value
    // available. A timed waitfor means the test will eventually complete,
    // even if there is a problem with the underlying process.
    //
    // In the normal case, the process will exit within milliseconds or less.
    // The timeout will not increase the expected execution time of the test.
    //
    // Ten seconds is an order of magnitude guess for a "reasonable"
    // completion time.  If a process expected to exit in milliseconds
    // takes that three orders of magnitude longer, it must be reported.

    val tmo = 30
    val tmUnit = TimeUnit.SECONDS

    assertTrue(
      s"Process took more than $tmo ${tmUnit.name} to exit.",
      process.waitFor(tmo, tmUnit)
    )
  }
  object Scripts {
    final class Entry(name: String, noExt: Boolean = false) {
      def filename =
        if (noExt) name
        else withScriptExt(name)

      def cmd =
        if (isWindows) name
        else filename

      private def withScriptExt(str: String) =
        if (isWindows) str + ".bat"
        else str + ".sh"

    }
    val echo = new Entry("echo")
    val err = new Entry("err")
    val hello = new Entry("hello")
    val ls = new Entry(if (isWindows) "dir" else "ls", noExt = true)

    val values = Set(echo, err, hello, ls)
  }

  def trunc(str: String, len: Int = 100): String =
    str.substring(0, Math.min(len, str.length))

}
