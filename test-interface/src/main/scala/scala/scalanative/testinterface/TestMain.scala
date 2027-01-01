package scala.scalanative
package testinterface

import java.io.IOException
import java.net.{InetAddress, Socket}

import scala.concurrent.ExecutionContext
import scala.util.control.NonFatal

import scalanative.meta.LinktimeInfo
import scalanative.posix.netinet.in
import scalanative.posix.sys.socket._
import scalanative.posix.unistd

object TestMain {

  /* Sandboxes that allow only "localhost" may refuse 127.0.0.1 sent as
   * ::ffff:127.0.0.1 over a dual-stack socket; retry on ::1.
   */
  private def connectToServer(port: Int): Socket = {
    def loopback(bytes: Int*) =
      InetAddress.getByAddress(bytes.map(_.toByte).toArray)
    try new Socket(loopback(127, 0, 0, 1), port)
    catch {
      case e: IOException =>
        try
          new Socket(
            loopback(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1),
            port
          )
        catch {
          // IllegalArgumentException on IPv4-only stacks
          case NonFatal(e6) =>
            e.addSuppressed(e6)
            throw e
        }
    }
  }

  // Loading debug metadata can take up to few seconds which might mess up timeout specific tests
  // Prefetch the debug metadata before the actual tests do start
  private def prefetchDebugInfo(): Unit =
    if (LinktimeInfo.sourceLevelDebuging.generateFunctionSourcePositions) {
      val shouldPrefetch =
        sys.env
          .get("SCALANATIVE_TEST_PREFETCH_DEBUG_INFO")
          .exists(v => v.isEmpty() || v == "1")
      if (shouldPrefetch)
        new RuntimeException().fillInStackTrace().ensuring(_ != null)
    }

  /** Main method of the test runner. */
  def main(args: Array[String]): Unit = {
    val exitCode = Command.parse(args.toList) match {
      case Left(error) =>
        System.err.println(error)
        System.err.println(Command.usage)
        StandaloneRunner.NotRun
      case Right(Command.Help) =>
        println(Command.usage)
        0
      case Right(Command.Connect(port)) =>
        runForBuildTool(port)
      case Right(command: Command.Standalone) =>
        prefetchDebugInfo()
        StandaloneRunner.run(command)
    }
    sys.exit(exitCode)
  }

  private def runForBuildTool(serverPort: Int): Int = {
    val clientSocket = connectToServer(serverPort)
    val nativeRPC = new NativeRPC(clientSocket)(ExecutionContext.global)
    val bridge = new TestAdapterBridge(nativeRPC)

    // Execute after creating connection with the TestRunnner server
    prefetchDebugInfo()

    bridge.start()
    nativeRPC.loop()
  }

}
