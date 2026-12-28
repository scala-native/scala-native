package org.scalanative.testsuite.javalib.net

import java.io.{File, IOException}
import java.net.{JarURLConnection, URL}
import java.nio.file.{Files, Path}

import scala.annotation.nowarn

import org.junit.Assert._
import org.junit.Assume.assumeTrue
import org.junit.{After, Before, Test}

import org.scalanative.testsuite.javalib.nio.file.ZipTestArchive
import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform.isWindows

@nowarn("cat=deprecation")
class FileURLRemoteHostTest {
  private var dir: Path = null

  @Before def setUp(): Unit =
    dir = Files.createTempDirectory("file-url-host").toRealPath()

  @After def tearDown(): Unit = ZipTestArchive.deleteRecursively(dir)

  private def write(name: String): Unit =
    Files.write(dir.resolve(name), "hello".getBytes())

  private def read(url: String): String = {
    val in = new URL(url).openConnection().getInputStream()
    try new String(in.readAllBytes())
    finally in.close()
  }

  /** The directory as a path of a URL with a host. */
  private def localPath: String = {
    val path = dir.toString().replace('\\', '/')
    if (path.startsWith("/")) path else "/" + path
  }

  /** The directory on the administrative share of its drive, which only
   *  administrators can open. `localhost` in a URL is not a remote host.
   */
  private def sharePath: String = {
    assumeTrue("Windows only", isWindows)
    val path = localPath.replace(':', '$')
    assumeTrue(
      "Administrative share is not accessible",
      new File("//127.0.0.1" + path).exists()
    )
    path
  }

  @Test def localHosts(): Unit = {
    write("a.txt")
    Seq("", "localhost", "LOCALHOST", "~").foreach { host =>
      assertEquals(host, "hello", read(s"file://$host$localPath/a.txt"))
    }
  }

  @Test def remoteFileIsNotReadFromTheLocalPath(): Unit = {
    write("a.txt")
    assertThrows(
      classOf[IOException],
      read(s"file://127.0.0.1$localPath/a.txt")
    )
  }

  @Test def uncFile(): Unit = {
    val share = sharePath
    write("a.txt")
    write("sp ace.txt")
    assertEquals("hello", read(s"file://127.0.0.1$share/a.txt"))
    assertEquals("hello", read(s"file://127.0.0.1$share/a.txt#ref"))
    assertEquals("hello", read(s"file://127.0.0.1$share/sp%20ace.txt"))
    assertEquals("hello", read(s"file:////localhost$share/a.txt"))

    val c = new URL(s"file://127.0.0.1$share/a.txt").openConnection()
    try {
      assertEquals(5, c.getContentLength())
      assertEquals("text/plain", c.getContentType())
    } finally c.getInputStream().close()
  }

  @Test def uncDirectory(): Unit = {
    val share = sharePath
    Files.createDirectory(dir.resolve("sub"))
    write("sub/b")
    write("sub/a")
    assertEquals("a\nb\n", read(s"file://127.0.0.1$share/sub"))
  }

  @Test def uncMissingFile(): Unit = {
    val share = sharePath
    assertThrows(
      classOf[IOException],
      read(s"file://127.0.0.1$share/missing")
    )
  }

  @Test def uncJar(): Unit = {
    val share = sharePath
    ZipTestArchive.write(
      dir.resolve("a.jar"),
      Seq(ZipTestArchive.file("entry", "hello"))
    )
    val c = new URL(s"jar:file://127.0.0.1$share/a.jar!/entry")
      .openConnection()
      .asInstanceOf[JarURLConnection]
    c.setUseCaches(false)
    val in = c.getInputStream()
    try assertEquals('h'.toInt, in.read())
    finally in.close()
  }
}
