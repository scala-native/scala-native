// SPDX-License-Identifier: Apache-2.0
// Part of Scala Native. See LICENSE.md for the Apache License, Version 2.0.

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files
import java.util.concurrent.TimeUnit

enablePlugins(ScalaNativePlugin)

Compile / mainClass := Some("Main")

scalaVersion := {
  val version = System.getProperty("scala.version")
  if (version == null)
    sys.error("Specify scala.version using scriptedLaunchOpts.")
  else version
}

// Exercise the actual common-pool worker and compensation paths.
nativeConfig ~= { _.withMultithreading(true) }

def nativeExecutable(
    linkOutput: Any
)(implicit conv: xsbti.FileConverter): java.io.File =
  linkOutput match {
    case f: java.io.File           => f
    case ref: xsbti.VirtualFileRef => conv.toPath(ref).toFile()
  }

def runScenario(binary: java.io.File, scenario: String): Unit = {
  val log = Files.createTempFile("fork-join-common-pool-", ".log")
  var child: Process = null
  var reaped = false
  var interrupted = false
  var primary: Throwable = null

  def record(t: Throwable): Unit = {
    if (t.isInstanceOf[InterruptedException]) interrupted = true
    if (primary == null) primary = t
    else if (primary ne t) primary.addSuppressed(t)
  }

  try {
    try {
      child = new ProcessBuilder(binary.getAbsolutePath, scenario)
        .redirectErrorStream(true)
        .redirectOutput(log.toFile)
        .start()
      reaped = child.waitFor(30L, TimeUnit.SECONDS)
      if (!reaped) sys.error(s"$scenario did not finish within 30 seconds")
      val output = new String(Files.readAllBytes(log), UTF_8)
      print(output)
      val passed = output.split("\\r?\\n").contains(s"PASS $scenario")
      if (child.exitValue() != 0 || !passed)
        sys.error(s"$scenario exited with ${child.exitValue()} without passing")
    } catch { case t: Throwable => record(t) }

    if (child != null && !reaped) {
      try {
        val _ = child.destroyForcibly()
      } catch { case t: Throwable => record(t) }
      // A force-kill request does not mean the child has exited.
      try {
        reaped = child.waitFor(5L, TimeUnit.SECONDS)
        if (!reaped)
          record(
            new IllegalStateException(
              s"$scenario child did not exit after force-kill"
            )
          )
      } catch { case t: Throwable => record(t) }
    }

    if (primary == null && reaped) {
      try {
        val _ = Files.deleteIfExists(log)
      } catch { case t: Throwable => record(t) }
    }
    if (primary != null) {
      val state = if (reaped) "child exited" else "child exit not confirmed"
      try System.err.println(s"$scenario ($state); retained log: $log")
      catch { case t: Throwable => record(t) }
      throw primary
    }
  } finally {
    if (interrupted) Thread.currentThread().interrupt()
  }
}

lazy val testCommonPoolProperties =
  taskKey[Unit]("Check common pool numeric properties")
testCommonPoolProperties := Def.taskDyn {
  val hostJdk = sys
    .props("java.specification.version")
    .stripPrefix("1.")
    .takeWhile(_.isDigit)
    .toInt
  if (hostJdk < 19)
    Def.task(
      println(
        "Skipping common pool properties: requires JDK 19 or newer to compile setParallelism."
      )
    )
  else
    Def.task {
      implicit val conv: xsbti.FileConverter = Keys.fileConverter.value
      val binary = nativeExecutable((Compile / nativeLink).value)
      Seq(
        "zero-parallelism",
        "negative-parallelism",
        "oversize-parallelism",
        "malformed-parallelism",
        "overflow-parallelism",
        "absent-parallelism",
        "zero-spares",
        "malformed-spares"
      ).foreach(runScenario(binary, _))
    }
}.value
