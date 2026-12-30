import java.io.File
import java.nio.file.Files
import java.util.Locale
import java.util.concurrent.TimeUnit

val osName = System
  .getProperty("os.name", "unknown")
  .toLowerCase(Locale.ROOT)
val isWindows = osName.startsWith("windows")

scalaVersion := {
  val scalaVersion = System.getProperty("scala.version")
  if (scalaVersion == null)
    throw new RuntimeException(
      """|The system property 'scala.version' is not defined.
         |Specify this property using the scriptedLaunchOpts -D.""".stripMargin
    )
  else scalaVersion
}

enablePlugins(ScalaNativePlugin)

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

val runTestDeleteOnExit =
  taskKey[Unit]("run test checking if shutdown hook is exucuted")
runTestDeleteOnExit := {
  implicit val conv: xsbti.FileConverter = Keys.fileConverter.value
  val cmd = nativeExecutable((Compile / nativeLink).value).toString
  val file = Files.createTempFile("foo", "")
  assert(Files.exists(file))
  val proc = new ProcessBuilder(cmd, file.toString).start()
  assert(proc.waitFor(5, TimeUnit.SECONDS))
  assert(proc.exitValue == 0)
  assert(!Files.exists(file))
}

def checkThreadsJoin(cmd: String, joinInMain: Boolean): Unit = {
  val joinArg = if (joinInMain) "--join" else ""
  val outFile = Files.createTempFile("proc-out", ".log").toFile()
  val errFile = Files.createTempFile("proc-err", ".log").toFile()
  val proc =
    new ProcessBuilder(cmd, joinArg)
      .redirectOutput(outFile)
      .redirectError(errFile)
      .start()
  def stdout = scala.io.Source.fromFile(outFile).mkString
  def stderr = scala.io.Source.fromFile(errFile).mkString
  Thread.sleep(3000)
  assert(proc.isAlive(), s"exited too early, stderr: $stderr")
  proc.destroy()
  // Shared CI runners can stall for more than a second
  if (!proc.waitFor(10, TimeUnit.SECONDS)) {
    proc.destroyForcibly()
    throw new AssertionError(
      s"joinInMain=$joinInMain: still running 10s after destroy, " +
        s"stdout: $stdout, stderr: $stderr"
    )
  }
  assert(proc.exitValue != 0)
  println(stdout)
  System.err.println(stderr)
  val matched = raw"On shutdown:(\d)".r.findAllMatchIn(stdout).toSeq
  assert(matched.size == 8)
  assert(matched.map(_.group(1)).distinct.size == 8)
}
val runTestThreadsJoin = taskKey[Unit]("test multithreaded shutdown")
runTestThreadsJoin := {
  if (isWindows)
    System.err.println(
      "Not testing multithreaded shutdown on Windows - it can deadlock during the GC, due to the lack of signals blocking"
    )
  else {
    implicit val conv: xsbti.FileConverter = Keys.fileConverter.value
    val cmd = nativeExecutable((Compile / nativeLink).value).toString
    checkThreadsJoin(cmd, joinInMain = true)
    checkThreadsJoin(cmd, joinInMain = false)
  }
}

val runTestThrowInMain = taskKey[Unit](
  "test shutdown hooks and atexit callbacks run after main throws"
)
runTestThrowInMain := {
  implicit val conv: xsbti.FileConverter = Keys.fileConverter.value
  val cmd = nativeExecutable((Compile / nativeLink).value).toString
  val errFile = Files.createTempFile("proc-err", ".log").toFile()
  val proc = new ProcessBuilder(cmd).redirectError(errFile).start()
  try assert(proc.waitFor(5, TimeUnit.SECONDS))
  finally if (proc.isAlive()) proc.destroyForcibly().waitFor()
  val stderr = scala.io.Source.fromFile(errFile).mkString
  System.err.println(stderr)
  assert(proc.exitValue == 1, s"exit code: ${proc.exitValue}")
  assert(stderr.contains("java.lang.RuntimeException: boom"))
  assert(stderr.contains("shutdown hook ran"))
  assert(stderr.contains("atexit callback ran"))
}

val runTestQueueWithThreads = taskKey[Unit](
  "test multithreaded shutdown in mixed environement using Queue and Threads scheduling"
)
runTestQueueWithThreads := {
  implicit val conv: xsbti.FileConverter = Keys.fileConverter.value
  val cmd = nativeExecutable((Compile / nativeLink).value).toString
  val proc = new ProcessBuilder(cmd).start()
  assert(proc.waitFor(5, TimeUnit.SECONDS))
  assert(proc.exitValue == 0)
}

val runTestConsoleCtrl = taskKey[Unit](
  "test shutdown hooks run once on Windows console control events"
)
runTestConsoleCtrl := {
  implicit val conv: xsbti.FileConverter = Keys.fileConverter.value
  val cmd = nativeExecutable((Compile / nativeLink).value).toString
  val outFile = Files.createTempFile("proc-out", ".log").toFile()
  val proc = new ProcessBuilder(cmd, cmd)
    .redirectOutput(outFile)
    .redirectError(ProcessBuilder.Redirect.INHERIT)
    .start()
  try assert(proc.waitFor(5, TimeUnit.MINUTES))
  finally if (proc.isAlive()) proc.destroyForcibly().waitFor()
  val stdout = scala.io.Source.fromFile(outFile).mkString
  println(stdout)
  assert(proc.exitValue == 0, s"exit code: ${proc.exitValue}")
  val lines = stdout.split("\r?\n")
  if (!isWindows) assert(lines.contains("skipped"))
  else
    for {
      (mode, code) <- Seq("c" -> 130, "break" -> 149, "close" -> 143)
      (line, expected) <- Seq(
        s"hook start $mode" -> 1,
        s"hook done $mode" -> 1,
        s"not interrupted $mode" -> 0,
        s"exit $mode $code" -> 1
      )
    } assert(lines.count(_ == line) == expected, line)
}

val runTestSignalShutdown = taskKey[Unit](
  "test shutdown hooks run on SIGINT, SIGTERM and SIGHUP while threads go on"
)
runTestSignalShutdown := {
  if (isWindows)
    System.err.println("Not testing signal shutdown on Windows")
  else {
    implicit val conv: xsbti.FileConverter = Keys.fileConverter.value
    val cmd = nativeExecutable((Compile / nativeLink).value).toString
    val errFile = Files.createTempFile("proc-err", ".log").toFile()
    errFile.deleteOnExit()
    // Returns the stdout after `ready`, the exit code and the stderr
    def sendSignal(
        name: String,
        mode: String = "allocating"
    ): (List[String], Int, String) = {
      val proc = new ProcessBuilder(cmd, mode).redirectError(errFile).start()
      try {
        val out = new java.io.BufferedReader(
          new java.io.InputStreamReader(proc.getInputStream())
        )
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!out.ready() && proc.isAlive() && System.nanoTime() < deadline)
          Thread.sleep(10)
        assert(
          out.ready() && out.readLine() == "ready",
          s"SIG$name $mode: not ready"
        )
        Thread.sleep(30)
        val kill = new ProcessBuilder("kill", s"-$name", proc.pid().toString)
        assert(kill.start().waitFor() == 0)
        if (mode == "normal-exit") {
          proc.getOutputStream.write(1)
          proc.getOutputStream.close()
        }
        assert(proc.waitFor(10, TimeUnit.SECONDS), s"SIG$name $mode: hung")
        val lines =
          Iterator.continually(out.readLine()).takeWhile(_ != null).toList
        val source = scala.io.Source.fromFile(errFile)
        try { (lines, proc.exitValue, source.mkString) }
        finally source.close()
      } finally if (proc.isAlive()) proc.destroyForcibly().waitFor()
    }
    if (nativeConfig.value.multithreading.contains(false)) {
      for ((name, number) <- Seq("HUP" -> 1, "INT" -> 2, "TERM" -> 15)) {
        val (lines, exitCode, stderr) = sendSignal(name)
        assert(
          lines == List("hook: unwound"),
          s"SIG$name: stdout $lines, stderr: $stderr"
        )
        assert(exitCode == 128 + number, s"SIG$name: exit $exitCode")
      }
    } else {
      // The signals that run the hooks on the JVM
      for ((name, number) <- Seq("HUP" -> 1, "INT" -> 2, "TERM" -> 15);
          run <- 1 to 5) {
        val (lines, exitCode, stderr) = sendSignal(name)
        assert(
          lines == List("hook: unwound"),
          s"SIG$name run $run: stdout $lines, stderr: $stderr"
        )
        assert(exitCode == 128 + number, s"SIG$name run $run: exit $exitCode")
      }
      // Main has already parked waiting for a worker, or completes with a
      // normal/exceptional exit after the dispatcher claims shutdown.
      for ((mode, expectedLine, expectedCode) <- Seq(
            ("parked", "hook: unwound", 143),
            ("queued", "hook: unwound", 143),
            ("throw", "hook: unwound", 143),
            ("closed-standard", "hook: unwound", 143),
            ("explicit-exit", "hook: exit waited", 143),
            ("normal-exit", "hook: normal exit", 7)
          )) {
        val (lines, exitCode, stderr) = sendSignal("TERM", mode)
        assert(
          lines == List(expectedLine),
          s"$mode: stdout $lines, stderr: $stderr"
        )
        assert(exitCode == expectedCode, s"$mode: exit $exitCode")
        if (mode == "throw") assert(stderr.contains("main failed"))
      }
      val (lines, exitCode, stderr) = sendSignal("HUP", "forged-wakeup")
      assert(
        lines == List("hook: unwound"),
        s"forged wakeup: stdout $lines, stderr: $stderr"
      )
      assert(exitCode == 129, s"forged wakeup: exit $exitCode")
    }
    // Other terminating signals kill the process without hooks, as on the JVM
    for (name <- Seq("USR1", "ALRM")) {
      val (lines, exitCode, stderr) = sendSignal(name)
      assert(lines.isEmpty, s"SIG$name: stdout $lines, stderr: $stderr")
      assert(exitCode > 128, s"SIG$name: exit $exitCode")
    }
  }
}

val runTestGCStats = taskKey[Unit](
  "test GC stats keep shutdown hooks, forks and collections working"
)
runTestGCStats := {
  if (isWindows)
    System.err.println("Not testing GC stats with signals and forks on Windows")
  else {
    implicit val conv: xsbti.FileConverter = Keys.fileConverter.value
    val cmd = nativeExecutable((Compile / nativeLink).value).toString
    val isCommix = nativeConfig.value.gc == scala.scalanative.build.GC.commix
    val dir = Files.createTempDirectory("gc-stats")

    type Path = java.nio.file.Path
    def read(path: Path) = new String(Files.readAllBytes(path))

    // One deadline for all that is expected of a program, nothing blocks here
    class Program(
        name: String,
        args: Seq[String],
        stats: Path,
        stderr: ProcessBuilder.Redirect
    ) {
      private val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60)
      private val out = Files.createTempFile(dir, "out", ".log")
      val process: Process = {
        val builder = new ProcessBuilder((cmd +: args): _*)
          .redirectOutput(out.toFile())
          .redirectError(stderr)
        builder.environment().put("GC_STATS_FILE", stats.toString)
        builder.environment().put("SCALANATIVE_GC_SYNC_TIMEOUT_MS", "2000")
        builder.start()
      }
      def await(what: String)(condition: => Boolean): Unit =
        while (!condition) {
          assert(System.nanoTime() < deadline, s"$name: no $what in time")
          Thread.sleep(10)
        }
      def awaitLines(lines: String*): Unit = await(lines.mkString(", ")) {
        val exited = !process.isAlive()
        val done = read(out) == lines.map(_ + "\n").mkString
        assert(done || !exited, s"$name: exited, stdout: ${read(out)}")
        done
      }
      def awaitExit(expected: Int): Unit = {
        await("exit")(!process.isAlive())
        assert(process.exitValue == expected, s"$name: ${process.exitValue}")
      }
    }
    def withProgram(
        name: String,
        args: Seq[String],
        stats: Path,
        stderr: ProcessBuilder.Redirect = ProcessBuilder.Redirect.INHERIT
    )(check: Program => Unit): Unit = {
      val program = new Program(name, args, stats, stderr)
      try check(program)
      finally
        if (program.process.isAlive())
          program.process.destroyForcibly().waitFor(10, TimeUnit.SECONDS)
    }
    def tool(command: String*): Unit = {
      val process = new ProcessBuilder(command: _*).inheritIO().start()
      try
        assert(
          process.waitFor(10, TimeUnit.SECONDS) && process.exitValue == 0,
          command.mkString(" ")
        )
      finally process.destroyForcibly()
    }
    def checkRows(name: String, content: String): Unit = {
      assert(content.endsWith("\n"), s"$name: incomplete row")
      val lines = content.split("\n").toList
      assert(lines.size > 1, s"$name: no rows")
      val columns = lines.head.count(_ == ',')
      assert(columns == 3, s"$name: header ${lines.head}")
      lines.tail
        .find(!_.matches("([a-z_]+,-?[0-9]+|[0-9]+,[0-9]+),[0-9]+,[0-9]+"))
        .foreach(line => throw new AssertionError(s"$name: broken row $line"))
    }

    // The stats of the first collection must not take the signal over
    for ((name, number) <- Seq("INT" -> 2, "TERM" -> 15)) {
      val stats = dir.resolve(name)
      withProgram(s"SIG$name", Seq("signal"), stats) { program =>
        program.awaitLines("ready")
        // Written while the program runs
        program.await("rows")(read(stats).count(_ == '\n') > 1)
        tool("kill", s"-$name", program.process.pid().toString)
        program.awaitExit(128 + number)
        program.awaitLines("ready", "hook")
        checkRows(s"SIG$name", read(stats))
      }
    }

    // The children must not wait for a writer that only the parent has. Only
    // the files of the GC threads can be opened next to a directory.
    val onlyThreads = Files.createDirectory(dir.resolve("only-threads"))
    for ((stats, rows) <- Seq(
          dir.resolve("fork") -> Some("fork"),
          onlyThreads -> (if (isCommix) Some("only-threads.t0") else None)
        ))
      withProgram(s"fork, $stats", Seq("fork"), stats) { program =>
        program.awaitLines("done")
        program.awaitExit(0)
        rows.foreach(name => checkRows(name, read(dir.resolve(name))))
      }

    // Neither collections nor the exit wait for a pipe nobody reads
    for (suffix <- if (isCommix) Seq("", ".t0") else Seq("");
        drained <- Seq(true, false)) {
      val name = s"stalled$suffix, drained: $drained"
      val stats = dir.resolve(s"stalled$suffix-$drained")
      val pipe = dir.resolve(s"${stats.getFileName}$suffix")
      val content = Files.createTempFile(dir, "content", ".csv")
      tool("mkfifo", pipe.toString)
      // Lets the program open the pipe, but reads it only after a line
      val reader = new ProcessBuilder(
        "sh",
        "-c",
        "exec 3<\"$0\"; read -r line && cat <&3",
        pipe.toString
      ).redirectOutput(content.toFile())
        .redirectError(ProcessBuilder.Redirect.INHERIT)
        .start()
      // The GC logs to a stalled stderr: a pipe nobody reads, or the same one
      val stderr =
        if (drained) ProcessBuilder.Redirect.PIPE
        else ProcessBuilder.Redirect.appendTo(pipe.toFile())
      try
        withProgram(name, Seq("stalled", pipe.toString), stats, stderr) {
          program =>
            program.awaitLines("done")
            if (drained) {
              reader.getOutputStream().write('\n')
              reader.getOutputStream().flush()
              // The exit does not wait long for a slow reader
              program.await("rows")(read(content).exists(_.isDigit))
            }
            program.process.getOutputStream().close()
            program.awaitExit(0)
            if (drained) {
              program.await("end of the pipe")(!reader.isAlive())
              checkRows(
                name,
                read(content).replaceAll("\n+", "\n").stripPrefix("\n")
              )
            }
        }
      finally reader.destroyForcibly()
    }
  }
}
