import scala.sys.process.{Process, ProcessLogger}

import scala.scalanative.build.Discover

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

// A library using the C++ exception backend, called from a C++ host (#3595)
nativeConfig ~= { c =>
  c.withBuildTarget(scalanative.build.BuildTarget.libraryStatic)
    .withBaseName("test")
    .withCppOptions(c.cppOptions :+ "-fcxx-exceptions")
}

lazy val testHost = taskKey[Unit]("Run the C++ host using the SN library")
testHost := {
  val log = streams.value.log
  val libPath = crossTarget.value
  val outExt = if (PlatformInfo.isWindows) "exe" else "out"
  val outFile = baseDirectory.value / s"host.$outExt"
  val platformLibs =
    if (PlatformInfo.isWindows) Seq("advapi32", "userenv", "dbghelp")
    else Seq("pthread", "dl")
  val compile = Seq(
    Discover.clangpp().toAbsolutePath.toString,
    (baseDirectory.value / "src" / "main" / "c" / "host.cpp").absolutePath,
    "-o",
    outFile.absolutePath,
    s"-L${libPath.absolutePath}",
    "-ltest"
  ) ++ platformLibs.map("-l" + _)
  assert(Process(compile, libPath).! == 0, "failed to compile host")

  // what() of an exception caught by the host describes the Scala exception
  val caught = Process(outFile.absolutePath, libPath).!
  assert(caught == 0, s"host failed with code $caught")

  // An exception the host never catches is reported before aborting
  val stderr = new StringBuilder
  val uncaught = Process(Seq(outFile.absolutePath, "uncaught"), libPath)
    .!(ProcessLogger(_ => (), line => stderr.append(line).append('\n')))
  val output = stderr.toString
  log.info(output)
  assert(uncaught != 0, "uncaught exception did not terminate the host")
  // Frame names depend on the platform and on symbols surviving optimization,
  // so only the exception itself is checked
  Seq(
    "Uncaught Scala exception",
    "libtest$ScalaBoom: boom from Scala"
  ).foreach { expected =>
    assert(output.contains(expected), s"missing '$expected' in:\n$output")
  }
}
