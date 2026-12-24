package org.scalanative.testsuite.javalib.io

import java.io._
import java.net.URI

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform._

import scala.scalanative.junit.utils.AssumesHelper._

class FileTest {

  @Test def tryToCreateFileWithBadUri(): Unit = {
    val badURIs = Array(
      new URI("http://foo.com/"),
      new URI("relpath/foo.txt"),
      new URI("file://path?foo=bar"),
      new URI("file://path#frag"),
      new URI("file://user@host/path"),
      new URI("file://host:8080/path")
    )

    for (uri <- badURIs) {
      assertThrows(classOf[IllegalArgumentException], new File(uri))
    }
  }

  @Test def getUriFromFile(): Unit = {
    val u1 = new File("path").toURI
    assertNotNull(u1)
    assertEquals("file", u1.getScheme)
    assertTrue(u1.getPath.endsWith("path"))

    val absPathString =
      if (isWindows) raw"C:\path\to\file.txt"
      else "/path/to/file.txt"
    val expectedPath =
      if (isWindows) "/C:/path/to/file.txt"
      else absPathString
    val u2 = new File(absPathString).toURI
    assertNotNull(u2)
    assertEquals("file", u2.getScheme)
    assertEquals(expectedPath, u2.getPath())
    assertEquals(s"file:$expectedPath", u2.toString)
  }

  @Test def getCanonicalPathForRelativePath(): Unit = {
    assumeNotCrossCompiling() // when running with qemu realpath fails with Function not implemented
    val cwd = {
      val dir = System.getProperty("user.dir")
      assertNotNull(dir)
      dir.stripSuffix(java.io.File.separator)
    }

    def assertCanonicalPathEquals(expected: String, tested: String) =
      assertEquals(
        tested,
        expected.replace(File.separator, "/"),
        new File(tested)
          .getCanonicalPath()
          .replace(File.separator, "/")
          .stripSuffix("/")
      )

    assertCanonicalPathEquals(cwd, ".")
    assertCanonicalPathEquals(cwd, "")
    assertCanonicalPathEquals(s"$cwd/foo/bar/baz", "./foo/bar/baz")
    assertCanonicalPathEquals(s"$cwd/foo/bar/baz", "foo/bar/baz")
    assertCanonicalPathEquals(s"$cwd/foo/baz", "./foo/bar/../baz")
    assertCanonicalPathEquals(cwd, "foo/../baz/..")
  }

  private def windowsDriveUserDir(): String = {
    assumeTrue("Windows only", isWindows)
    val userDir = System.getProperty("user.dir")
    assumeTrue(
      s"user.dir on a drive: $userDir",
      userDir.length > 2 && userDir(1) == ':'
    )
    userDir
  }

  @Test def getAbsolutePathForRelativePath(): Unit = {
    val sep = File.separator
    val cwd = System.getProperty("user.dir").stripSuffix(sep)
    val expected = Seq(cwd, "foo", "bar").mkString(sep)
    val files = Seq(
      new File(s"foo${sep}bar"),
      new File("foo", "bar"),
      new File(new File("foo"), "bar"),
      new File(s"foo${sep}bar${sep}baz").getParentFile()
    )
    for (file <- files) {
      assertFalse(file.isAbsolute())
      assertEquals(s"foo${sep}bar", file.getPath())
      assertEquals(expected, file.getAbsolutePath())
      assertEquals(expected, file.getAbsolutePath())
      assertEquals(expected, file.getAbsoluteFile().getPath())
      assertEquals(files.head, file)
    }
  }

  @Test def createNewFileReturnsFalseIfPathExists(): Unit = {
    val file = File.createTempFile("test", ".tmp")
    try {
      val out = new FileOutputStream(file)
      try out.write(Array[Byte](1, 2, 3))
      finally out.close()
      assertFalse("existing file", file.createNewFile())
      assertEquals("length", 3L, file.length())
      assertFalse("directory", file.getParentFile().createNewFile())
    } finally file.delete()
  }

  // Since JDK 25 the empty path is the current directory
  @Test def emptyPathDoesNotExist(): Unit = {
    assumeFalse(executingInJVM && !executingInJVMOnLowerThanJDK(25))
    val file = new File("")
    assertFalse("exists", file.exists())
    assertFalse("isDirectory", file.isDirectory())
    assertFalse("isFile", file.isFile())
    assertFalse("isHidden", file.isHidden())
    assertFalse("canRead", file.canRead())
    assertFalse("canWrite", file.canWrite())
    assertFalse("canExecute", file.canExecute())
    assertEquals("length", 0L, file.length())
    assertEquals("lastModified", 0L, file.lastModified())
    assertNull("list", file.list())
    assertFalse("setLastModified", file.setLastModified(1000L))
    assertFalse("mkdirs", file.mkdirs())
    val path = java.nio.file.Paths.get("")
    if (isWindows) assertTrue(java.nio.file.Files.exists(path))
  }

  @Test def listReturnsNullUnlessDirectory(): Unit = {
    val file = File.createTempFile("test", ".tmp")
    try assertNull(file.list())
    finally file.delete()
    assertNull(file.list())
    assertNull(file.listFiles())
    assertTrue(file.mkdir())
    try assertEquals(0, file.list().length)
    finally file.delete()
  }

  @Test def rootRelativePathResolvesAgainstCurrentDrive(): Unit = {
    val userDir = windowsDriveUserDir()
    val drive = userDir.substring(0, 2)
    val file = new File(raw"\temp")
    assertFalse(file.isAbsolute())
    assertEquals(drive + raw"\temp", file.getAbsolutePath())
    assertEquals(drive + File.separator, file.getAbsoluteFile().getParent())
    assertEquals(
      drive + File.separator,
      new File(File.separator).getAbsolutePath()
    )
    assertEquals(
      (drive + raw"\temp").toLowerCase(),
      java.nio.file.Paths
        .get(raw"\temp")
        .toAbsolutePath()
        .toString()
        .toLowerCase()
    )
  }

  @Test def driveRelativePathResolvesAgainstUserDir(): Unit = {
    val userDir = windowsDriveUserDir()
    val drive = userDir.substring(0, 2)
    def under(dir: String, name: String) =
      if (dir.endsWith(File.separator)) dir + name
      else dir + File.separator + name
    val file = new File(drive + "temp")
    assertFalse(file.isAbsolute())
    assertEquals(under(userDir, "temp"), file.getAbsolutePath())
    assertEquals(userDir, new File(drive).getAbsolutePath())
    assertEquals(
      under(drive.toLowerCase() + userDir.substring(2), "temp"),
      new File(drive.toLowerCase() + "temp").getAbsolutePath()
    )
    assertEquals(
      under(userDir, raw"a\..\b"),
      new File(drive + raw"a\..\b").getAbsolutePath()
    )
    assertEquals(
      under(userDir, "b").toLowerCase(),
      new File(drive + raw"a\..\b").getCanonicalPath().toLowerCase()
    )
    assertEquals(
      under(userDir, "temp").toLowerCase(),
      java.nio.file.Paths
        .get(drive + "temp")
        .toAbsolutePath()
        .toString()
        .toLowerCase()
    )
  }

  @Test def driveRelativePathOnOtherDrive(): Unit = {
    windowsDriveUserDir()
    val roots = File.listRoots().map(_.getPath().toUpperCase()).toSet
    val unused = "ZYXWVUTSRQ".find(c => !roots(s"$c:" + File.separator))
    assumeTrue("no unused drive letter", unused.isDefined)
    val drive = s"${unused.get}:"
    assertEquals(drive + raw"\temp", new File(drive + "temp").getAbsolutePath())
  }
}
