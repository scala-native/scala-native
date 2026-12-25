import java.nio.{ByteBuffer, ByteOrder}
import java.util.Locale
import java.util.concurrent.TimeUnit

import scala.scalanative.build.WindowsSubsystem

val isWindows = System
  .getProperty("os.name", "unknown")
  .toLowerCase(Locale.ROOT)
  .startsWith("windows")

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

nativeConfig ~= { _.withMultithreading(true) }

def nativeExecutable(
    linkOutput: Any
)(implicit conv: xsbti.FileConverter): java.io.File =
  linkOutput match {
    case f: java.io.File           => f
    case ref: xsbti.VirtualFileRef => conv.toPath(ref).toFile()
  }

// IMAGE_OPTIONAL_HEADER.Subsystem, at the same offset in PE32 and PE32+
def peSubsystem(binary: java.io.File): Int = {
  val bytes = ByteBuffer
    .wrap(java.nio.file.Files.readAllBytes(binary.toPath))
    .order(ByteOrder.LITTLE_ENDIAN)
  val pe = bytes.getInt(0x3c)
  assert(bytes.getInt(pe) == 0x00004550, "missing PE signature")
  bytes.getShort(pe + 4 + 20 + 68) & 0xffff
}

lazy val checkApp = taskKey[Unit]("Run the executable and check its output")
checkApp := {
  implicit val conv: xsbti.FileConverter = Keys.fileConverter.value
  val config = nativeConfig.value
  val binary = nativeExecutable((Compile / nativeLink).value)
  val gui = isWindows && config.windowsSubsystem == WindowsSubsystem.windows

  if (isWindows) {
    val expected = if (gui) 2 else 3 // IMAGE_SUBSYSTEM_WINDOWS_GUI or _CUI
    val actual = peSubsystem(binary)
    assert(actual == expected, s"PE subsystem $actual, expected $expected")
  }

  val (exitCode, output) = IO.withTemporaryFile("checkApp", ".log") { log =>
    val proc = new ProcessBuilder(binary.getAbsolutePath, "7", "hello world")
      .redirectErrorStream(true)
      .redirectOutput(log)
      .start()
    val exited = proc.waitFor(60, TimeUnit.SECONDS)
    if (!exited) proc.destroyForcibly().waitFor()
    val output = IO.read(log)
    println(output)
    assert(exited, "timed out")
    (proc.exitValue(), output)
  }
  assert(exitCode == 7, s"exit code $exitCode")
  val expectedLines =
    Seq(
      "args: 7|hello world",
      "thread joined",
      "stderr works",
      s"subsystem: ${config.windowsSubsystem.name}",
      s"gui: $gui"
    ) ++
      (if (gui) Seq("console: false") else Nil)
  expectedLines.foreach { line =>
    assert(output.linesIterator.contains(line), s"missing '$line'")
  }
}
