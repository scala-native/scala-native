import java.util.Locale
import java.util.concurrent.TimeUnit

val osName = System
  .getProperty("os.name", "unknown")
  .toLowerCase(Locale.ROOT)
val isWindows = osName.startsWith("windows")
val isMac = osName.startsWith("mac")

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

// Base configuration - multithreading required
nativeConfig ~= { _.withMultithreading(true) }

// =============================================================================
// Test Helpers
// =============================================================================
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

def runScenario(binary: java.io.File, gc: scala.scalanative.build.GC)(
    scenario: String,
    timeoutSeconds: Int,
    expectNonZeroExit: Boolean = false,
    expectedError: Option[String] = None,
    envVars: Map[String, String] = Map.empty
): Unit = {
  println(s"Running scenario: $scenario, GC=${gc}")

  val pb = new ProcessBuilder(binary.getAbsolutePath, scenario)

  // Default env vars for faster tests
  val defaultEnv = Map(
    "SCALANATIVE_GC_SYNC_TIMEOUT_MS" -> "3000",
    "SCALANATIVE_GC_SYNC_WARNING_INTERVAL_MS" -> "1000"
  )
  val allEnv = defaultEnv ++ envVars
  allEnv.foreach { case (k, v) => pb.environment().put(k, v) }

  val errors = java.io.File.createTempFile("gc-deadlock", ".err")
  pb.inheritIO().redirectError(errors)
  val proc = pb.start()

  val finished = proc.waitFor(timeoutSeconds, TimeUnit.SECONDS)
  if (!finished) proc.destroyForcibly().waitFor()
  val stderr = IO.read(errors)
  errors.delete()
  System.err.print(stderr)
  if (!finished) {
    throw new RuntimeException(
      s"FAIL: $scenario did not complete within $timeoutSeconds seconds"
    )
  }

  val exitCode = proc.exitValue()

  if (expectNonZeroExit) {
    // We expect the binary to abort() after detecting stuck thread
    println(s"$scenario exited with code: $exitCode (expected non-zero)")
  } else {
    if (exitCode != 0) {
      throw new RuntimeException(s"FAIL: $scenario exited with code $exitCode")
    }
  }

  expectedError.filterNot(stderr.contains(_)).foreach { message =>
    throw new RuntimeException(s"FAIL: $scenario did not report: $message")
  }

  println(s"$scenario PASSED")
}

// =============================================================================
// Individual Test Tasks
// =============================================================================

/** Test: GC works correctly with @blocking annotation (baseline) */
lazy val testCorrect = taskKey[Unit]("Test correct @blocking behavior")
testCorrect := runScenario(
  binary = {
    implicit val conv: xsbti.FileConverter = Keys.fileConverter.value
    nativeExecutable((Compile / nativeLink).value)
  },
  gc = (Compile / nativeConfig).value.gc
)("correct", timeoutSeconds = 10)

/** Test: GC timeout detection when thread blocks without @blocking */
lazy val testDeadlock = taskKey[Unit]("Test deadlock detection with timeout")
testDeadlock := runScenario(
  binary = {
    implicit val conv: xsbti.FileConverter = Keys.fileConverter.value
    nativeExecutable((Compile / nativeLink).value)
  },
  gc = (Compile / nativeConfig).value.gc
)("deadlock", timeoutSeconds = 20, expectNonZeroExit = true)

/** Test: GC timeout detection when a thread waits forever in native code */
lazy val testPause = taskKey[Unit]("Test infinite wait deadlock detection")
testPause := runScenario(
  binary = {
    implicit val conv: xsbti.FileConverter = Keys.fileConverter.value
    nativeExecutable((Compile / nativeLink).value)
  },
  gc = (Compile / nativeConfig).value.gc
)(
  "pause",
  timeoutSeconds = 20,
  expectNonZeroExit = true,
  expectedError = Some("FATAL: Timeout after")
)

/** Test: GC detects zombie threads (threads that exited without cleanup) */
lazy val testZombie = taskKey[Unit]("Test zombie thread detection")
testZombie := runScenario(
  binary = {
    implicit val conv: xsbti.FileConverter = Keys.fileConverter.value
    nativeExecutable((Compile / nativeLink).value)
  },
  gc = (Compile / nativeConfig).value.gc
)(
  "zombie",
  timeoutSeconds = 20,
  // pthread_exit runs the GC cleanup on macOS
  expectedError =
    if (isMac) None else Some("Reaping mutator of terminated thread")
)

/** Test: a forked child can still collect - POSIX only */
lazy val testFork = taskKey[Unit]("Test GC in a child of fork()")
testFork := {
  if (isWindows)
    System.err.println("Skipping fork test on Windows")
  else
    runScenario(
      binary = {
        implicit val conv: xsbti.FileConverter = Keys.fileConverter.value
        nativeExecutable((Compile / nativeLink).value)
      },
      gc = (Compile / nativeConfig).value.gc
    )("fork", timeoutSeconds = 20)
}

/** Test: GC handles multiple stuck threads */
lazy val testAllocator = taskKey[Unit]("Test multiple blocking threads")
testAllocator := runScenario(
  binary = {
    implicit val conv: xsbti.FileConverter = Keys.fileConverter.value
    nativeExecutable((Compile / nativeLink).value)
  },
  gc = (Compile / nativeConfig).value.gc
)("allocator", timeoutSeconds = 20, expectNonZeroExit = true)

/** Run all tests with current GC */
lazy val testAll = taskKey[Unit]("Run all GC deadlock detection tests")
testAll := Def
  .sequential(
    testCorrect,
    testDeadlock,
    testPause,
    testZombie,
    testFork,
    testAllocator
  )
  .value
