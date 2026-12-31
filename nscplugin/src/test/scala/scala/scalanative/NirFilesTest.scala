package scala.scalanative

import java.nio.file.Files

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.linker.{compileAndLoad, lambdaOps}

/** Build tools find NIR files by the names of JVM classes */
class NirFilesTest {
  private val source =
    """
      |import scala.scalanative.unsafe._
      |import scala.scalanative.reflect.annotation.EnableReflectiveInstantiation
      |
      |class Meters(val value: Int) extends AnyVal
      |trait Measure[T] { def apply(value: T): T }
      |
      |@EnableReflectiveInstantiation
      |class Service(val name: String, val id: Int) {
      |  def this(id: Int) = this("", id)
      |  def this() = this(0)
      |}
      |@EnableReflectiveInstantiation
      |object Registry {
      |  @EnableReflectiveInstantiation class Nested
      |  val callback: CFuncPtr1[CInt, CInt] = (x: CInt) => x + 1
      |}
      |@EnableReflectiveInstantiation
      |class Outer(n: Int) {
      |  @EnableReflectiveInstantiation object Inner
      |  @EnableReflectiveInstantiation class InnerClass
      |  val measure: Measure[Meters] = x => new Meters(x.value + n)
      |  val function: Int => Int = x => x + n
      |}
      |@EnableReflectiveInstantiation abstract class Abstract
      |@EnableReflectiveInstantiation trait Interface
      |""".stripMargin

  @Test def nirFilesHaveJvmClasses(): Unit = NIRCompiler { compiler =>
    val (nirFiles, others) = compiler
      .compile(source)
      .filter(Files.isRegularFile(_))
      .map(_.getFileName.toString)
      .partition(_.endsWith(".nir"))
    val classes =
      others.filter(_.endsWith(".class")).map(_.stripSuffix(".class")).toSet
    assertTrue(nirFiles.nonEmpty)
    // Scala 3 emits some companions only as NIR, found by the class name too
    val notFound = nirFiles
      .map(_.stripSuffix(".nir"))
      .filterNot(name => classes(name) || classes(name.stripSuffix("$")))
    assertEquals(Nil, notFound.toList)
  }

  @Test def reflectiveInstantiationUsesLambdas(): Unit =
    compileAndLoad("Test.scala" -> source) { defns =>
      // Functions registered in the static initializer of each class
      val registered = defns.collect {
        case defn: nir.Defn.Define if defn.name.sig.isClinit =>
          defn.name.top.id -> lambdaOps(Seq(defn)).map(_.desc.traits.head.id)
      }.toMap
      val loader = Seq("scala.Function0")
      def constructors(n: Int) = Seq.fill(n)("scala.Function1")
      assertEquals(
        Map(
          "Service" -> constructors(3),
          "Registry$" -> loader,
          "Registry$Nested" -> constructors(1),
          "Outer" -> constructors(1),
          "Outer$InnerClass" -> constructors(1)
        ),
        registered.filterNot { case (name, _) => name == "Outer$Inner$" }
      )
      val duplicates =
        defns.groupBy(_.name).collect { case (name, ds) if ds.size > 1 => name }
      assertEquals(Nil, duplicates.toList)
    }
}
