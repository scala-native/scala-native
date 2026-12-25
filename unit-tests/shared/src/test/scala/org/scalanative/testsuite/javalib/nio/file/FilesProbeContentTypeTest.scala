package org.scalanative.testsuite.javalib.nio.file

import java.net.URLConnection
import java.nio.file.{Files, Paths}
import java.util.HashMap

import org.junit.Assert._
import org.junit.Assume.{assumeFalse, assumeTrue}
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform.isWindows

class FilesProbeContentTypeTest {
  private def probe(name: String): String =
    Files.probeContentType(Paths.get(name))

  @Test def commonExtensions(): Unit = {
    assertEquals("text/plain", probe("missing.txt"))
    assertEquals("text/html", probe("missing.html"))
    assertEquals("text/html", probe("missing.htm"))
    assertEquals("image/png", probe("missing.png"))
    assertEquals("image/gif", probe("missing.gif"))
    assertEquals("image/jpeg", probe("missing.jpg"))
  }

  @Test def usesTheExtensionOfTheFileName(): Unit = {
    assertEquals("text/plain", probe(".txt"))
    assertEquals("text/plain", probe("a.b.txt"))
    assertEquals("text/plain", probe("dir.png/a.txt"))
    assertNull(probe("dir.txt/file"))
  }

  @Test def ignoresCase(): Unit = {
    assertEquals("text/plain", probe("missing.TXT"))
    assertEquals("image/png", probe("missing.PnG"))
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
    assumeFalse("No mime.types file", types.isEmpty())
    types.forEach { (ext, tpe) =>
      assertEquals(ext, tpe.toLowerCase(), probe("missing." + ext))
    }
  }

  @Test def windowsRegistry(): Unit = {
    assumeTrue(isWindows)
    // The file name map has application/zip
    assertEquals("application/x-zip-compressed", probe("missing.zip"))
    assertEquals("application/x-zip-compressed", probe("missing.ZIP"))
  }
}
