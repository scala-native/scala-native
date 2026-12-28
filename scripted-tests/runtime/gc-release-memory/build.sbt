import java.util.concurrent.TimeUnit

enablePlugins(ScalaNativePlugin)

Compile / mainClass := Some("Main")

scalaVersion := {
  val scalaVersion = System.getProperty("scala.version")
  if (scalaVersion == null)
    throw new RuntimeException(
      """|The system property 'scala.version' is not defined.
         |Specify this property using the scriptedLaunchOpts -D.""".stripMargin
    )
  else scalaVersion
}

def nativeExecutable(
    linkOutput: Any
)(implicit conv: xsbti.FileConverter): java.io.File =
  linkOutput match {
    case f: java.io.File           => f
    case ref: xsbti.VirtualFileRef => conv.toPath(ref).toFile()
  }

lazy val runRelease = taskKey[Unit](
  "Give the free heap back to the OS and use it again"
)

runRelease := {
  implicit val conv: xsbti.FileConverter = Keys.fileConverter.value
  val binary = nativeExecutable((Compile / nativeLink).value)
  runBinary(binary, "GC_MAXIMUM_HEAP_SIZE" -> "2G")()
  // MiB of arrays to fill the heap with: it shrinks after the second one only
  Seq("12", "48").foreach { filled =>
    runBinary(
      binary,
      "GC_INITIAL_HEAP_SIZE" -> "16M",
      "GC_MAXIMUM_HEAP_SIZE" -> "64M"
    )(filled)
  }
}

def runBinary(binary: java.io.File, env: (String, String)*)(
    args: String*
): Unit = {
  val proc = new ProcessBuilder((binary.getAbsolutePath +: args): _*)
  proc.environment().keySet().removeIf(_.startsWith("GC_"))
  // The build compiles the one from its own environment in as the default
  proc.environment().put("GC_MAX_FREE_RATIO", "0.8")
  env.foreach { case (key, value) => proc.environment().put(key, value) }
  proc.inheritIO()

  val running = proc.start()
  if (!running.waitFor(120, TimeUnit.SECONDS)) {
    running.destroyForcibly()
    throw new RuntimeException("Heap release test did not finish within 120s")
  }

  val exitCode = running.exitValue()
  if (exitCode != 0)
    throw new RuntimeException(s"Heap release test exited with $exitCode")
}
