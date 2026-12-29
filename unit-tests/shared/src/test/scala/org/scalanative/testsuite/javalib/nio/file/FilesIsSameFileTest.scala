package org.scalanative.testsuite.javalib.nio.file

import java.nio.file._

import org.junit.Assert._
import org.junit.Assume.assumeTrue
import org.junit.Test

import org.scalanative.testsuite.javalib.io.IoTestHelpers
import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform

class FilesIsSameFileTest {

  private def withFile(f: (Path, Path) => Unit): Unit =
    IoTestHelpers.withTemporaryDirectory { tmp =>
      val dir = tmp.toPath()
      f(dir, Files.write(dir.resolve("file"), Array[Byte](1)))
    }

  private def assertSame(a: Path, b: Path): Unit = {
    assertTrue(s"$a, $b", Files.isSameFile(a, b))
    assertTrue(s"$b, $a", Files.isSameFile(b, a))
  }

  private def assertDifferent(a: Path, b: Path): Unit = {
    assertFalse(s"$a, $b", Files.isSameFile(a, b))
    assertFalse(s"$b, $a", Files.isSameFile(b, a))
  }

  // Older JDKs throw NoSuchFileException
  private val missingFileIsDifferent =
    !Platform.executingInJVMOnLowerThanJDK(27)

  @Test def hardLink(): Unit = withFile { (dir, file) =>
    val link = Files.createLink(dir.resolve("link"), file)
    assertSame(file, link)
  }

  @Test def otherNames(): Unit = withFile { (dir, file) =>
    val sub = Files.createDirectory(dir.resolve("sub"))
    assertSame(file, sub.resolve("..").resolve("file"))
    assertSame(dir, sub.resolve(".."))
    if (Platform.isWindows) assertSame(file, dir.resolve("FILE"))
  }

  @Test def differentFiles(): Unit = withFile { (dir, file) =>
    val sameContent = Files.write(dir.resolve("other"), Array[Byte](1))
    assertDifferent(file, sameContent)
    assertDifferent(file, dir)
  }

  @Test def missingFiles(): Unit = withFile { (dir, file) =>
    val missing = dir.resolve("missing")
    assertSame(missing, dir.resolve("missing"))

    def assertMissing(a: Path, b: Path): Unit =
      if (missingFileIsDifferent) assertDifferent(a, b)
      else
        assertEquals(
          missing.toString(),
          assertThrows(classOf[NoSuchFileException], Files.isSameFile(a, b))
            .getFile()
        )
    assertMissing(missing, file)
    assertMissing(file, missing)
    assertMissing(missing, dir.resolve("missing2"))
    assertMissing(missing, dir.resolve(".").resolve("missing"))
    if (missingFileIsDifferent) assertDifferent(file, file.resolve("child"))
  }

  @Test def otherProvider(): Unit = withFile { (dir, file) =>
    val fs = ZipTestArchive.create(dir.resolve("test.zip"))
    try {
      val entry = Files.write(fs.getPath("/file"), Array[Byte](1))
      assertDifferent(file, entry)
      assertFalse(Files.isSameFile(dir.resolve("missing"), entry))
    } finally fs.close()
  }

  @Test def symbolicLink(): Unit = {
    assumeTrue(
      "Symbolic link creation requires admin privileges or Developer Mode",
      Platform.canCreateSymbolicLinks
    )
    withFile { (dir, file) =>
      val link = Files.createSymbolicLink(dir.resolve("link"), file)
      assertSame(file, link)
      val dangling =
        Files.createSymbolicLink(dir.resolve("dangling"), dir.resolve("gone"))
      if (missingFileIsDifferent) assertDifferent(dangling, file)
      else
        assertThrows(
          classOf[NoSuchFileException],
          Files.isSameFile(dangling, file)
        )

      Files.copy(link, file, StandardCopyOption.REPLACE_EXISTING)
      assertArrayEquals(Array[Byte](1), Files.readAllBytes(file))
    }
  }

  @Test def junction(): Unit = {
    assumeTrue("Junctions exist only on Windows", Platform.isWindows)
    withFile { (dir, _) =>
      val target = Files.createDirectory(dir.resolve("target"))
      val file = Files.write(target.resolve("file"), Array[Byte](1))
      val link = dir.resolve("junction")
      IoTestHelpers.createJunction(link, target)
      try {
        assertSame(link, target)
        assertSame(link.resolve("file"), file)
      } finally Files.delete(link)

      IoTestHelpers.createJunction(link, dir.resolve("missing"))
      try
        assertThrows(
          classOf[NoSuchFileException],
          Files.isSameFile(link, target)
        )
      finally Files.delete(link)
    }
  }
}
