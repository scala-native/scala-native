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

val isWindows = sys.props("os.name").toLowerCase.contains("windows")
// Windows counterpart of stripping: link without a PDB
val noPdb = "-Wl,/DEBUG:NONE"
lazy val withoutPdb = taskKey[Seq[String]]("Linking options without a PDB")
withoutPdb := (if (isWindows) Seq(noPdb) else Nil)

// Stack trace test runner - runs the compiled binary and checks exit code
lazy val runStackTraceTest =
  taskKey[Unit]("Run stack trace test with current configuration")
runStackTraceTest := {
  import scala.sys.process._
  implicit val conv: xsbti.FileConverter = Keys.fileConverter.value

  val log = streams.value.log
  val config = nativeConfig.value

  log.info(s"Running stack trace test:")
  log.info(s"  mode: ${config.mode}")
  log.info(s"  sourceLevelDebugging: ${config.sourceLevelDebuggingConfig}")

  val bin = (Compile / nativeLink).value
  // Release-size Windows binaries have no symbol table
  val names =
    if (isWindows && config.mode == Mode.releaseSize) "module-offsets"
    else "symbols"
  val result =
    Process(nativeExecutable(bin).getAbsolutePath, None, "FRAME_NAMES" -> names).!

  if (result != 0) {
    throw new RuntimeException(
      s"Stack trace test failed with exit code $result"
    )
  }
  log.info("Stack trace test passed!")
}

// Windows: binaries must not depend on dbghelp.dll and
// reference a PDB only in debug mode, unless linked with /DEBUG:NONE.
lazy val checkWindowsDebugArtifacts =
  taskKey[Unit]("Check dbghelp import and PDB presence on Windows")
checkWindowsDebugArtifacts := {
  implicit val conv: xsbti.FileConverter = Keys.fileConverter.value
  val config = nativeConfig.value
  val bin = nativeExecutable((Compile / nativeLink).value)
  if (isWindows) {
    // Import names are ASCII, the runtime's LoadLibraryW argument is UTF-16
    val content =
      new String(java.nio.file.Files.readAllBytes(bin.toPath), "ISO-8859-1")
    assert(
      !content.toLowerCase.contains("dbghelp.dll"),
      s"$bin imports dbghelp.dll"
    )
    val expectPdb = config.mode == scala.scalanative.build.Mode.debug &&
      !config.linkingOptions.contains(noPdb)
    val hasPdb = content.contains(".pdb")
    assert(hasPdb == expectPdb, s"Expected PDB: $expectPdb, found: $hasPdb")
  }
}
