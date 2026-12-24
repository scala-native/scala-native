package org.scalanative.testsuite.javalib.nio.file

import java.io.IOException
import java.nio.file.spi.FileTypeDetector
import java.nio.file.{Files, Path, Paths}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

/** Enabled in `META-INF/services` and in the `nativeConfig` of the tests. */
class TestFileTypeDetector extends FileTypeDetector {
  override def probeContentType(path: Path): String = {
    val name = path.toString()
    if (name.endsWith(".sn-detector")) "x-test/detector"
    else if (name.endsWith("sn-override.txt")) "x-test/override"
    else if (name.endsWith(".sn-failure")) throw new IOException("detector")
    else null
  }
}

/** Native only: the JDK looks for detectors in the system class loader, where
 *  sbt does not load the tests.
 */
class FileTypeDetectorTest {
  private def probe(name: String): String =
    Files.probeContentType(Paths.get(name))

  @Test def installedDetectorsComeFirst(): Unit = {
    assertEquals("x-test/detector", probe("missing.sn-detector"))
    assertEquals("x-test/override", probe("sn-override.txt"))
    assertEquals("text/plain", probe("missing.txt"))
    val e = assertThrows(classOf[IOException], probe("missing.sn-failure"))
    assertEquals("detector", e.getMessage())
  }
}
