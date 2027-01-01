package scala.scalanative.testinterface

import java.io.File
import java.nio.file.Files

import scala.concurrent.Await
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.duration._

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import scala.scalanative.build.Logger

class NativeRunnerRPCTest {

  /** Runs a shell script which never connects, returns the reported failure. */
  private def failureOf(script: String): Throwable = {
    assumeFalse(
      "Requires a POSIX shell",
      System.getProperty("os.name").startsWith("Windows")
    )
    val file = File.createTempFile("test-runner", ".sh")
    try {
      Files.write(file.toPath(), s"#!/bin/sh\n$script\n".getBytes("UTF-8"))
      assertTrue(file.setExecutable(true))
      val rpc = new NativeRunnerRPC(
        executableFile = file,
        envVars = Map.empty,
        workingDirectory = None,
        args = Nil,
        logger = Logger.nullLogger
      )
      // Shorter than the time the runner waits for the connection
      Await.result(rpc.runner.future.failed, 20.seconds)
    } finally file.delete()
  }

  private def assertExitCode(expected: Int, failure: Throwable): Unit =
    assertTrue(
      s"unexpected failure: $failure",
      String
        .valueOf(failure.getMessage())
        .contains(s"finished with non-zero value $expected ")
    )

  @Test def reportsProcessFailingBeforeConnection(): Unit =
    for (_ <- 1 to 20) assertExitCode(3, failureOf("exit 3"))

  @Test def reportsFailureWhenChildKeepsOutputOpen(): Unit =
    assertExitCode(3, failureOf("sleep 30 &\nexit 3"))
}
