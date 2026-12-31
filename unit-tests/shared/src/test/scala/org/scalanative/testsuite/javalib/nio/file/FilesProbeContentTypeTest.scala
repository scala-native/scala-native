package org.scalanative.testsuite.javalib.nio.file

import java.net.URLConnection
import java.nio.file.{Files, Paths}
import java.util.HashMap

import org.junit.Assert._
import org.junit.Assume.{assumeFalse, assumeTrue}
import org.junit.Test

import org.scalanative.testsuite.javalib.lang.ProcessUtils.{
  assertProcessExitOrTimeout, readInputStream
}
import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform.isWindows

class FilesProbeContentTypeTest {
  private def probe(name: String): String =
    Files.probeContentType(Paths.get(name))

  /** Content types by extension in the mime.types files of this machine. */
  private lazy val mimeTypes: HashMap[String, String] = {
    val types = new HashMap[String, String]()
    Seq(
      Paths.get(System.getProperty("user.home"), ".mime.types"),
      Paths.get("/etc/mime.types")
    ).filter(Files.isReadable(_)).foreach { file =>
      Files.readAllLines(file).forEach { line =>
        val fields = line.takeWhile(_ != '#').trim().split("\\s+")
        if (fields(0).contains("/"))
          fields.drop(1).foreach(types.putIfAbsent(_, fields(0)))
      }
    }
    types
  }

  private def registryType(ext: String): Option[String] = {
    val process =
      new ProcessBuilder("reg", "query", s"HKCR\\.$ext", "/v", "Content Type")
        .redirectErrorStream(true)
        .start()
    val output = readInputStream(process.getInputStream())
    assertProcessExitOrTimeout(process)
    output.split("REG_SZ").lift(1).map(_.trim())
  }

  /** The type configured on this machine, which may differ from the usual. */
  private def configuredType(ext: String): Option[String] =
    (if (isWindows) registryType(ext) else Option(mimeTypes.get(ext)))
      .map(_.takeWhile(_ != ';').trim().toLowerCase())

  private def assertType(ext: String, usual: String, name: String): Unit =
    assertEquals(name, configuredType(ext).getOrElse(usual), probe(name))

  @Test def commonExtensions(): Unit =
    Seq(
      "txt" -> "text/plain",
      "html" -> "text/html",
      "htm" -> "text/html",
      "png" -> "image/png",
      "gif" -> "image/gif",
      "jpg" -> "image/jpeg"
    ).foreach { case (ext, usual) => assertType(ext, usual, "missing." + ext) }

  @Test def usesTheExtensionOfTheFileName(): Unit = {
    Seq(".txt", "a.b.txt", "dir.png/a.txt")
      .foreach(assertType("txt", "text/plain", _))
    assertNull(probe("dir.txt/file"))
  }

  @Test def ignoresCase(): Unit = {
    assertType("TXT", "text/plain", "missing.TXT")
    assertType("PnG", "image/png", "missing.PnG")
  }

  @Test def unknownType(): Unit = {
    assertNull(probe("missing.sn-unknown"))
    assertNull(probe("missing"))
    assertNull(probe("missing."))
    assertNull(probe(".hidden"))
  }

  @Test def pathWithoutFileName(): Unit = {
    assertNull(Files.probeContentType(Paths.get("").toAbsolutePath().getRoot()))
    assertNull(probe(""))
  }

  @Test def nullPath(): Unit =
    assertThrows(
      classOf[NullPointerException],
      Files.probeContentType(null)
    )

  private def withFileNameMap(tpe: String)(body: => Unit): Unit = {
    val default = URLConnection.getFileNameMap()
    // Delegates to the default map: other test classes run concurrently on the JVM
    URLConnection.setFileNameMap { name =>
      if (name == "missing.sn-map") tpe
      else default.getContentTypeFor(name)
    }
    try body
    finally URLConnection.setFileNameMap(default)
  }

  @Test def fallsBackToFileNameMap(): Unit =
    withFileNameMap("x-test/map") {
      assertEquals("x-test/map", probe("dir/missing.sn-map"))
    }

  @Test def normalizesTheType(): Unit = {
    Seq("X-Test/Map", "x-test/map; Charset=UTF-8", "x-test/map ").foreach {
      tpe =>
        withFileNameMap(tpe)(
          assertEquals(tpe, "x-test/map", probe("missing.sn-map"))
        )
    }
    Seq("", "map", "x-test/", "/map", "x test/map", "x/y/z").foreach { tpe =>
      withFileNameMap(tpe)(assertNull(tpe, probe("missing.sn-map")))
    }
  }

  @Test def acceptsOnlyTokens(): Unit = {
    val special = "x!#$%&'*+-.^_`{|}~/y!#$%&'*+-.^_`{|}~"
    withFileNameMap(special)(assertEquals(special, probe("missing.sn-map")))
    ("()<>@,:\\\"[]?=".toSeq ++ Seq('\u0001', '\u007f', '\u00e9'))
      .flatMap(c => Seq(s"x${c}y/map", s"x-test/x${c}y"))
      .foreach { tpe =>
        withFileNameMap(tpe)(assertNull(tpe, probe("missing.sn-map")))
      }
  }

  @Test def mimeTypesFiles(): Unit = {
    assumeFalse(isWindows)
    assumeFalse("No mime.types file", mimeTypes.isEmpty())
    mimeTypes.keySet().forEach { ext =>
      assertEquals(ext, configuredType(ext).get, probe("missing." + ext))
    }
  }

  @Test def windowsRegistry(): Unit = {
    assumeTrue(isWindows)
    // Usually application/x-zip-compressed; the file name map has application/zip
    val tpe = configuredType("zip")
    assumeTrue("No content type for .zip", tpe.isDefined)
    assertEquals(tpe.get, probe("missing.zip"))
    assertEquals(tpe.get, probe("missing.ZIP"))
  }
}
