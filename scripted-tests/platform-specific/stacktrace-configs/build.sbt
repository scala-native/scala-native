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
val isMac = sys.props("os.name").toLowerCase.contains("mac")
// Windows counterpart of stripping: link without a PDB
val noPdb = "-Wl,/DEBUG:NONE"
lazy val withoutPdb = taskKey[Seq[String]]("Linking options without a PDB")
withoutPdb := (if (isWindows) Seq(noPdb) else Nil)

// Runs the binary and, on Windows, checks it does not depend on dbghelp.dll
// and references a PDB only in debug mode, unless linked with /DEBUG:NONE.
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

  val bin = nativeExecutable((Compile / nativeLink).value)
  // Release-size emits an empty symbol table, unused on macOS
  val names =
    if (!isMac && config.mode == Mode.releaseSize &&
        !config.sourceLevelDebuggingConfig.generateFunctionSourcePositions)
      "module-offsets"
    else "symbols"
  // Calls are marked with the name of the method they are in
  val call = """// call in (\w+)$""".r.unanchored
  val callLines = (Compile / sources).value
    .filter(_.getName == "Main.scala")
    .flatMap(IO.readLines(_))
    .zipWithIndex
    .collect { case (call(method), idx) => s"$method=${idx + 1}" }
    .mkString(",")
  // On macOS dsymutil does not find the object file of an LTO link
  val hasLines =
    config.sourceLevelDebuggingConfig.generateFunctionSourcePositions &&
      !(isMac && config.lto != LTO.none)
  val expectedLines =
    if (hasLines) Seq("CALL_LINES" -> callLines) else Nil
  val env = ("FRAME_NAMES" -> names) +: expectedLines
  val result = Process(bin.getAbsolutePath, None, env: _*).!
  if (result != 0) {
    throw new RuntimeException(
      s"Stack trace test failed with exit code $result"
    )
  }

  if (isWindows && !config.sourceLevelDebuggingConfig.enabled) {
    // Import names are ASCII, the runtime's LoadLibraryW argument is UTF-16
    val content =
      new String(java.nio.file.Files.readAllBytes(bin.toPath), "ISO-8859-1")
    assert(
      !content.toLowerCase.contains("dbghelp.dll"),
      s"$bin imports dbghelp.dll"
    )
    val expectPdb =
      config.mode == Mode.debug && !config.linkingOptions.contains(noPdb)
    val hasPdb = content.contains(".pdb")
    assert(hasPdb == expectPdb, s"Expected PDB: $expectPdb, found: $hasPdb")
  }
  log.info("Stack trace test passed!")
}
