package org.scalanative.testsuite.javalib.io

import java.io._
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file._

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform.isWindows

class FileLongPathTest {

  private def path(parts: String*): String = parts.mkString(File.separator)

  // the temp dir can sit behind a symlink, e.g. /var -> /private/var on macOS
  private def inCanonicalTempDir(f: File => Unit): Unit =
    IoTestHelpers.withTemporaryDirectory(dir => f(dir.getCanonicalFile()))

  private def longDirectory(base: File): File = {
    val segments = (0 until 7).map(i => s"segment-$i-" + "x" * 40)
    val dir = new File(base, path(segments: _*))
    assertTrue(dir.getAbsolutePath(), dir.getAbsolutePath().length > 300)
    dir
  }

  @Test def fileOperationsOnLongPath(): Unit = inCanonicalTempDir { base =>
    val dir = longDirectory(base)
    assertTrue("mkdirs", dir.mkdirs())
    assertTrue("isDirectory", dir.isDirectory())

    val file = new File(dir, "data.txt")
    val out = new FileOutputStream(file)
    try out.write("hello".getBytes(UTF_8))
    finally out.close()
    assertTrue("exists", file.exists())
    assertEquals(5L, file.length())

    val appender = new FileOutputStream(file, true)
    try appender.write("!".getBytes(UTF_8))
    finally appender.close()

    val in = new FileInputStream(file)
    val read =
      try {
        val buf = new Array[Byte](16)
        new String(buf, 0, in.read(buf), UTF_8)
      } finally in.close()
    assertEquals("hello!", read)

    val raf = new RandomAccessFile(file, "rw")
    try {
      raf.seek(0)
      raf.write('H'.toInt)
    } finally raf.close()
    assertEquals(
      "Hello!",
      new String(Files.readAllBytes(file.toPath()), UTF_8)
    )

    val channelFile = new File(dir, "channel.bin").toPath()
    val channel = FileChannel.open(
      channelFile,
      StandardOpenOption.CREATE_NEW,
      StandardOpenOption.WRITE
    )
    try channel.write(ByteBuffer.wrap(Array[Byte](1, 2, 3)))
    finally channel.close()
    assertEquals(3L, Files.size(channelFile))

    val link = new File(dir, "hard-link.txt").toPath()
    Files.createLink(link, file.toPath())
    assertEquals("Hello!", new String(Files.readAllBytes(link), UTF_8))
    assertNotNull(Files.getOwner(link))

    val renamed = new File(dir, "renamed.txt")
    assertTrue("renameTo", file.renameTo(renamed))
    assertFalse(file.exists())
    assertTrue(renamed.exists())

    val moved = new File(dir, "moved.txt").toPath()
    Files.move(renamed.toPath(), moved)
    assertTrue(Files.exists(moved))

    assertEquals(
      Set("channel.bin", "hard-link.txt", "moved.txt"),
      dir.list().toSet
    )

    val canonicalDir = dir.getCanonicalPath()
    assertEquals(
      new File(
        base.getCanonicalPath(),
        base.toPath().relativize(dir.toPath()).toString
      ).getPath(),
      canonicalDir
    )
    assertEquals(
      path(canonicalDir, "moved.txt"),
      new File(dir, path(".", "moved.txt")).getCanonicalPath()
    )
    assertEquals(
      path(canonicalDir, "missing"),
      new File(dir, path("nope", "..", "missing"))
        .getCanonicalPath()
    )

    assertTrue("delete", moved.toFile().delete())
  }

  @Test def pathsTooLongForTheSystem(): Unit = inCanonicalTempDir { base =>
    val file = new File(base, "x" * 40000)
    assertFalse(file.renameTo(new File(base, "y")))
    assertFalse(new File(base, "missing").renameTo(file))
    assertThrows(
      classOf[FileNotFoundException],
      new FileOutputStream(file).close()
    )
    assertThrows(
      classOf[FileNotFoundException],
      new FileInputStream(file).close()
    )
    for (mode <- Seq("r", "rw"))
      assertThrows(
        classOf[FileNotFoundException],
        new RandomAccessFile(file, mode).close()
      )
  }

  @Test def renameToNonAsciiNames(): Unit = inCanonicalTempDir { base =>
    val source = new File(base, "zażółć gęślą jaźń.txt")
    val target = new File(base, "日本語ファイル.txt")
    assertTrue(source.createNewFile())
    assertTrue("renameTo", source.renameTo(target))
    assertFalse(source.exists())
    assertTrue(target.exists())
    assertEquals(Set(target.getName()), base.list().toSet)

    val other = new File(base, "other.txt")
    assertTrue(other.createNewFile())
    // POSIX rename replaces an existing target, MoveFileExW does not
    assertEquals("existing target", !isWindows, other.renameTo(target))
    if (!isWindows) assertTrue(new File(base, "other.txt").createNewFile())
    assertFalse("missing source", source.renameTo(new File(base, "x.txt")))
    assertFalse(
      "missing target directory",
      other.renameTo(new File(new File(base, "missing"), "x.txt"))
    )
  }

  @Test def canonicalPathOfNonAsciiNames(): Unit = inCanonicalTempDir { base =>
    val canonicalBase = base.getCanonicalPath()
    val dir = new File(base, "źdźbło-漢字")
    assertTrue(dir.mkdir())
    assertEquals(
      path(canonicalBase, dir.getName()),
      dir.getCanonicalPath()
    )
    assertEquals(
      path(canonicalBase, dir.getName(), "b"),
      new File(dir, path("a", "..", "b"))
        .getCanonicalPath()
    )
  }

  @Test def canonicalPathUsesActualCaseOnWindows(): Unit = {
    assumeTrue("Windows only", isWindows)
    inCanonicalTempDir { base =>
      val canonicalBase = base.getCanonicalPath()
      assertTrue(new File(base, "Żółw").mkdir())
      assertEquals(
        canonicalBase + raw"\Żółw\x\y.txt",
        new File(base, raw"żÓŁW\missing\..\x\y.txt").getCanonicalPath()
      )
      assertEquals(
        canonicalBase + raw"\Żółw",
        new File(base, "ŻÓŁW\\").getCanonicalPath()
      )
    }
  }

  @Test def canonicalPathOfDriveRoot(): Unit = {
    assumeTrue("Windows only", isWindows)
    val drive = System.getProperty("user.dir").take(2)
    assumeTrue(drive.endsWith(":"))
    assertEquals(drive + "\\", new File(drive + "\\").getCanonicalPath())
    assertEquals(
      drive + raw"\foo",
      new File(drive + raw"\..\..\foo").getCanonicalPath()
    )
  }

  @Test def canonicalPathOfUncPath(): Unit = {
    assumeTrue("Windows only", isWindows)
    val drive = System.getenv("SystemDrive")
    assumeTrue(drive != null && drive.length == 2)
    val share = "\\\\localhost\\" + drive.take(1) + "$"
    assumeTrue(
      "admin share available",
      new File(share + raw"\Windows").exists()
    )
    assertEquals(share, new File(share).getCanonicalPath())
    assertEquals(
      share + raw"\Windows\b",
      new File(share + raw"\windows\missing\..\b").getCanonicalPath()
    )
  }
}
