package scala.scalanative
package codegen

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}

import org.junit.Assert._
import org.junit.{After, Test}

import scala.scalanative.build.{
  BuildException, Config, Logger, NativeConfig, ResourceMergeStrategy
}

import ResourceMergeStrategy._

class ResourceEmbedderTest {
  private val tmp = Files.createTempDirectory("resource-embedder-test")

  @After def cleanup(): Unit = build.IO.deleteRecursive(tmp)

  private def entry(files: (String, String)*): Path = {
    val dir = Files.createTempDirectory(tmp, "entry")
    files.foreach {
      case (name, content) =>
        build.IO.write(dir.resolve(name), content.getBytes(UTF_8))
    }
    dir
  }

  private def embed(classpath: Path*)(
      rules: (String, ResourceMergeStrategy)*
  ): Seq[(String, String)] = {
    val defns = ResourceEmbedder(
      Config.empty
        .withClassPath(classpath)
        .withLogger(Logger.nullLogger)
        .withCompilerConfig(
          NativeConfig.empty
            .withEmbedResources(true)
            .withResourceMergeStrategies(rules)
        )
    )
    def strings(name: String): Seq[String] =
      defns
        .collectFirst {
          case nir.Defn.Var(
                _,
                nir.Global.Member(_, sig),
                _,
                nir.Val.Const(nir.Val.ArrayValue(_, values))
              ) if sig == nir.Sig.Extern(name).mangled =>
            values.map {
              case nir.Val.Const(nir.Val.ArrayValue(_, bytes)) =>
                val content = bytes.map {
                  case nir.Val.Byte(b) => b
                  case other           => throw new MatchError(other)
                }
                new String(content.toArray, UTF_8)
              case other => throw new MatchError(other)
            }
        }
        .getOrElse(throw new AssertionError(s"$name not found"))
    strings("__scala_native_resources_all_path")
      .zip(strings("__scala_native_resources_all_content"))
  }

  private lazy val a = entry("x.conf" -> "a", "dir/x.conf" -> "same")
  private lazy val b = entry("x.conf" -> "b\n", "dir/x.conf" -> "same")
  private lazy val c = entry("x.conf" -> "c")

  private def topLevel(rules: (String, ResourceMergeStrategy)*) =
    embed(a, b, c)(rules: _*).collect { case ("/x.conf", v) => v }

  @Test def keepsAllByDefault(): Unit =
    assertEquals(Seq("a", "b\n", "c"), topLevel())

  @Test def repeatedClasspathEntryIsUsedOnce(): Unit =
    assertEquals(Seq("/x.conf" -> "c"), embed(c, c)())

  @Test def selectsCopy(): Unit = {
    assertEquals(Seq("a"), topLevel("**" -> first))
    assertEquals(Seq("c"), topLevel("**" -> last))
  }

  @Test def concatenatesOnSeparateLines(): Unit =
    assertEquals(Seq("a\nb\nc"), topLevel("**" -> concat))

  @Test def usesFirstMatchingRule(): Unit = {
    assertEquals(Seq("c"), topLevel("*.conf" -> last, "**" -> first))
    assertEquals(Seq("c"), topLevel("/x.conf" -> last, "**" -> first))
    assertEquals(Seq("a"), topLevel("dir/*" -> last, "**" -> first))
  }

  @Test def deduplicateRequiresSameContent(): Unit = {
    assertEquals(
      Seq("same"),
      embed(a, b)("dir/*" -> deduplicate).collect {
        case ("/dir/x.conf", v) => v
      }
    )
    val e = assertThrows(
      classOf[BuildException],
      () => { embed(a, b)("**" -> deduplicate); () }
    )
    assertTrue(e.getMessage(), e.getMessage().contains(s"/x.conf: [$a, $b]"))
    assertFalse(e.getMessage(), e.getMessage().contains("/dir/x.conf"))
  }

  @Test def strategiesByName(): Unit = {
    values.foreach(s => assertEquals(s, ResourceMergeStrategy(s.name)))
    assertThrows(
      classOf[IllegalArgumentException],
      () => { ResourceMergeStrategy("unknown"); () }
    )
  }
}
