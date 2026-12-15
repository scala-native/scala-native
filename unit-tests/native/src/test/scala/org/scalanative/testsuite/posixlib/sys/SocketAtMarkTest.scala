package org.scalanative.testsuite.posixlib
package sys

import org.junit.Assert._
import org.junit.{BeforeClass, Test}

import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.posix.errno._
import scala.scalanative.posix.sys.socket._
import scala.scalanative.windows.WinSocketApiOps

object SocketAtMarkTest {
  @BeforeClass def before(): Unit =
    if (isWindows) WinSocketApiOps.init()
}

class SocketAtMarkTest {
  @Test def noUrgentData(): Unit = {
    val fd = socket(AF_INET, SOCK_STREAM, 0)
    assertTrue(s"socket failed: $errno", fd >= 0)
    try assertEquals(0, sockatmark(fd))
    finally SocketTestHelpers.closeSocket(fd)
  }

  @Test def invalidDescriptor(): Unit = {
    assertEquals(-1, sockatmark(-1))
    assertEquals(EBADF, errno)
  }
}
