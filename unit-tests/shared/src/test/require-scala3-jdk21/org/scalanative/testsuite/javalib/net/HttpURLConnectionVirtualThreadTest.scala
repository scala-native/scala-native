package org.scalanative.testsuite.javalib.net

import java.io.InputStream
import java.net.{HttpURLConnection, URI}
import java.nio.charset.StandardCharsets.UTF_8
import java.util.concurrent.{ConcurrentLinkedQueue, CountDownLatch, TimeUnit}

import org.junit.Assert._
import org.junit.{BeforeClass, Test}

import scala.scalanative.junit.utils.AssumesHelper

/* HttpURLConnection on virtual threads: requests run over java.net.Socket,
 * which parks on socket readiness.
 */
object HttpURLConnectionVirtualThreadTest {
  @BeforeClass def checkRuntime(): Unit =
    AssumesHelper.assumeSupportsVirtualThreads()
}

class HttpURLConnectionVirtualThreadTest {
  import HttpURLConnectionTest._

  private def readAll(in: InputStream): String =
    try new String(in.readAllBytes(), UTF_8)
    finally in.close()

  @Test def requestsFromVirtualThreads(): Unit =
    withServer(r => ok("hello " + r.line.split(' ')(1))) { server =>
      val n = 32
      val done = new CountDownLatch(n)
      val results = new ConcurrentLinkedQueue[String]()
      val failures = new ConcurrentLinkedQueue[Throwable]()
      for (i <- 0 until n)
        Thread.ofVirtual().start { () =>
          try {
            val c = URI
              .create(s"${server.base}/v$i")
              .toURL()
              .openConnection()
              .asInstanceOf[HttpURLConnection]
            c.setReadTimeout(10000)
            assertEquals(200, c.getResponseCode())
            results.add(readAll(c.getInputStream()))
          } catch { case t: Throwable => failures.add(t) }
          finally done.countDown()
        }
      assertTrue(done.await(30, TimeUnit.SECONDS))
      if (!failures.isEmpty) throw failures.peek()
      assertEquals(n, results.size())
      assertTrue(results.contains("hello /v7"))
    }
}
