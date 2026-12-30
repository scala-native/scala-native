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
    val dir = Files.createTempDirectory("gc-stats")

    def start(mode: String, stats: java.nio.file.Path): Process = {
      val builder = new ProcessBuilder(cmd, mode)
        .redirectError(ProcessBuilder.Redirect.INHERIT)
      builder.environment().put("GC_STATS_FILE", stats.toString)
      builder.environment().put("SCALANATIVE_GC_SYNC_TIMEOUT_MS", "2000")
      builder.start()
    }
    def stdoutOf(proc: Process) = new java.io.BufferedReader(
      new java.io.InputStreamReader(proc.getInputStream())
    )
    def awaitExit(mode: String, proc: Process, expected: Int): Unit = {
      assert(proc.waitFor(30, TimeUnit.SECONDS), s"$mode: hung")
      assert(proc.exitValue == expected, s"$mode: exit ${proc.exitValue}")
    }
    def checkRows(mode: String, content: String): Unit = {
      assert(content.endsWith("\n"), s"$mode: incomplete row")
      val lines = content.split("\n").toList
      assert(lines.size > 1, s"$mode: no rows")
      val columns = lines.head.count(_ == ',')
      assert(columns == 3, s"$mode: header ${lines.head}")
      lines.tail
        .find(!_.matches("([a-z_]+,-?[0-9]+|[0-9]+,[0-9]+),[0-9]+,[0-9]+"))
        .foreach(line => throw new AssertionError(s"$mode: broken row $line"))
    }
    def read(path: java.nio.file.Path) = new String(Files.readAllBytes(path))

    // The stats of the first collection must not take the signal over
    for ((name, number) <- Seq("INT" -> 2, "TERM" -> 15)) {
      val stats = dir.resolve(name)
      val proc = start("signal", stats)
      try {
        val out = stdoutOf(proc)
        assert(out.readLine() == "ready", s"SIG$name: not ready")
        // Already written while the program runs
        checkRows("running", read(stats))
        val kill =
          new ProcessBuilder("kill", s"-$name", proc.pid().toString)
        assert(kill.start().waitFor() == 0)
        awaitExit(s"SIG$name", proc, 128 + number)
        assert(out.readLine() == "hook", s"SIG$name: hook did not run")
        checkRows(s"SIG$name", read(stats))
      } finally if (proc.isAlive()) proc.destroyForcibly().waitFor()
    }

    // The children must not wait for a writer that only the parent has
    locally {
      val stats = dir.resolve("fork")
      val proc = start("fork", stats)
      try {
        assert(stdoutOf(proc).readLine() == "done", "fork: a child failed")
        awaitExit("fork", proc, 0)
        checkRows("fork", read(stats))
      } finally if (proc.isAlive()) proc.destroyForcibly().waitFor()
    }

    // Nobody reads the pipe: its writer stalls, the other threads go on
    locally {
      val pipe = dir.resolve("pipe")
      assert(new ProcessBuilder("mkfifo", pipe.toString).start().waitFor() == 0)
      val proc = start("stalled", pipe)
      try {
        val in = Files.newInputStream(pipe)
        try {
          assert(stdoutOf(proc).readLine() == "done", "stalled: aborted")
          val content = new java.io.ByteArrayOutputStream()
          val buffer = new Array[Byte](8192)
          Iterator
            .continually(in.read(buffer))
            .takeWhile(_ >= 0)
            .foreach(content.write(buffer, 0, _))
          awaitExit("stalled", proc, 0)
          checkRows(
            "stalled",
            content.toString("UTF-8").replaceAll("\n+", "\n")
          )
        } finally in.close()
      } finally if (proc.isAlive()) proc.destroyForcibly().waitFor()
    }
  }
}
