package scala.scalanative
package linker

import java.nio.channels.Channels
import java.nio.file.{Files, Path, Paths}

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.build.ScalaNative
import scala.scalanative.io.VirtualDirectory
import scala.scalanative.nir.serialization.{
  deserializeBinary, groupByFile, serializeBinary
}
import scala.scalanative.util.Scope

/** Classes of closures which can't use `nir.Op.Lambda` are stored in the NIR
 *  file of their enclosing class, older compilers used separate files.
 */
class AnonymousClassesTest extends LinkerSpec {
  private implicit val pos: nir.SourcePosition =
    nir.SourcePosition.NoPosition

  private val owner = nir.Global.Top("pkg.Foo$")
  private val first = nir.Global.Top("pkg.Foo$$$Lambda$1")
  private val second = nir.Global.Top("pkg.Foo$$$Lambda$12")

  /** A class with a single field, telling apart its versions */
  private def classOf(name: nir.Global.Top, field: String): Seq[nir.Defn] =
    Seq(
      nir.Defn.Class(nir.Attrs.None, name, Some(nir.Rt.Object.name), Nil),
      nir.Defn.Var(
        nir.Attrs.None,
        name.member(nir.Sig.Field(field)),
        nir.Type.Int,
        nir.Val.Int(0)
      )
    )

  private def write(file: Path, defns: Seq[nir.Defn]): Unit = {
    val channel = Channels.newChannel(Files.newOutputStream(file))
    try serializeBinary(defns, channel)
    finally channel.close()
  }

  private def withClassPath(files: (nir.Global.Top, Seq[nir.Defn])*)(
      check: ClassPath => Unit
  ): Unit = {
    val dir = Files.createTempDirectory("anonymous-classes")
    try {
      val pkg = Files.createDirectory(dir.resolve("pkg"))
      files.foreach {
        case (name, defns) =>
          write(pkg.resolve(name.id.stripPrefix("pkg.") + ".nir"), defns)
      }
      check(ClassPath(VirtualDirectory.local(dir)))
    } finally build.IO.deleteRecursive(dir)
  }

  private def assertLoads(
      classpath: ClassPath,
      expected: (nir.Global.Top, Seq[nir.Defn])
  ): Unit = {
    val (name, defns) = expected
    assertEquals(
      Some(defns.map(_.name)),
      classpath.load(name).map(_.map(_.name))
    )
  }

  @Test def groupsByFile(): Unit = {
    val foo = classOf(owner, "foo")
    val lambda = classOf(first, "lambda")
    assertEquals(
      Map(owner -> (foo ++ lambda)),
      groupByFile(foo ++ lambda)
    )
    // A class of the user, the enclosing class might be in another source
    assertEquals(Map(first -> lambda), groupByFile(lambda))
  }

  @Test def enclosingClass(): Unit = {
    def check(name: String, expected: Option[String]) = assertEquals(
      expected.map(nir.Global.Top(_)),
      nir.LambdaDescriptor.enclosingClass(nir.Global.Top(name))
    )
    check("pkg.Foo$$Lambda$1", Some("pkg.Foo"))
    check("pkg.Foo$$$Lambda$12", Some("pkg.Foo$"))
    check("pkg.Foo", None)
    check("pkg.Foo$$Lambda$", None)
    check("$$Lambda$1", None)
    // Synthesized by the linker
    check("pkg.Foo$$Lambda$$1", None)
    check("scala.Function1$$Lambda$OO1a2b3c4d", None)
  }

  @Test def loadsClassesOfOneFileSeparately(): Unit = {
    val foo = owner -> classOf(owner, "foo")
    val lambda1 = first -> classOf(first, "a")
    val lambda2 = second -> classOf(second, "b")
    val file = owner -> (lambda1._2 ++ foo._2 ++ lambda2._2)
    val missing = nir.Global.Top("pkg.Foo$$$Lambda$2")
    val classes = Seq(foo, lambda1, lambda2)
    // The first one to be loaded reads the file
    classes.permutations.foreach { classes =>
      withClassPath(file) { classpath =>
        assertEquals(None, classpath.load(missing))
        classes.foreach(assertLoads(classpath, _))
      }
      withClassPath(file)(cp => classes.foreach(assertLoads(cp, _)))
    }
  }

  @Test def loadsSeparateFiles(): Unit = {
    val classes = Seq(
      owner -> classOf(owner, "foo"),
      first -> classOf(first, "a"),
      second -> classOf(second, "b")
    )
    withClassPath(classes: _*)(cp => classes.foreach(assertLoads(cp, _)))
    // Without the enclosing class
    withClassPath(classes.tail: _*)(cp =>
      classes.tail.foreach(assertLoads(cp, _))
    )
  }

  @Test def ignoresStaleSeparateFiles(): Unit = {
    val foo = owner -> classOf(owner, "foo")
    val lambda = first -> classOf(first, "current")
    withClassPath(
      owner -> (foo._2 ++ lambda._2),
      first -> classOf(first, "stale")
    ) { classpath =>
      assertLoads(classpath, lambda)
      assertLoads(classpath, foo)
    }
  }

  private val sources = Map(
    "Test.scala" ->
      """
        |import scala.scalanative.unsafe._
        |class Name(val value: String) extends AnyVal
        |trait Getter[T] { def get(): T }
        |trait NameGetter { def get(): Name }
        |trait NameSource extends NameGetter with Getter[Name]
        |object Test {
        |  @noinline def nameOf(source: NameSource): String =
        |    source.get().value + (source: Getter[Name]).get().value
        |  def main(args: Array[String]): Unit = {
        |    val callback: CFuncPtr1[CInt, CInt] = (x: CInt) => x + 1
        |    println(callback(1))
        |    println(nameOf(() => new Name("name")))
        |  }
        |}
        |""".stripMargin
  )

  private def anonymousClasses(defns: Seq[nir.Defn]): Set[nir.Global.Top] =
    defns
      .map(_.name.top)
      .filter(nir.LambdaDescriptor.enclosingClass(_).isDefined)
      .toSet

  @Test def linksBothLayouts(): Unit = link("Test", sources) {
    case (config, result) =>
      val outDir = config.baseDir
      def linkedClasses(analysis: ReachabilityAnalysis) = analysis match {
        case result: ReachabilityAnalysis.Result =>
          anonymousClasses(result.defns).filter(_.id.startsWith("Test$"))
        case _ => throw new AssertionError("Expected code to link")
      }

      val defns = deserializeBinary(
        VirtualDirectory.local(outDir),
        Paths.get("Test$.nir")
      )
      val classes = anonymousClasses(defns)
      assertEquals(classes.toString, 2, classes.size)
      classes.foreach { cls =>
        assertFalse(Files.exists(outDir.resolve(cls.id + ".nir")))
      }
      assertEquals(classes, linkedClasses(result))

      // The way older compilers stored them
      defns.groupBy(_.name.top).foreach {
        case (cls, defns) => write(outDir.resolve(cls.id + ".nir"), defns)
      }
      Scope { implicit in =>
        val relinked = Link(config, ScalaNative.entries(config))
        assertEquals(classes, linkedClasses(relinked))
      }
  }
}
