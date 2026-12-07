import java.util.concurrent.TimeUnit

import scala.sys.process._

import scala.scalanative.build._

enablePlugins(ScalaNativePlugin)

scalaVersion := {
  val scalaVersion = System.getProperty("scala.version")
  if (scalaVersion == null)
    throw new RuntimeException(
      """|The system property 'scala.version' is not defined.
         |Specify this property using the scriptedLaunchOpts -D.""".stripMargin
    )
  else scalaVersion
}

// What a user debugging a program would build: no optimizations, so that
// every local variable has a location, and all the debug metadata.
nativeConfig ~= {
  _.withMode(Mode.debug)
    .withOptimize(false)
    .withGC(GC.immix)
    .withMultithreading(true)
    .withSourceLevelDebuggingConfig(_.enableAll)
}

/** sbt 1: link output is a [[java.io.File]]; sbt 2: virtual file ref — resolve
 *  with [[xsbti.FileConverter]].
 */
def nativeExecutable(
    linkOutput: Any
)(implicit conv: xsbti.FileConverter): java.io.File =
  linkOutput match {
    case f: java.io.File           => f
    case ref: xsbti.VirtualFileRef => conv.toPath(ref).toFile()
  }

lazy val lldbCheck = inputKey[Unit](
  "Checks what LLDB shows with ScalaNativeLLDBFormatter.py. With " +
    "`unrelated-fault`: that a crash of the program is not taken for a " +
    "safepoint of the garbage collector"
)
lldbCheck := {
  val mode = Def.spaceDelimited("[unrelated-fault]").parsed match {
    case Seq()                  => "values"
    case Seq("unrelated-fault") => "unrelated-fault"
    case other                  =>
      throw new RuntimeException(s"Unknown checks: ${other.mkString(" ")}")
  }
  implicit val conv: xsbti.FileConverter = Keys.fileConverter.value
  val log = streams.value.log
  val binary = nativeExecutable((Compile / nativeLink).value)
  val formatter = Option(System.getProperty("scalanative.lldb.formatter"))
    .getOrElse(
      throw new RuntimeException(
        "The system property 'scalanative.lldb.formatter' is not defined."
      )
    )
  val lldb = sys.env.getOrElse("LLDB", "lldb")
  // Off by default in a debug build, unless the environment says otherwise
  val trapBasedYieldPoints =
    nativeConfig.value.garbageCollectorConfig.trapBasedYieldPoints
      .map(_.toString)
      .getOrElse {
        if (sys.env.contains("SCALANATIVE_GC_TRAP_BASED_YIELDPOINTS")) "unknown"
        else "false"
      }
  val osName = System.getProperty("os.name").toLowerCase

  def silent = ProcessLogger(_ => (), _ => ())
  // A path as one argument of an LLDB command, whatever characters it has
  def quoted(path: String): String =
    "\"" + path.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
  def output(cmd: Seq[String]): Option[String] =
    try Some(Process(cmd).!!(silent))
    catch { case _: Exception => None }

  // Why LLDB cannot be used here, if it cannot
  val unavailable: Option[String] =
    if (osName.contains("win")) Some("not supported on Windows")
    else if (!output(
          Seq(lldb, "--batch", "-o", "script print('lldb-' + 'python')")
        ).exists(_.contains("lldb-python")))
      Some(s"'$lldb' with Python scripting was not found, set LLDB to its path")
    else if (osName.contains("mac") &&
        !output(Seq("DevToolsSecurity", "-status")).exists(
          _.contains("enabled")
        ))
      Some("macOS Developer mode is disabled, see `DevToolsSecurity -enable`")
    else None

  unavailable match {
    case Some(reason) =>
      log.warn(s"LLDB formatter checks skipped: $reason")
    case None =>
      val result =
        java.nio.file.Files.createTempFile("lldb-checks", ".result").toFile()
      IO.delete(result)
      // On macOS the build adds the script to the debug symbols, where LLDB
      // finds it by itself once allowed to load scripts from there
      val module = binary.getName.map(c => if ("-. ".contains(c)) '_' else c)
      val embedded = new File(
        binary.getParentFile,
        s"${binary.getName}.dSYM/Contents/Resources/Python/$module.py"
      )
      if (osName.contains("mac") && !embedded.exists())
        throw new RuntimeException(
          s"The LLDB script was not added as $embedded"
        )
      val loadFormatter =
        if (embedded.exists())
          Seq("-O", "settings set target.load-script-from-symbol-file true")
        else Seq("-o", s"command script import ${quoted(formatter)}")
      val base = baseDirectory.value
      val scalaBinary = scalaBinaryVersion.value
      val checks = (base / "lldb_checks.py").getAbsolutePath
      val cmd = Seq(lldb, "--batch") ++ loadFormatter ++ Seq(
        "-o",
        s"command script import ${quoted(checks)}",
        binary.getAbsolutePath
      )
      val args = new java.util.ArrayList[String]()
      cmd.foreach(args.add(_))
      val builder = new java.lang.ProcessBuilder(args)
        .directory(baseDirectory.value)
        .inheritIO()
      builder.environment().put("LLDB_CHECKS_RESULT", result.getAbsolutePath)
      builder.environment().put("LLDB_CHECKS_SCALA", scalaBinaryVersion.value)
      builder.environment().put("LLDB_CHECKS_MODE", mode)
      builder
        .environment()
        .put("LLDB_CHECKS_TRAPS", trapBasedYieldPoints)
      val process = builder.start()
      // LLDB waits forever when it is not allowed to debug
      if (!process.waitFor(10, TimeUnit.MINUTES)) {
        process.destroyForcibly()
        throw new RuntimeException("LLDB did not finish in time")
      }
      // TEMPORARY: LLDB 18 aborts on Linux, to find out where and over what
      def diagnose(): Unit = {
        def say(text: String): Unit = println(s"[lldb-diag] $text")
        def tail(file: File, lines: Int): Unit =
          if (file.exists())
            Process(Seq("tail", "-n", lines.toString, file.getPath)).!
          else say(s"(no $file)")
        def shell(command: String): Unit = {
          say(s"=== $command")
          try Process(Seq("sh", "-c", command)).!
          catch { case e: Exception => say(e.toString) }
        }
        def attempt(
            title: String,
            options: Seq[String],
            wrapper: Seq[String] = Nil,
            logs: Seq[File] = Nil
        ): Unit = {
          say(s"=== $title")
          val out =
            java.nio.file.Files.createTempFile("lldb-diag", ".result").toFile()
          IO.delete(out)
          val args = new java.util.ArrayList[String]()
          (wrapper ++ Seq(lldb, "--batch") ++ options :+ binary.getAbsolutePath)
            .foreach(args.add(_))
          val builder =
            new java.lang.ProcessBuilder(args).directory(base).inheritIO()
          builder.environment().put("LLDB_CHECKS_RESULT", out.getAbsolutePath)
          builder.environment().put("LLDB_CHECKS_SCALA", scalaBinary)
          builder.environment().put("LLDB_CHECKS_MODE", mode)
          builder.environment().put("LLDB_CHECKS_TRAPS", trapBasedYieldPoints)
          builder
            .environment()
            .put("DEBUGINFOD_URLS", "https://debuginfod.ubuntu.com")
          val process = builder.start()
          if (!process.waitFor(6, TimeUnit.MINUTES)) {
            process.destroyForcibly()
            say("did not finish in time")
          } else say(s"exit code ${process.exitValue()}")
          say("result:")
          tail(out, 8)
          say("progress:")
          tail(new File(out.getPath + ".progress"), 6)
          logs.foreach { log =>
            say(s"log $log:")
            tail(log, 150)
          }
        }
        say("progress of the run that failed:")
        tail(new File(result.getPath + ".progress"), 30)
        val importChecks = Seq("-o", s"command script import ${quoted(checks)}")
        val plainRun =
          Seq("breakpoint set -n main", "run", "bt", "process kill")
            .flatMap(Seq("-o", _))
        val formatterRun = Seq(
          "breakpoint set -n main",
          "run",
          "bt",
          "thread list",
          "process kill"
        ).flatMap(Seq("-o", _))
        attempt("no scripts, run to main", plainRun)
        attempt("the formatter, run to main", loadFormatter ++ formatterRun)
        attempt(
          "the formatter without the threads of continuations, run to main",
          loadFormatter ++ Seq(
            "-o",
            "settings clear target.process.python-os-plugin-path"
          ) ++ formatterRun
        )
        attempt(
          "checks without the threads of continuations",
          loadFormatter ++ Seq(
            "-o",
            "settings clear target.process.python-os-plugin-path"
          ) ++ importChecks
        )
        attempt(
          "checks without the stop hook",
          loadFormatter ++ Seq(
            "-o",
            "settings set auto-confirm true",
            "-o",
            "target stop-hook delete"
          ) ++ importChecks
        )
        attempt(
          "checks without the type formatters",
          loadFormatter ++ Seq("-o", "type category disable Scala") ++
            importChecks
        )
        val lldbLog =
          java.nio.file.Files.createTempFile("lldb", ".log").toFile()
        val remoteLog =
          java.nio.file.Files.createTempFile("gdb-remote", ".log").toFile()
        attempt(
          "checks, with the logs of LLDB",
          Seq(
            "-o",
            s"log enable -n -F -f ${quoted(lldbLog.getPath)} lldb all",
            "-o",
            s"log enable -n -f ${quoted(remoteLog.getPath)} gdb-remote process packets"
          ) ++ loadFormatter ++ importChecks,
          logs = Seq(lldbLog, remoteLog)
        )
        shell(s"$lldb --version; command -v $lldb gdb objdump")
        val library = "/lib/x86_64-linux-gnu/liblldb-18.so.1"
        def calls(from: String, to: String) = shell(
          s"objdump -d -C --no-show-raw-insn --start-address=$from " +
            s"--stop-address=$to $library | grep -E 'call|^0' | cut -c 1-200"
        )
        shell(
          s"objdump -d -C --no-show-raw-insn --start-address=0x5d7080 " +
            s"--stop-address=0x5d70f0 $library | cut -c 1-200"
        )
        calls("0x47b000", "0x47c2a0")
        calls("0x4f9d00", "0x4f9dc0")
        if (output(Seq("gdb", "--version")).isDefined)
          attempt(
            "checks, in gdb",
            loadFormatter ++ importChecks,
            wrapper = Seq(
              "gdb",
              "-batch",
              "-ex",
              "set debuginfod enabled on",
              "-ex",
              "run",
              "-ex",
              "bt",
              "--args"
            )
          )
      }
      if (!result.exists()) diagnose()
      val outcome =
        if (result.exists()) IO.read(result).trim
        else s"no result was written, LLDB exited with ${process.exitValue()}"
      IO.delete(result)
      if (outcome != "OK")
        throw new RuntimeException(s"LLDB formatter checks failed: $outcome")
      log.info("LLDB formatter checks passed")
  }
}
