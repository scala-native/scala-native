package scala.scalanative
package testinterface

import java.io.{DataInputStream, DataOutputStream, EOFException}
import java.net.Socket
import java.nio.charset.StandardCharsets

import scala.annotation.tailrec
import scala.concurrent.ExecutionContext
import scala.util.{Failure, Success, Try}

import scala.scalanative.meta.LinktimeInfo.isMultithreadingEnabled
import scala.scalanative.testinterface.common.RPCCore

/** Native RPC Core. */
private[testinterface] class NativeRPC(clientSocket: Socket)(implicit
    ec: ExecutionContext
) extends RPCCore {
  private lazy val inStream = new DataInputStream(clientSocket.getInputStream)
  private lazy val outStream = new DataOutputStream(
    clientSocket.getOutputStream
  )

  // Tests can report from many threads, the length and the body of a message
  // have to stay together on the stream.
  override def send(msg: String): Unit = {
    val body = msg.getBytes(StandardCharsets.UTF_16BE)
    outStream.synchronized {
      outStream.writeInt(msg.length)
      outStream.write(body)
    }
  }

  @tailrec
  private[testinterface] final def loop(): Int = {
    val msgLength =
      try {
        inStream.readInt()
      } catch {
        case _: EOFException => 0 // leave loop
      }

    if (msgLength <= 0) {
      0 // Always 0, all errors reported by Exception.
    } else {
      val msg = Array.fill(msgLength)(inStream.readChar).mkString
      handleMessage(msg)
      // We cannot control which ExecutionContext implementation is used by users
      // Run the queue execution context loop just to be sure we don't create deadlock
      concurrent.NativeExecutionContext.queueInternal.helpComplete()
      loop()
    }
  }
}
