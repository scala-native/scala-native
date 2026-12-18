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
      val checks = (baseDirectory.value / "lldb_checks.py").getAbsolutePath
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
      val outcome =
        if (result.exists()) IO.read(result).trim
        else s"no result was written, LLDB exited with ${process.exitValue()}"
      IO.delete(result)
      if (outcome != "OK")
        throw new RuntimeException(s"LLDB formatter checks failed: $outcome")
      log.info("LLDB formatter checks passed")
  }
}
