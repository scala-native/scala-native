package scala.scalanative
package testinterface

import java.io.{
  ByteArrayInputStream, ByteArrayOutputStream, DataInputStream, OutputStream
}
import java.net.Socket

import scala.concurrent.ExecutionContext

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.meta.LinktimeInfo.isMultithreadingEnabled

class NativeRPCTest {
  import NativeRPCTest._

  // Issue 5898
  @Test def concurrentSendsDoNotInterleave(): Unit =
    if (isMultithreadingEnabled) {
      val threadsCount = 4
      val messagesPerThread = 250
      // All of the messages have the same length
      val messages = List
        .range(1000, 1000 + threadsCount * messagesPerThread)
        .map(_.toString)

      val sent = new YieldingOutputStream
      val rpc = new NativeRPC(new Socket() {
        override def getOutputStream(): OutputStream = sent
      })(ExecutionContext.global)

      val threads = messages.grouped(messagesPerThread).toList.map { group =>
        new Thread(() => group.foreach(rpc.send(_)))
      }
      threads.foreach(_.start())
      threads.foreach(_.join())

      val in = new DataInputStream(new ByteArrayInputStream(sent.toByteArray()))
      val received = List.fill(messages.size) {
        assertEquals("message length", 4, in.readInt())
        List.fill(4)(in.readChar()).mkString
      }
      assertEquals(messages, received.sorted)
      assertEquals("trailing bytes", 0, in.available())
    }
}

object NativeRPCTest {

  /** Lets the other threads run between any two writes. */
  private class YieldingOutputStream extends ByteArrayOutputStream {
    override def write(b: Array[Byte], off: Int, len: Int): Unit = {
      synchronized(super.write(b, off, len))
      Thread.`yield`()
    }
  }
}
