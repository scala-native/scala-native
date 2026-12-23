package scala.scalanative.cli.utils

import java.nio.file.Paths

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.cli.ScalaNativeLd
import scala.scalanative.cli.options.LinkerOptions

class ConfigConverterTest {
  private def convert(args: String*)(classpath: String*) =
    ConfigConverter.convert(ScalaNativeLd.parse(args).get, classpath)

  private def baseName(args: String*): String =
    convert(args: _*)("A.jar").fold(throw _, _.config.compilerConfig.baseName)

  @Test def requiresClasspath(): Unit =
    assertTrue(
      convert()().left.exists(_.isInstanceOf[IllegalArgumentException])
    )

  @Test def parsesClasspath(): Unit = {
    val paths = Seq("/home/dir/file", "/home/dir/with spaces/")
    val config = convert()(paths: _*).fold(throw _, _.config)
    assertEquals(paths.map(Paths.get(_)), config.classPath)
  }

  @Test def resolvesBaseNameFromOutpath(): Unit = {
    for (path <- Seq("baz", "baz.exe", "foo/bar/baz", "foo\\bar\\baz.so"))
      assertEquals(path, "baz", baseName("--outpath", path))
    assertEquals("scala-native", baseName())
    assertTrue(convert("--outpath", "/")("A.jar").isLeft)
  }

  @Test def prefersBaseNameOverOutpath(): Unit =
    assertEquals(
      "my-app",
      baseName("--outpath", "my-bin.exe", "--base-name", "my-app")
    )

  @Test def discoversClangWhenNotGiven(): Unit = {
    val nc = convert()("A.jar").fold(throw _, _.config.compilerConfig)
    assertTrue(nc.clang.toString.nonEmpty)
    assertTrue(nc.clangPP.toString.nonEmpty)
    val explicit = convert("--clang", "/c", "--clang-pp", "/cpp")("A.jar")
      .fold(throw _, _.config.compilerConfig)
    assertEquals(Paths.get("/c"), explicit.clang)
    assertEquals(Paths.get("/cpp"), explicit.clangPP)
  }

  @Test def absoluteWorkdir(): Unit = {
    val config = convert("--workdir", "work")("A.jar").fold(throw _, _.config)
    assertEquals(Paths.get("work").toAbsolutePath, config.baseDir)
    assertEquals(
      Paths.get(".").toAbsolutePath,
      ConfigConverter
        .convert(LinkerOptions(), Seq("A.jar"))
        .fold(throw _, _.config.baseDir)
    )
  }

  @Test def syncsTargetTripleProperty(): Unit = {
    val triple = "x86_64-unknown-linux-gnu"
    assertTrue(convert("--target-triple", triple)("A.jar").isRight)
    assertEquals(triple, System.getProperty("target.triple"))
    assertTrue(convert()("A.jar").isRight)
    assertNull(System.getProperty("target.triple"))
  }
}
