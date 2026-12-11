import java.nio.{ByteBuffer, ByteOrder}
import java.util.Locale
import java.util.concurrent.TimeUnit

import scala.scalanative.build.WindowsSubsystem

// SDL2 as installed by vcpkg (x64-windows-static), lib/SDL2-static.lib
val sdl2Dir = sys.env.get("SDL2_DIR").map(file)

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

nativeConfig ~= { c =>
  val sdl2Links = sdl2Dir.toSeq.flatMap { dir =>
    val lib = dir / "lib"
    val sdl2 =
      if ((lib / "SDL2-static.lib").exists()) "SDL2-static" else "SDL2"
    Seq(s"-L$lib", s"-l$sdl2") ++
      Seq(
        "user32",
        "gdi32",
        "winmm",
        "imm32",
        "ole32",
        "oleaut32",
        "version",
        "uuid",
        "advapi32",
        "setupapi",
        "shell32"
      ).map("-l" + _)
  }
  c.withWindowsSubsystem(WindowsSubsystem.windows)
    .withLinkingOptions(_ ++ sdl2Links)
}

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

lazy val checkSdlApp = taskKey[Unit]("Build and run the SDL2 application")
checkSdlApp := Def.taskDyn {
  if (!isWindows) Def.task(println("Skipping SDL2 test, requires Windows"))
  else if (sdl2Dir.isEmpty) Def.task {
    if (sys.env.contains("SCALANATIVE_TEST_REQUIRE_SDL2"))
      sys.error("SDL2_DIR is not set")
    println("Skipping SDL2 test, SDL2_DIR is not set")
  }
  else
    Def.task {
      implicit val conv: xsbti.FileConverter = Keys.fileConverter.value
      val binary = nativeExecutable((Compile / nativeLink).value)
      val subsystem = peSubsystem(binary)
      assert(subsystem == 2, s"PE subsystem $subsystem, expected GUI (2)")

      val proc = new ProcessBuilder(binary.getAbsolutePath, "3", "hello world")
        .redirectErrorStream(true)
        .start()
      val output = IO.readStream(proc.getInputStream)
      assert(proc.waitFor(60, TimeUnit.SECONDS), "timed out")
      println(output)
      val exitCode = proc.exitValue()
      assert(exitCode == 3, s"exit code $exitCode")
      Seq(
        "args: 3|hello world",
        "gui: true",
        "user event: 42"
      ).foreach { line =>
        assert(output.linesIterator.contains(line), s"missing '$line'")
      }
      assert(output.linesIterator.exists(_.startsWith("SDL 2.")), "no version")
    }
}.value
