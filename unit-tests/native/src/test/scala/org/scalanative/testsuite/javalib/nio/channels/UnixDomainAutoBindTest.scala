package org.scalanative.testsuite.javalib.nio.channels

import java.net.{StandardProtocolFamily, UnixDomainSocketAddress}
import java.nio.channels.ServerSocketChannel
import java.nio.file.{Files, Path}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import scala.scalanative.meta.LinktimeInfo.isWindows

/* U3: ServerSocketChannel.bind(null) for UNIX picks its directory from
 * jdk.net.unixdomain.tmpdir, then java.io.tmpdir. Native-only: a JVM may read
 * the property once, at startup.
 */
class UnixDomainAutoBindTest {
  private final val Prop = "jdk.net.unixdomain.tmpdir"

  private def autoBound(): Path = {
    val s = ServerSocketChannel.open(StandardProtocolFamily.UNIX)
    try {
      s.bind(null)
      s.getLocalAddress().asInstanceOf[UnixDomainSocketAddress].getPath()
    } finally s.close()
  }

  private def withProperty[T](name: String, value: String)(body: => T): T = {
    val old = System.getProperty(name)
    if (value == null) System.clearProperty(name)
    else System.setProperty(name, value)
    try body
    finally {
      if (old == null) System.clearProperty(name)
      else System.setProperty(name, old)
    }
  }

  @Test def usesUnixDomainTmpdirProperty(): Unit = {
    assumeFalse("no UNIX channels on Windows yet", isWindows)
    val dir = Files.createTempDirectory("sn-uds-prop")
    try {
      val path = withProperty(Prop, dir.toString)(autoBound())
      assertEquals(dir, path.getParent())
      assertTrue("not deleted on close", Files.exists(path))
      Files.delete(path)
    } finally Files.deleteIfExists(dir)
  }

  @Test def fallsBackToJavaIoTmpdir(): Unit = {
    assumeFalse("no UNIX channels on Windows yet", isWindows)
    val dir = Files.createTempDirectory("sn-uds-io")
    try {
      val path = withProperty(Prop, null) {
        withProperty("java.io.tmpdir", dir.toString)(autoBound())
      }
      assertEquals(dir, path.getParent())
      Files.delete(path)
    } finally Files.deleteIfExists(dir)
  }
}
