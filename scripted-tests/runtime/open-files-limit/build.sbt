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

val OptOut = "SCALANATIVE_NO_MAX_FD_LIMIT"
val Lowered = 256L
val Cap = 1L << 20
val OpenMax = 10240L

// The JVM running sbt has already raised the soft limit, lower it first.
def runBinary(binary: String, optOut: Boolean): (Long, Long) = {
  val proc = new java.lang.ProcessBuilder(
    "sh",
    "-c",
    s"""ulimit -Sn $Lowered && exec "$$0"""",
    binary
  )
  proc.environment().remove(OptOut)
  if (optOut) proc.environment().put(OptOut, "1")
  proc.redirectErrorStream(true)
  val running = proc.start()
  val output = scala.io.Source.fromInputStream(running.getInputStream).mkString
  val exitCode = running.waitFor()
  if (exitCode != 0)
    throw new RuntimeException(s"Exit code $exitCode:\n$output")
  def parse(v: String) = if (v == "unlimited") Long.MaxValue else v.toLong
  val Limits = """soft=(\S+) hard=(\S+)""".r
  output.trim match {
    case Limits(soft, hard) => (parse(soft), parse(hard))
    case other => throw new RuntimeException(s"Unexpected output: $other")
  }
}

lazy val checkOpenFilesLimit =
  taskKey[Unit]("Check the soft limit of open files raised on startup")

checkOpenFilesLimit := {
  implicit val conv: xsbti.FileConverter = Keys.fileConverter.value
  val binary = nativeExecutable((Compile / nativeLink).value).getAbsolutePath
  val isMac = System.getProperty("os.name").toLowerCase.contains("mac")

  val (soft, hard) = runBinary(binary, optOut = false)
  val expected =
    if (hard == Long.MaxValue || (isMac && hard > Cap)) Cap else hard
  val accepted = if (isMac) Set(expected, OpenMax) else Set(expected)
  if (hard > Lowered && !accepted(soft))
    throw new RuntimeException(
      s"Expected soft=$expected, got $soft (hard=$hard)"
    )

  val (optedOut, _) = runBinary(binary, optOut = true)
  if (optedOut != Lowered)
    throw new RuntimeException(
      s"Expected soft=$Lowered with $OptOut, got $optedOut"
    )
}
