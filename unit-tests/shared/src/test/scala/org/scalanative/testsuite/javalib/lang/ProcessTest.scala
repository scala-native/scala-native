package org.scalanative.testsuite.javalib.lang

import java.io._
import java.nio.charset.StandardCharsets
import java.nio.file._
import java.util.concurrent.TimeUnit

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent._
import scala.concurrent.duration._
import scala.io.Source
import scala.sys.{process => sp}
import scala.util.{Failure, Success, Try}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{BeforeClass, Ignore, Test}

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform

import scala.scalanative.junit.utils.AssumesHelper._

import Platform._

class ProcessTest {
  import ProcessUtils._

  @Test def ls(): Unit = {
    val proc =
      if (isWindows) {
        processForCommand(Scripts.ls, "/b", resourceDir).start()
      } else {
        processForCommand(Scripts.ls, resourceDir).start()
      }
    assertProcessExitOrTimeout(proc)
    assertEquals("", readInputStream(proc.getErrorStream()))
    val out = readInputStream(proc.getInputStream())

    assertEquals(scripts, out.split(EOL).toSet)
  }

  @Test def nulCharacterIsRejected(): Unit = {
    val dir = Files.createTempDirectory("ProcessTest")
    try {
      val invalid = new File(dir.toFile(), "log\u0000x")
      def rejected(configure: ProcessBuilder => Unit): Unit = {
        val builder = processForCommand(Scripts.ls, dir.toString)
        configure(builder)
        assertThrows(classOf[IOException], builder.start())
      }
      rejected(_.command().set(0, "ls\u0000"))
      rejected(_.command().set(1, dir.toString + "\u0000"))
      rejected(_.redirectOutput(invalid))
      rejected(_.redirectError(invalid))
      rejected(_.redirectErrorStream(true).redirectError(invalid))
      rejected(_.redirectInput(invalid))
      assertEquals(0, dir.toFile().list().length)
    } finally Files.delete(dir)
  }

  private def checkPathOverride(pb: ProcessBuilder) = {
    val proc = pb.start()
    val out = readInputStream(proc.getInputStream) // must read before exit

    assertProcessExitOrTimeout(proc)

    assertEquals("1", out)
  }

  @Test def pathOverride(): Unit = {
    assumeFalse(
      "Not possible in Windows, would use dir keyword anyway",
      isWindows
    )

    /* JVM follows parent PATH when invoking binaries.
     * If that binary is a shell and and envp is null, the parent PATH
     * will be used in the shell, elsewise any PATH in the child envp.
     */
    val pb = new ProcessBuilder(shellCommand, "-c", "ls", resourceDir)
    pb.environment.put("PATH", resourceDir)
    checkPathOverride(pb)
  }

  @Test def pathPrefixOverride(): Unit = {
    assumeFalse(
      "Not possible in Windows, would use dir keyword anyway",
      isWindows
    )

    // JVM only follows PATH when invoking shells, not for binary executables.
    val pb = new ProcessBuilder(shellCommand, "-c", "ls", resourceDir)
    pb.environment.put("PATH", s"$resourceDir:${pb.environment.get("PATH")}")
    checkPathOverride(pb)
  }

  // Exercise posix_spawn_file_actions_addchdir() path in UnixProcessFactory.
  @Test def dirOverride(): Unit = {
    assumeFalse("Not tested in Windows", isWindows)

    val pb = new ProcessBuilder("./ls")
    pb.directory(new File(resourceDir))
    checkPathOverride(pb) // off-label use of checkPathOverride() here.
  }

  private def withScriptDir(body: File => Unit): Unit = {
    val dir = Files.createTempDirectory("process-path").toFile
    try body(dir)
    finally {
      dir.listFiles().foreach(_.delete())
      dir.delete()
    }
  }

  private def writeScript(
      dir: File,
      name: String,
      output: String,
      executable: Boolean = true
  ): File = {
    val f = new File(dir, name)
    Files.write(
      f.toPath,
      s"#!$shellCommand\necho $output\n".getBytes(StandardCharsets.UTF_8)
    )
    f.setExecutable(executable)
    f
  }

  private def assertCannotRun(pb: ProcessBuilder, errnum: Int): Unit = {
    val e = assertThrows(classOf[IOException], pb.start())
    val msg = e.getMessage
    assertTrue(
      msg,
      msg.startsWith(s"""Cannot run program "${pb.command().get(0)}"""")
    )
    // JDK 22+ formats it as "error: N (...)"
    assertTrue(
      msg,
      msg.contains(s"error=$errnum,") || msg.contains(s"error: $errnum (")
    )
  }

  // Issue #4705
  @Test def childPathIsNotUsedToFindExecutable(): Unit = {
    assumeFalse("Not tested in Windows", isWindows)
    withScriptDir { dir =>
      val name = "sn-4705-only-in-child-path"
      writeScript(dir, name, "child")
      val pb = new ProcessBuilder(name)
      pb.environment().put("PATH", dir.getAbsolutePath())
      assertCannotRun(pb, 2)
    }
  }

  @Test def emptyChildPathStillFindsExecutable(): Unit = {
    assumeFalse("Not tested in Windows", isWindows)
    val pb = new ProcessBuilder("ls", resourceDir)
    pb.environment().put("PATH", "")
    val proc = pb.start()
    val out = readInputStream(proc.getInputStream)
    assertProcessExitOrTimeout(proc)
    assertEquals(scripts, out.split(EOL).toSet)
  }

  @Test def commandWithSlashIgnoresPath(): Unit = {
    assumeFalse("Not tested in Windows", isWindows)
    withScriptDir { dir =>
      val script = writeScript(dir, "with-slash", "slash")
      val pb = new ProcessBuilder(script.getAbsolutePath())
      pb.environment().put("PATH", "")
      val proc = pb.start()
      val out = readInputStream(proc.getInputStream)
      assertProcessExitOrTimeout(proc)
      assertEquals("slash", out.trim)
    }
  }

  @Test def nonExistentCommand(): Unit = {
    assertCannotRun(new ProcessBuilder("sn-4705-no-such-command"), 2)
    withScriptDir { dir =>
      assertCannotRun(
        new ProcessBuilder(new File(dir, "no-such-file").getAbsolutePath()),
        2
      )
    }
  }

  @Test def directoryAsCommand(): Unit = {
    withScriptDir { dir =>
      val errnum = if (isWindows) 5 else 13 // ERROR_ACCESS_DENIED, EACCES
      assertCannotRun(new ProcessBuilder(dir.getAbsolutePath()), errnum)
    }
  }

  @Test def nonExecutableFile(): Unit = {
    assumeNotRoot()
    withScriptDir { dir =>
      val script = writeScript(dir, "not-executable", "x", executable = false)
      val errnum = if (isWindows) 193 else 13 // ERROR_BAD_EXE_FORMAT, EACCES
      assertCannotRun(new ProcessBuilder(script.getAbsolutePath()), errnum)
    }
  }

  @Test def redirectInputFromMissingFile(): Unit = {
    assumeTrue("Not tested on Unix", isWindows)
    withScriptDir { dir =>
      val missing = new File(dir, "missing")
      val pb =
        new ProcessBuilder("cmd.exe", "/c", "exit 0").redirectInput(missing)
      val msg = assertThrows(classOf[IOException], pb.start()).getMessage
      assertTrue(msg, msg.startsWith("Cannot run program \"cmd.exe\": "))
      assertTrue(msg, msg.contains(missing.getPath()))
      assertFalse("redirect created the file", missing.exists())
    }
  }

  @Test def inputAndErrorStream(): Unit = {
    val proc = processForScript(Scripts.err).start()

    assertProcessExitOrTimeout(proc)

    assertEquals("foo", readInputStream(proc.getErrorStream))
    assertEquals("bar", readInputStream(proc.getInputStream))
  }

  @Test def availableCountsChildOutput(): Unit = {
    val proc = processForScript(Scripts.err).start()
    assertProcessExitOrTimeout(proc)
    assertEquals(3, proc.getInputStream.available())
    assertEquals("bar", readInputStream(proc.getInputStream))
    assertEquals(0, proc.getInputStream.available())
  }

  @Test def inputStreamWritesToFile(): Unit = {
    val file = File.createTempFile(
      "istest",
      ".tmp",
      new File(System.getProperty("java.io.tmpdir"))
    )

    val proc = processForScript(Scripts.echo)
      .redirectOutput(file)
      .start()

    try {
      proc.getOutputStream.write(s"hello$EOL".getBytes)
      proc.getOutputStream.write(s"quit$EOL".getBytes)
      proc.getOutputStream.flush()
      if (isWindows) {
        // Currently used batch script needs output stream to be closed
        proc.getOutputStream.close()
      }
      assertProcessExitOrTimeout(proc)
      // both streams are empty; stdout to file, and stderr is empty
      assertEquals(-1, proc.getInputStream.read()) // null input
      assertEquals(-1, proc.getErrorStream.read()) // pipe input
      val out = Source.fromFile(file.toString).getLines().mkString

      assertEquals("inputStreamWritesToFile()", "hello", out)
    } finally {
      file.delete()
    }
  }

  @Test def outputStreamReadsFromFile(): Unit = {
    val file = File.createTempFile(
      "istest",
      ".tmp",
      new File(System.getProperty("java.io.tmpdir"))
    )
    val pb = processForScript(Scripts.echo)
      .redirectInput(file)

    try {
      val os = new FileOutputStream(file)
      os.write(s"hello$EOL".getBytes)
      os.write(s"quit$EOL".getBytes)
      os.flush()

      val proc = pb.start()
      assertProcessExitOrTimeout(proc)
      assertEquals("", readInputStream(proc.getErrorStream()))
      assertEquals(
        "outputStreamReadsFromFile()",
        "hello",
        readInputStream(proc.getInputStream).trim
      )
    } finally {
      file.delete()
    }
  }

  @Test def redirectErrorStream(): Unit = {
    val proc = processForScript(Scripts.err)
      .redirectErrorStream(true)
      .start()

    assertProcessExitOrTimeout(proc)

    assertEquals("", readInputStream(proc.getErrorStream))
    assertEquals("foobar", readInputStream(proc.getInputStream))
  }

  // PR #3950, aka Issue 3944, part 1
  @Ignore
  @Test def isAliveIsReliable(): Unit = {
    /* Exercise both expected Boolean conditions.
     *
     * This is an advanced test for javalib developers.
     * It is @Ignore'd in normal CI because it introduces a perceptible
     * pause. This is needed to ensure that the process is still alive
     * when the first isAlive() is executed.
     *
     * Cutting this pause down to milliseconds risks false failures on
     * heavily loaded systems. Pick your druthers, Life is short!
     */

    val proc = processSleep(5.0).start()

    assertTrue("process should be alive", proc.isAlive)

    try {
      val timeout = 30
      assertTrue(
        s"process should have exited but timed out (limit: ${timeout} seconds)",
        proc.waitFor(timeout, TimeUnit.SECONDS)
      )

      assertFalse("process should have exited", proc.isAlive)

      assertEquals(0, proc.exitValue)

      assertFalse(
        "isAlive should be robust to second call after process exit",
        proc.isAlive
      )

    } finally {
      proc.destroyForcibly() // Let OS eliminate any child process still alive.
    }
  }

  // Issue 3452
  @Test def waitForReturnsExitCode(): Unit = {
    /* This test is neither robust nor CI friendly.
     * A buggy implementation of waitFor(pid) and/or of processSleep()
     * could cause it to hang forever.
     *
     * waitfor(pid, timeout) can not be used here because it returns a Boolean,
     * not the exit code of the child.
     *
     * Scala Native does not implement junit "@Test(timeout)". That was
     * designed for situations just like this.
     *
     * Let's see how this fares in CI. Does it hang intermittently?
     * Should it be a manual development & maintains only test, ignored
     * in CI?
     */

    val proc = processSleep(0.1).start()

    val expected = 0 // Successful completion

    assertEquals(
      s"waitFor return value",
      expected,
      proc.waitFor()
    )
  }

  @Test def waitForWithTimeoutCompletes(): Unit = {
    val proc = processSleep(0.1).start()

    /* This is another Receiver Operating Characteristic (ROC) curve
     * decision, where one tries to balance the rates of true failure
     * and false failure detection.
     *
     * On contemporary machines, even virtual machines, a process should
     * take only a few seconds to exit. Then there is Windows. Many CI
     * failures having nothing to do with the PR under test have been seen,
     * mostly on Windows, to have failed here with the previous
     * "reasonable & conservative" value of 4. No best guess long survives
     * first contact with the facts on the ground (actually, I think that
     * was a 10th, or more, best guess).
     */

    val timeout = 30
    assertTrue(
      s"process should have exited but timed out (limit: ${timeout} seconds)",
      proc.waitFor(timeout, TimeUnit.SECONDS)
    )
    assertEquals(0, proc.exitValue)
  }

  // Design Notes:
  //   1) The timing on the next few tests is pretty tight and subject
  //      to race conditions.
  //
  //      The waitFor(100, TimeUnit.MILLISECONDS) assumes that the
  //      process has not lived its lifetime by the time it
  //      executes, a race condition.  Just because two instructions are
  //      right next to each other, does not mean they execute without
  //      intervening interruption or significant elapsed time.
  //
  //      This section has been hand tweaked for the __slow__ conditions
  //      of Travis CI. It may still show intermittent failures, requiring
  //      re-tweaking.
  //
  //   2) The code below has zombie process mitigation code.  That is,
  //      It assumes a competent destroyForcibly() and attempts to force
  //      processes which _should_have_ exited on their own to do so.
  //
  //      A number of other tests in this file have the potential to
  //      strand zombie processes and are candidates for a similar fix.

  @Test def waitForWithTimeoutTimesOut(): Unit = {
    val proc = processSleep(2.0).start()

    val timeout = 500 // Make message distinguished.
    assertTrue(
      "process should have timed out but exited" +
        s" (limit: ${timeout} milliseconds)",
      !proc.waitFor(timeout, TimeUnit.MILLISECONDS)
    )
    assertTrue("process should be alive", proc.isAlive)

    // await exit code to release resources. Attempt to force
    // hanging processes to exit.
    if (!proc.waitFor(10, TimeUnit.SECONDS))
      proc.destroyForcibly()
  }

  // Defensive code for Issue 3944
  @Test def waitForWithTimeoutIsRobustAfterProcessExit(): Unit = {
    /* Check that waitFor(timeout) can safely be called more than once after a
     * process exits. Both waitFor(timout) calls will probably return
     * immediatly.
     *
     * The idea is to exercise the internals of the second call. How does it
     * respond to a now invalid process id.
     */

    val proc = processSleep(0.1).start()

    try {
      val timeout = 30
      assertTrue(
        s"process should have exited but timed out (limit: ${timeout} seconds)",
        proc.waitFor(timeout, TimeUnit.SECONDS)
      )

      /* DO NOT do the usual & expected 'assertEquals(0, proc.exitValue)' here.
       * That would set the internal cached exitValue. Not doing that
       * call here allows checking if waitFor() is caching that value
       * to protect itself against a second call.
       */

      assertTrue(
        s"Second waitFor after process exit should be robust.)",
        proc.waitFor(timeout, TimeUnit.SECONDS)
      )

    } finally {
      proc.destroyForcibly() // Let OS eliminate any child process still alive.
    }
  }

  // Issue 3944, part 2
  @Test def waitForWithTimeoutAcceptsLargeMilliseconds(): Unit = {
    val proc = processSleep(2.0).start()

    try {
      // for context: https://github.com/scala-native/scala-native/issues/3944
      val timeout = 30 * 1000

      /*  Exception before fix, where nnnn is a pid number:
       *
       *  Linux & non-BSD kin:
       *   java.io.IOException: wait pid=nnnn, ppoll failed: 22
       *
       *  macOS, FreeBSD:
       *   java.io.IOException: wait pid=nnnn, kevent failed: Invalid argument
       *
       *  After the corresponding PR, the messages should never be seen.
       *  If one is, the Linux case should look like the macOS case.
       *
       *  A TimeUnit larger than MILLISECONDS will not trigger the I3944
       *  defect.
       *
       *  The number of that unit needs to be more than those in a second.
       *  say 1001 for MILLISECONDS. That gives a large number of
       *  nanoseconds after full seconds (in nanos) have been subtracted off.
       *  Be generous here, use the value from the Issue,  and not try to
       *  find too fine an edge of failure.
       */

      assertTrue(
        s"process should have exited but timed out (limit: ${timeout} millis)",
        proc.waitFor(timeout, TimeUnit.MILLISECONDS)
      )

      assertFalse("process should have exited", proc.isAlive)
      assertEquals(0, proc.exitValue)
    } finally {
      proc.destroyForcibly() // Let OS eliminate any child process still alive.
    }
  }

  // Issue 4965
  @Test def waitForWithTimeoutAcceptsHugeTimeouts(): Unit = {
    val timeouts = Seq(
      (Long.MaxValue, TimeUnit.NANOSECONDS),
      (Long.MaxValue, TimeUnit.MILLISECONDS),
      (Long.MaxValue, TimeUnit.SECONDS),
      (Long.MaxValue, TimeUnit.DAYS),
      (Long.MaxValue / 2, TimeUnit.NANOSECONDS),
      (1L << 32, TimeUnit.MILLISECONDS),
      (100000L * 365, TimeUnit.DAYS)
    )
    for ((timeout, unit) <- timeouts) {
      val proc = processSleep(0.2).start()
      try {
        assertTrue(
          s"process should have exited (limit: $timeout $unit)",
          proc.waitFor(timeout, unit)
        )
        assertEquals(s"exit code (limit: $timeout $unit)", 0, proc.exitValue)
      } finally {
        proc.destroyForcibly()
      }
    }
  }

  @Test def waitForWithNonPositiveTimeoutDoesNotWait(): Unit = {
    val proc = processSleep(2.0).start()
    try {
      for (timeout <- Seq(0L, -1L, Long.MinValue))
        assertFalse(
          s"waitFor($timeout) should not wait",
          proc.waitFor(timeout, TimeUnit.SECONDS)
        )
      assertTrue("process should be alive", proc.isAlive)
    } finally {
      proc.destroyForcibly()
    }
  }

  private def processForDestruction(): Process = {
    /* Return a Process that is suitable to receive a SIGTERM or SIGKILL
     * signal and return that signal as its exit code.
     *
     * The underlying operating system (OS) process must be in the prime of
     * its life; not too young, not too old.
     *
     * Specifically,the signal must be delivered after OS process calls one
     * of the 'exec' family and before it completes on its own and exits
     * with an "unexpected" exit code.
     *
     * See Issue #2759 for an extended discussion.
     */

    /* "ping" is used here as a timing ~~hack~~ felicity, not
     * to do anything actually sensible with a network.
     *
     * Unix: two packets with 10s interval — first reply proves we are past
     * exec; second keeps the child alive until destroy.
     * Windows: `-n` count with ~1s between echoes (no Unix-style `-i`).
     */
    val proc =
      if (isWindows)
        processForCommand("ping", "-n", "20", "127.0.0.1").start()
      else
        processForCommand("ping", "-c", "2", "-i", "10", "127.0.0.1").start()

    // When process has produced a byte of output, it should be past 'exec'.
    proc.getInputStream().read()

    proc
  }

  @Test def destroy(): Unit = {
    val proc = processForDestruction()

    proc.destroy()

    val timeout = 50101 // Make message distinguished.
    assertTrue(
      "process should have exited but timed out" +
        s" (limit: ${timeout} milliseconds)",
      proc.waitFor(timeout, TimeUnit.MILLISECONDS)
    )
    assertEquals(
      // SIGTERM, use unix signal 'excess 128' convention on non-Windows.
      if (isWindows) 1 else 0x80 + 15,
      proc.exitValue
    )
  }

  @Test def destroyForcibly(): Unit = {
    val proc = processForDestruction()

    proc.destroyForcibly()

    val timeout = 50202 // Make message distinguished.
    assertTrue(
      "process should have exited but timed out" +
        s" (limit: ${timeout} milliseconds)",
      proc.waitFor(timeout, TimeUnit.MILLISECONDS)
    )
    assertEquals(
      // SIGKILL, use unix signal 'excess 128' convention on non-Windows.
      if (isWindows) 1 else 0x80 + 9,
      proc.exitValue
    )
  }

  @Test def shellFallback(): Unit = {
    assumeNotCrossCompiling()
    val proc = processForScript(Scripts.hello).start()

    assertProcessExitOrTimeout(proc)
    assertEquals(0, proc.exitValue())
    assertEquals("", readInputStream(proc.getErrorStream()))
    assertEquals(
      "shellFallback()",
      s"hello$EOL",
      readInputStream(proc.getInputStream())
    )
  }

  // Issue #5241
  @Test def shellFallbackPreservesArguments(): Unit = {
    assumeFalse("Not tested in Windows", isWindows)
    assumeNotCrossCompiling()
    val dir = Files.createTempDirectory("process-5241")
    val script = dir.resolve("noshebang")
    val marker = dir.resolve("INJECTED")
    try {
      Files.write(
        script,
        "for a in \"$@\"; do printf '[%s]\\n' \"$a\"; done\n"
          .getBytes(StandardCharsets.UTF_8)
      )
      assertTrue(script.toFile().setExecutable(true))

      val proc = processForCommand(
        script.toString,
        "a b",
        s"c;touch $marker",
        "$HOME"
      ).start()

      assertProcessExitOrTimeout(proc)
      assertEquals("", readInputStream(proc.getErrorStream()))
      assertEquals(
        s"[a b]$EOL[c;touch $marker]$EOL[$$HOME]$EOL",
        readInputStream(proc.getInputStream())
      )
      assertEquals(0, proc.exitValue())
      assertFalse("shell injection", Files.exists(marker))
    } finally {
      Files.deleteIfExists(marker)
      Files.deleteIfExists(script)
      Files.deleteIfExists(dir)
    }
  }

  // Issue #5241
  @Test def programNotFoundOnPathThrows(): Unit = {
    assumeFalse("Not tested in Windows", isWindows)
    assumeNotCrossCompiling()
    val dir = Files.createTempDirectory("process-5241")
    val marker = dir.resolve("INJECTED")
    try {
      val pb = processForCommand(
        "scala-native-no-such-program-5241",
        s"x; touch $marker"
      )
      val proc =
        try Some(pb.start())
        catch { case _: IOException => None }
      proc.foreach(_.waitFor(5, TimeUnit.SECONDS))
      assertFalse("shell injection", Files.exists(marker))
      assertTrue("expected IOException", proc.isEmpty)
    } finally {
      Files.deleteIfExists(marker)
      Files.deleteIfExists(dir)
    }
  }

  /* concurrentPipe() Design Note: Issue 4164
   *
   *   This evolution of concurrentPipe() is motivated by both experience
   *   and analysis.
   *
   *   The presenting, experiential concern is that the this Test fails
   *   intermittently when run by Continuous Integration on Windows.
   *
   *   Analysis:
   *     In a concurrent world, there is no guarantee that the read Thread
   *   will execute after the child process has written all its bytes and
   *   those bytes are ready at the parent end of the pipe.
   *
   *     Many Tests in this file establish an order by waiting for the child
   *   to exit before attempting to read. That is not realistic for
   *   The Real World.
   *
   *     Here, the method "readNBytes()" is used to read its end of the pipe
   *   in a more representative manner. If the child executes before the Thread,
   *   the first read should succeed.
   *
   *     If the Thread reads before the child has written, End-of-File (EOF)will
   *   be immediately returned.    We know, but the InputStream class does not,
   *   that the underlying I/O stream is a pipe. The usual implementation
   *   of pipe reads is that they do not block when the pipe is empty.
   *   InputStream uses EOF/-1 to indicate both true EOF and zero byte
   *   reads because of an empty pipe.
   *
   *     There is also no guarantee that a single write of N bytes by the child
   *   will traverse the pipe and become an N byte read at the parent end of
   *   the pipe. Here a count of the expected bytes is used to both consolidate
   *   fragmented reads and avoid determining EOF.
   */

  @Test def concurrentPipe(): Unit = {
    /* Ensure that reading from process stdout does not lead to exceptions
     * when thread terminates (was failing with Bad file descriptor in
     * FileChannel.read)
     */
    assumeNotCrossCompiling()
    assumeMultithreadingIsEnabled()
    assumeNot32Bit() // Flaky on x86

    val iterations = 16

    // See Design Note just before this Test.
    val perIterationTimeout = 30 // seconds

    /* Give a smidge more time to the worst case where each iteration succeeds
     * just before timing out. Test might be executing on slow uniprocessor or
     * low core multiprocessor. Be generous to avoid intermittent
     * false failures. The full timeout should be infrequent and Heisenbugs
     * are costly.
     */
    val totalTimeout = (iterations + 1) + perIterationTimeout // seconds

    val tasks = for (n <- 0 until iterations) yield Future {
      val proc = processForScript(Scripts.hello).start()
      val expectedResponse = "hello"

      var done = false

      def readNBytes(
          src: InputStream,
          nToRead: Int,
          timeoutSeconds: Int
      ): Array[Byte] = {
        val buffer = new Array[Byte](nToRead)

        var totalRead = 0
        val maxSleepCount = timeoutSeconds
        var sleepCount = 0

        while ((totalRead < nToRead) && (sleepCount < maxSleepCount)) {
          val nRead = src.read(buffer, totalRead, nToRead - totalRead)

          if (nRead > 0) {
            totalRead += nRead
          } else {
            sleepCount += 1
            Thread.`yield`() // in case sleep() itself does not yield.
            Thread.sleep(1 * 1000)
          }
        }

        buffer
      }

      val t = new Thread(() => {
        val src = proc.getInputStream()

        // All bytes in expectedResponse bytes are 1 byte in UTF-8.
        val bytes =
          readNBytes(src, expectedResponse.length(), perIterationTimeout)
        assertEquals(
          "concurrentPipe() thread failed",
          expectedResponse,
          new String(bytes, StandardCharsets.UTF_8)
        )
        done = true
      })

      /* Increase the chance of detecting concurrency issues.
       * Start the thread _before_ waiting for process exit to increase the
       * chance of reading from pipe while child is still active. The
       * pipe code paths before and after child exit differ.
       */
      t.start()

      val pwfTimeout = perIterationTimeout
      val procWaitForStatus = proc.waitFor(pwfTimeout, TimeUnit.SECONDS)

      /* ??? If these assertions fail, will the message ever make it all the
       * way back to the Test runner and be reported? Perhaps.
       */

      assertTrue(
        s"child.waitFor exceeded timeout seconds: ${pwfTimeout}",
        procWaitForStatus
      )

      assertEquals("child exit value", 0, proc.exitValue())

      t.join()
      done
    }

    var threadFailed = false

    val awaitSuccess = Await
      .result(Future.sequence(tasks), totalTimeout.seconds)
      .forall((r: Boolean) => {
        if (r) true else { threadFailed = true; false }
      })

    if (!awaitSuccess) { // Disambiguate the error cases
      assertFalse("executed thread failed", threadFailed)
      fail(s"Await failed with totalTimeout seconds: ${totalTimeout}")
    }
  }

  @Test def concurrentStartDoesNotLeakPipesToOtherChildren(): Unit = {
    assumeNotCrossCompiling()
    assumeMultithreadingIsEnabled()
    assumeFalse(
      "Android starts processes with fork, whose child can hang when other threads run",
      isAndroid
    )

    val threads = 8
    val iterations = 6
    val timeoutSeconds = 60L

    // A child that keeps running until its stdin is closed. If it inherits
    // the stdout pipe of a concurrently started child, reading that other
    // child's stdout never reaches EOF while the long-lived child runs.
    def startLongLived(): Process =
      if (isWindows) new ProcessBuilder("findstr", "x").start()
      else new ProcessBuilder(s"$unixBinDir/cat").start()

    // hello.sh has no shebang, the shell fallback does not work under qemu
    def helloProcess(): ProcessBuilder =
      if (isWindows) processForScript(Scripts.hello)
      else
        processForCommand(
          shellCommand,
          Paths.get(resourceDir, Scripts.hello.filename).toString
        )

    val longLived =
      new java.util.concurrent.ConcurrentLinkedQueue[Process]()
    val failures =
      new java.util.concurrent.ConcurrentLinkedQueue[Throwable]()
    val startGate = new java.util.concurrent.CountDownLatch(1)
    val finished = new java.util.concurrent.CountDownLatch(threads)

    val cancelled = new java.util.concurrent.atomic.AtomicBoolean(false)

    val workers = for (t <- 0 until threads) yield {
      val worker = new Thread(new Runnable {
        def run(): Unit = {
          try {
            startGate.await()
            var i = 0
            while (i < iterations && !cancelled.get()) {
              longLived.add(startLongLived())
              val proc = helloProcess()
                .redirectErrorStream((t + i) % 2 == 0)
                .start()
              proc.getOutputStream().close()
              val out = readInputStream(proc.getInputStream())
              assertEquals("hello", out.trim)
              assertTrue(proc.waitFor(timeoutSeconds, TimeUnit.SECONDS))
              i += 1
            }
          } catch {
            case e: Throwable => failures.add(e); ()
          } finally finished.countDown()
        }
      })
      worker.setDaemon(true)
      worker.start()
      worker
    }

    startGate.countDown()
    val completed = finished.await(timeoutSeconds, TimeUnit.SECONDS)
    cancelled.set(true)

    // Workers blocked on a leaked pipe stop only once the long-lived children
    // exit, so keep releasing children until every worker has finished.
    val released = new java.util.ArrayList[Process]()
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds)
    def releaseNext(): Boolean = {
      val p = longLived.poll()
      if (p != null) {
        p.getOutputStream().close()
        released.add(p)
      }
      p != null
    }
    while ((finished.getCount() > 0 || !longLived.isEmpty()) &&
        System.nanoTime() < deadline) {
      if (!releaseNext()) Thread.sleep(10)
    }
    while (releaseNext()) ()
    val cleanupDeadline =
      System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds)
    def remainingNanos() = Math.max(0L, cleanupDeadline - System.nanoTime())
    released.forEach { p =>
      if (!p.waitFor(remainingNanos(), TimeUnit.NANOSECONDS))
        p.destroyForcibly()
      ()
    }
    workers.foreach(_.join(Math.max(1L, remainingNanos() / 1000000L)))

    assertTrue(
      s"children did not reach EOF within $timeoutSeconds seconds",
      completed
    )
    if (!failures.isEmpty()) throw failures.peek()
  }

  @Test def startWaitingForFifoDoesNotBlockOtherStarts(): Unit = {
    assumeFalse("No FIFO files on Windows", isWindows)
    assumeMultithreadingIsEnabled()
    assumeFalse(
      "Android starts processes with fork, whose child can hang when other threads run",
      isAndroid
    )
    val fifo = Files.createTempDirectory("fifo-").resolve("fifo")
    assertEquals(
      0,
      new ProcessBuilder("mkfifo", fifo.toString()).start().waitFor()
    )

    val reader = new java.util.concurrent.atomic.AtomicReference[Process]()
    val writer = new java.util.concurrent.atomic.AtomicReference[Process]()
    // Does not return from start() until the FIFO is opened for writing
    val readerThread = new Thread(() =>
      reader.set(
        new ProcessBuilder("cat").redirectInput(fifo.toFile()).start()
      )
    )
    val writerThread = new Thread(() =>
      writer.set(
        new ProcessBuilder(shellCommand, "-c", s"echo hello > '$fifo'")
          .start()
      )
    )
    // A reader left waiting could block the starts of the following tests.
    // Opening the FIFO waits as well, when there is no reader anymore.
    val releaseThread =
      new Thread(() => new FileOutputStream(fifo.toFile()).close())
    Seq(readerThread, writerThread, releaseThread).foreach(_.setDaemon(true))
    readerThread.start()
    Thread.sleep(500)
    writerThread.start()
    writerThread.join(30000)
    readerThread.join(30000)
    val started = !writerThread.isAlive() && !readerThread.isAlive()
    if (!started) {
      releaseThread.start()
      releaseThread.join(5000)
    }
    assertTrue("start waiting for a FIFO blocked another start", started)

    assertEquals("hello", readInputStream(reader.get().getInputStream()).trim)
    assertTrue(reader.get().waitFor(30, TimeUnit.SECONDS))
    assertTrue(writer.get().waitFor(30, TimeUnit.SECONDS))
    assertEquals(0, reader.get().exitValue())
    assertEquals(0, writer.get().exitValue())
  }

  @Test def redirectOutputAccess() = {
    // Regression test for com-lihaoyi/os-lib
    val dir = Files.createTempDirectory("test-")
    val out = dir.resolve("all.txt")
    Files.write(dir.resolve("empty.txt"), "".getBytes())
    Files.write(dir.resolve("foo.txt"), "foo".getBytes())
    val files = Files
      .list(dir)
      .filter(_.getFileName().toString().endsWith(".txt"))
      .toArray()
      .map(_.toString())
    val cmd = if (scala.util.Properties.isWin) "type" else "cat"
    val proc = processForCommand((cmd +: files.toSeq): _*)
      .redirectOutput(out.toFile())
      .start()

    assertEquals(
      s"stderr='${readInputStream(proc.getErrorStream())}'",
      0,
      proc.waitFor()
    )
    assertEquals("foo", Files.readAllLines(out).toArray().mkString)
  }

  /* Problems using j.l.Process via Scala are under active investigation.
   * Reduce the sensitivity of some '*usingScala*' Tests so to
   * reduce the number of failures for other PRs in mainline CI for
   * a cause known to be highly unrelated to the changes of those PRs.
   *
   * Use the time saved from tracing failure logs to chase the root cause.
   */

  private val gitTestIterationsSmall = 1
  private val gitTestIterations = 20

  private val githubWorkspace =
    Paths.get(sys.env.get("GITHUB_WORKSPACE").getOrElse("."))

  /* testGitLSFilesUsing* tests use a documented git feature, the ':/'
   * argument, to cause files to be listed from the project root
   * rather than the current working directory.
   *
   * This allows the test to be run interactively on JVM in some environments
   * where they had previously failed. See SN Issue #4676.
   *
   * In some yet-to-be-determined environments, the SN test environment sets
   * the current working directory to the project-root plus the following
   * suffix. In each case the terminal dot/full_stop is part of the CWD.
   *   JVM: unit-tests/jvm/.3/.
   *   SN : .
   *
   * On JVM, the latter is an empty directory, so 'git ls-files'
   * follows its documented behavior and return an empty string.
   * Supplying the ':/' argument allows the test to succeed as intended.
   *
   * The unanswered questions are why do the initial working directories
   * differ and why does code without the ':/' argument succeed in CI?
   * Questions for a rainy day.
   */

  @Test def testGitLsFilesUsingJavaProcessStart(
  ): Unit = (0 until gitTestIterations).foreach { iter =>

    val prefix =
      s"[iter=$iter ${new java.io.File(".").getAbsolutePath}] `git ls-files`"

    // run git ls-files --full-name :/ on project root source
    val proc = processForCommand("git", "ls-files", "--full-name", ":/")
      .redirectOutput(ProcessBuilder.Redirect.PIPE)
      .redirectError(ProcessBuilder.Redirect.PIPE)
      .directory(githubWorkspace.toFile)
      .start()

    val stdout = Source.fromInputStream(proc.getInputStream).mkString
    val stderr = Source.fromInputStream(proc.getErrorStream).mkString

    assertTrue(
      s"$prefix should exit quickly",
      proc.waitFor(30, TimeUnit.SECONDS)
    )

    assertTrue(s"$prefix stdout: <${trunc(stdout)}>", stdout.length > 100)
    assertEquals(s"$prefix stderr: <${trunc(stderr)}>", "", stderr)

    assertTrue(s"$prefix exited", !proc.isAlive)
    assertEquals(
      s"$prefix exit code; stderr: <${trunc(stderr)}",
      0,
      proc.exitValue()
    )
  }

  @Test def testGitInitUsingJavaProcessStart(
  ): Unit = (0 until gitTestIterations).foreach { iter =>

    val prefix = s"[iter=$iter ${new java.io.File(".").getAbsolutePath}] "
    val dir = Files.createTempDirectory("test-")

    val pbInit = processForCommand("git", "init", "-b", "main", dir.toString)
      .redirectOutput(ProcessBuilder.Redirect.PIPE)
      .redirectError(ProcessBuilder.Redirect.PIPE)

    // run init the first time
    locally {
      val proc = pbInit.start()
      val stdout = Source.fromInputStream(proc.getInputStream).mkString
      val stderr = Source.fromInputStream(proc.getErrorStream).mkString

      assertTrue(
        s"$prefix`git init` should exit quickly",
        proc.waitFor(30, TimeUnit.SECONDS)
      )

      assertTrue(
        s"$prefix`git init` stdout: <$stdout>",
        stdout.startsWith("Initialized empty Git repository in ")
      )

      assertEquals(s"$prefix`git init` stderr: <$stderr>", "", stderr)

      assertTrue(s"$prefix`git init` exited", !proc.isAlive)
      assertEquals(s"$prefix`git init` exit code", 0, proc.exitValue())
    }

    // run init the second time
    locally {
      val proc = pbInit.start()
      val stdout = Source.fromInputStream(proc.getInputStream).mkString
      val stderr = Source.fromInputStream(proc.getErrorStream).mkString

      assertTrue(
        s"$prefix`git init` should exit quickly",
        proc.waitFor(30, TimeUnit.SECONDS)
      )

      assertTrue(
        s"$prefix`git init` stdout: <$stdout>",
        stdout.startsWith("Reinitialized existing Git repository in ")
      )

      assertEquals(
        s"$prefix`git init` stderr: <$stderr>",
        "warning: re-init: ignored --initial-branch=main\n",
        stderr
      )

      assertTrue(s"$prefix`git init` exited", !proc.isAlive)
      assertEquals(s"$prefix`git init` exit code", 0, proc.exitValue())
    }

    // run log, hoping it fails
    locally {
      val pbLog = processForCommand("git", "-C", dir.toString, "log")
        .redirectOutput(ProcessBuilder.Redirect.PIPE)
        .redirectError(ProcessBuilder.Redirect.PIPE)

      val proc = pbLog.start()
      val stdout = Source.fromInputStream(proc.getInputStream).mkString
      val stderr = Source.fromInputStream(proc.getErrorStream).mkString

      assertTrue(
        s"$prefix`git log` should exit quickly",
        proc.waitFor(30, TimeUnit.SECONDS)
      )

      assertEquals(s"$prefix`git log` stdout: <$stdout>", "", stdout)

      assertEquals(
        s"$prefix`git log` stderr: <$stderr>",
        "fatal: your current branch 'main' does not have any commits yet\n",
        stderr
      )

      assertTrue(s"$prefix`git log` exited", !proc.isAlive)
      assertEquals(s"$prefix`git log` exit code", 128, proc.exitValue())
    }

    // run log, hoping it fails, this time specifying directory in ProcessBuilder
    locally {
      val pbLog = processForCommand("git", "log")
        .redirectOutput(ProcessBuilder.Redirect.PIPE)
        .redirectError(ProcessBuilder.Redirect.PIPE)
        .directory(dir.toFile)

      val proc = pbLog.start()
      val stdout = Source.fromInputStream(proc.getInputStream).mkString
      val stderr = Source.fromInputStream(proc.getErrorStream).mkString

      assertTrue(
        s"$prefix`git log` should exit quickly",
        proc.waitFor(30, TimeUnit.SECONDS)
      )

      assertEquals(s"$prefix`git log` stdout: <$stdout>", "", stdout)

      assertEquals(
        s"$prefix`git log` stderr: <$stderr>",
        "fatal: your current branch 'main' does not have any commits yet\n",
        stderr
      )

      assertTrue(s"$prefix`git log` exited", !proc.isAlive)
      assertEquals(s"$prefix`git log` exit code", 128, proc.exitValue())
    }
  }

  @Test def testGitLsFilesUsingScalaProcessRun(
  ): Unit = (0 until gitTestIterations).foreach { iter =>

    val prefix =
      s"[iter=$iter ${new java.io.File(".").getAbsolutePath}] `git ls-files`"

    // run git ls-files --full-name :/ on project root source
    val argv = Seq("git", "ls-files", "--full-name", ":/")
    val (res, stdout, stderr) =
      ProcessTest.runArgv(10.seconds, githubWorkspace)(argv: _*)
    res match {
      case Success(x) =>
        assertEquals(s"$prefix exit; stderr: ${trunc(stderr)}", 0, x)
        assertTrue(s"$prefix stdout: <${trunc(stdout)}>", stdout.length > 100)
        assertEquals(s"$prefix stderr: <${trunc(stderr)}>", "", stderr)
      case Failure(x) => fail(s"$prefix failed: $x")
    }
  }

  @Test def testGitInitUsingScalaProcessRun(
  ): Unit = (0 until gitTestIterationsSmall).foreach { iter =>

    val prefix = s"[iter=$iter ${new java.io.File(".").getAbsolutePath}] "
    val dir = Files.createTempDirectory("test-")

    val argvInit = Seq("git", "init", "-b", "main", dir.toString)

    // run init the first time
    locally {
      val (res, stdout, stderr) = ProcessTest.runArgv()(argvInit: _*)
      res match {
        case Success(x) => assertEquals(s"$prefix`git init` exit code", 0, x)
        case Failure(x) => fail(s"$prefix`git init` failed: " + x)
      }

      assertTrue(
        s"$prefix`git init` stdout: <$stdout>",
        stdout.startsWith("Initialized empty Git repository in ")
      )

      assertEquals(s"$prefix`git init` stderr: <$stderr>", "", stderr)
    }

    // run init the second time
    locally {
      val (res, stdout, stderr) = ProcessTest.runArgv()(argvInit: _*)
      res match {
        case Success(x) => assertEquals(s"$prefix`git init` exit code", 0, x)
        case Failure(x) => fail(s"$prefix`git init` failed: " + x)
      }

      assertTrue(
        s"$prefix`git init` stdout: <$stdout>",
        stdout.startsWith("Reinitialized existing Git repository in ")
      )

      assertEquals(
        s"$prefix`git init` stderr: <$stderr>",
        "warning: re-init: ignored --initial-branch=main\n",
        stderr
      )
    }

    // run log, hoping it fails
    locally {
      val (res, stdout, stderr) =
        ProcessTest.runArgv()("git", "-C", dir.toString, "log")
      res match {
        case Success(x) => assertEquals(s"$prefix`git log` exit code", 128, x)
        case Failure(x) => fail(s"$prefix`git log` failed: " + x)
      }

      assertEquals(s"$prefix`git log` stdout: <$stdout>", "", stdout)
      assertEquals(
        s"$prefix`git log` stderr: <$stderr>",
        "fatal: your current branch 'main' does not have any commits yet\n",
        stderr
      )
    }

    // run log, hoping it fails, this time specifying directory in ProcessBuilder
    locally {
      val (res, stdout, stderr) = ProcessTest.runArgv(cwd = dir)("git", "log")
      res match {
        case Success(x) => assertEquals(s"$prefix`git log` exit code", 128, x)
        case Failure(x) => fail(s"$prefix`git log` failed: " + x)
      }

      assertEquals(s"$prefix`git log` stdout: <$stdout>", "", stdout)
      assertEquals(
        s"$prefix`git log` stderr: <$stderr>",
        "fatal: your current branch 'main' does not have any commits yet\n",
        stderr
      )
    }
  }

  @Test def testGitLsFilesUsingScalaProcessBang(
  ): Unit = (0 until gitTestIterationsSmall).foreach { iter =>

    val prefix =
      s"[iter=$iter ${new java.io.File(".").getAbsolutePath}] `git ls-files`"

    // run git ls-files --full-name :/ on project root source
    val argv = Seq("git", "ls-files", "--full-name", ":/")
    val (res, stdout, stderr) =
      ProcessTest.runArgvWithBang(60.seconds, githubWorkspace)(argv: _*)
    res match {
      case Success(x) =>
        assertEquals(s"$prefix exit; stderr: ${trunc(stderr)}", 0, x)
        assertTrue(s"$prefix stdout: <${trunc(stdout)}>", stdout.length > 100)
        assertEquals(s"$prefix stderr: <${trunc(stderr)}>", "", stderr)
      case Failure(x) => fail(s"$prefix failed: $x")
    }
  }

  @Test def testGitInitUsingScalaProcessBang(
  ): Unit = (0 until gitTestIterationsSmall).foreach { iter =>

    val prefix = s"[iter=$iter ${new java.io.File(".").getAbsolutePath}] "
    val dir = Files.createTempDirectory("test-")

    val argvInit = Seq("git", "init", "-b", "main", dir.toString)

    // run init the first time
    locally {
      val (res, stdout, stderr) =
        ProcessTest.runArgvWithBang()(argvInit: _*)
      res match {
        case Success(x) => assertEquals(s"$prefix`git init` exit code", 0, x)
        case Failure(x) => fail(s"$prefix`git init` failed: " + x)
      }

      assertTrue(
        s"$prefix`git init` stdout: <$stdout>",
        stdout.startsWith("Initialized empty Git repository in ")
      )

      assertEquals(s"$prefix`git init` stderr: <$stderr>", "", stderr)
    }

    // run init the second time
    locally {
      val (res, stdout, stderr) =
        ProcessTest.runArgvWithBang()(argvInit: _*)
      res match {
        case Success(x) => assertEquals(s"$prefix`git init` exit code", 0, x)
        case Failure(x) => fail(s"$prefix`git init` failed: " + x)
      }

      assertTrue(
        s"$prefix`git init` stdout: <$stdout>",
        stdout.startsWith("Reinitialized existing Git repository in ")
      )

      assertEquals(
        s"$prefix`git init` stderr: <$stderr>",
        "warning: re-init: ignored --initial-branch=main\n",
        stderr
      )
    }

    // run log, hoping it fails
    locally {
      val (res, stdout, stderr) =
        ProcessTest.runArgvWithBang()("git", "-C", dir.toString, "log")
      res match {
        case Success(x) => assertEquals(s"$prefix`git log` exit code", 128, x)
        case Failure(x) => fail(s"$prefix`git log` failed: " + x)
      }

      assertEquals(s"$prefix`git log` stdout: <$stdout>", "", stdout)
      assertEquals(
        s"$prefix`git log` stderr: <$stderr>",
        "fatal: your current branch 'main' does not have any commits yet\n",
        stderr
      )
    }

    // run log, hoping it fails, this time specifying directory in ProcessBuilder
    locally {
      val (res, stdout, stderr) =
        ProcessTest.runArgvWithBang(cwd = dir)("git", "log")
      res match {
        case Success(x) => assertEquals(s"$prefix`git log` exit code", 128, x)
        case Failure(x) => fail(s"$prefix`git log` failed: " + x)
      }

      assertEquals(s"$prefix`git log` stdout: <$stdout>", "", stdout)
      assertEquals(
        s"$prefix`git log` stderr: <$stderr>",
        "fatal: your current branch 'main' does not have any commits yet\n",
        stderr
      )
    }
  }

  @Test def testGitLsFilesUsingScalaProcessBangBang(
  ): Unit = (0 until gitTestIterationsSmall).foreach { iter =>

    val prefix =
      s"[iter=$iter ${new java.io.File(".").getAbsolutePath}] `git ls-files`"

    // run git ls-files --full-name :/ on project root source
    val argv = Seq("git", "ls-files", "--full-name", ":/")
    val (res, stderr) =
      ProcessTest.runArgvWithBangBang(60.seconds, githubWorkspace)(argv: _*)
    res match {
      case Success(x) =>
        assertTrue(s"$prefix stdout: <${trunc(x)}>", x.length > 100)
        assertEquals(s"$prefix stderr: <${trunc(stderr)}>", "", stderr)
      case Failure(x) => fail(s"$prefix failed: $x")
    }
  }

  @Test def testGitInitUsingScalaProcessBangBang(
  ): Unit = (0 until gitTestIterationsSmall).foreach { iter =>

    val prefix = s"[iter=$iter ${new java.io.File(".").getAbsolutePath}] "
    val dir = Files.createTempDirectory("test-")

    val argvInit = Seq("git", "init", "-b", "main", dir.toString)

    // run init the first time
    locally {
      val (res, stderr) = ProcessTest.runArgvWithBangBang()(argvInit: _*)
      res match {
        case Success(x) =>
          assertTrue(
            s"$prefix`git init` stdout: <$x>",
            x.startsWith("Initialized empty Git repository in ")
          )
        case Failure(x) => fail(s"$prefix`git init` failed: " + x)
      }

      assertEquals(s"$prefix`git init` stderr: <$stderr>", "", stderr)
    }

    // run init the second time
    locally {
      val (res, stderr) = ProcessTest.runArgvWithBangBang()(argvInit: _*)
      res match {
        case Success(x) =>
          assertTrue(
            s"$prefix`git init` stdout: <$x>",
            x.startsWith("Reinitialized existing Git repository in ")
          )
        case Failure(x) => fail(s"$prefix`git init` failed: " + x)
      }

      assertEquals(
        s"$prefix`git init` stderr: <$stderr>",
        "warning: re-init: ignored --initial-branch=main\n",
        stderr
      )
    }

    // run log, hoping it fails
    locally {
      val (res, stderr) =
        ProcessTest.runArgvWithBangBang()("git", "-C", dir.toString, "log")
      res match {
        case Success(x) => fail(s"$prefix`git log` succeeded: " + x)
        case Failure(x) =>
          assertEquals(
            s"$prefix`git log` failed: <$x>",
            "Nonzero exit value: 128",
            x.getMessage()
          )
      }

      assertEquals(
        s"$prefix`git log` stderr: <$stderr>",
        "fatal: your current branch 'main' does not have any commits yet\n",
        stderr
      )
    }

    // run log, hoping it fails, this time specifying directory in ProcessBuilder
    locally {
      val (res, stderr) =
        ProcessTest.runArgvWithBangBang(cwd = dir)("git", "log")
      res match {
        case Success(x) => fail(s"$prefix`git log` succeeded: " + x)
        case Failure(x) =>
          assertEquals(
            s"$prefix`git log` failed: <$x>",
            "Nonzero exit value: 128",
            x.getMessage()
          )
      }

      assertEquals(
        s"$prefix`git log` stderr: <$stderr>",
        "fatal: your current branch 'main' does not have any commits yet\n",
        stderr
      )
    }
  }

}

object ProcessTest {
  @BeforeClass
  def checkRuntime(): Unit = assumeSupportsSubprocesses()

  def runArgv(to: Duration = 30.seconds, cwd: Path = null)(
      cmd: String*
  ): (Try[Int], String, String) = {
    val out = new StringBuilder()
    val err = new StringBuilder()
    val logger = sp.ProcessLogger(
      x => out.append(x).append('\n'),
      x => err.append(x).append('\n')
    )

    val proc = sp
      .Process(cmd, Option(cwd).map(_.toFile))
      .run(logger, connectInput = false)
    val res = Try { Await.result(Future(proc.exitValue()), to) }
    res.failed.foreach { _ => proc.destroy() }

    (res, out.result(), err.toString())
  }

  def runArgvWithBang(to: Duration = 30.seconds, cwd: Path = null)(
      cmd: String*
  ): (Try[Int], String, String) = {
    val out = new StringBuilder()
    val err = new StringBuilder()
    val logger = sp.ProcessLogger(
      x => out.append(x).append('\n'),
      x => err.append(x).append('\n')
    )

    val pb = sp.Process(cmd, Option(cwd).map(_.toFile))
    val res = Try { Await.result(Future(pb.!(logger)), to) }

    (res, out.result(), err.toString())
  }

  def runArgvWithBangBang(to: Duration = 30.seconds, cwd: Path = null)(
      cmd: String*
  ): (Try[String], String) = {
    val err = new StringBuilder()
    val logger = sp.ProcessLogger(
      _ => {},
      x => err.append(x).append('\n')
    )

    val pb = sp.Process(cmd, Option(cwd).map(_.toFile))
    val res = Try { Await.result(Future(pb.!!(logger)), to) }

    (res, err.toString())
  }

}
