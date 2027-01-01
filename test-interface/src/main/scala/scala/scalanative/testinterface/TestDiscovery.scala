package scala.scalanative.testinterface

import sbt.testing._

import java.util.regex.Pattern

import scala.scalanative.reflect.{InstantiatableClass, Reflect}

/** Finds test frameworks and test classes linked into this binary.
 *
 *  Build tools do it by analyzing the compiled classes. Here only classes with
 *  `@EnableReflectiveInstantiation` are known, others could not be created.
 */
private[testinterface] object TestDiscovery {

  final class LinkedFramework(
      val classNames: List[String],
      val framework: Framework
  ) {
    // Without colors, used by ZIO Test
    val name: String = framework.name().replaceAll("\u001b\\[[0-9;]*m", "")
    override def toString: String = s"$name (${classNames.mkString(", ")})"
  }

  /** Finds a framework by its name or class name, or by a part of the name,
   *  e.g. `weaver` for "weaver-cats-effect".
   */
  def findFramework(
      frameworks: List[LinkedFramework],
      name: String
  ): Either[String, LinkedFramework] = {
    val lowerCaseName = name.toLowerCase()
    val exact = frameworks.filter { f =>
      f.classNames.contains(name) || f.name.toLowerCase() == lowerCaseName
    }
    val found =
      if (exact.nonEmpty) exact
      else frameworks.filter(_.name.toLowerCase().contains(lowerCaseName))
    found match {
      case List(framework) => Right(framework)
      case Nil             =>
        Left(s"Unknown framework: $name, linked: ${frameworks.mkString(", ")}")
      case _ =>
        Left(s"Ambiguous framework: $name, found: ${found.mkString(", ")}")
    }
  }

  /** Linked frameworks with distinct names: a framework can have more than one
   *  class, like JUnit with an alias for the name known to sbt.
   */
  def frameworks(): List[LinkedFramework] =
    Reflect.allInstantiatableClasses
      .filter(cls => FrameworkLoader.isFramework(cls) && hasNoArgCtor(cls))
      .map { cls =>
        new LinkedFramework(
          List(cls.runtimeClass.getName()),
          cls.newInstance().asInstanceOf[Framework]
        )
      }
      .groupBy(_.name)
      .map {
        case (_, sameName) =>
          val sorted = sameName.sortBy(_.classNames.head)
          val selected = sorted
            .find(f => sorted.exists(isCustomized(_, by = f)))
            .getOrElse(sorted.head)
          new LinkedFramework(
            sorted.flatMap(_.classNames),
            selected.framework
          )
      }
      .toList
      .sortBy(_.classNames.head)

  /** Is it extended by a class defined by the user? Subclasses in the same
   *  package belong to the framework, like `utest.runner.MillFramework`.
   */
  private def isCustomized(base: LinkedFramework, by: LinkedFramework) = {
    def packageOf(f: LinkedFramework) =
      f.classNames.head.split('.').init.toList
    base.framework.getClass().isAssignableFrom(by.framework.getClass()) &&
      packageOf(base) != packageOf(by)
  }

  /** Test classes of the framework, sorted by name.
   *
   *  @param requested
   *    names of the classes selected without a wildcard
   */
  def testClasses(
      framework: Framework,
      requested: Set[String] = Set.empty
  ): List[TaskDef] =
    framework
      .fingerprints()
      .toList
      .flatMap { fingerprint =>
        classNames(fingerprint).map { name =>
          new TaskDef(
            name,
            fingerprint,
            requested.contains(name),
            Array(new SuiteSelector)
          )
        }
      }
      .sortBy(_.fullyQualifiedName())

  private def classNames(fingerprint: Fingerprint): List[String] =
    fingerprint match {
      case f: SubclassFingerprint if f.isModule() =>
        subclassNames(Reflect.allLoadableModuleClasses.map(_.runtimeClass), f)
          .map(_.stripSuffix("$"))
      case f: SubclassFingerprint =>
        val classes = Reflect.allInstantiatableClasses
          .filter(cls => !f.requireNoArgConstructor() || hasNoArgCtor(cls))
        subclassNames(classes.map(_.runtimeClass), f)
          .filterNot(ScalaTestStyle.matcher(_).matches())
      case f: AnnotatedFingerprint if f.annotationName() == JUnitTest =>
        Reflect.allLoadableModuleClasses
          .map(_.runtimeClass.getName())
          .filter(_.endsWith(BootstrapperSuffix))
          .map(_.stripSuffix(BootstrapperSuffix))
      // Annotations do not exist at run time
      case _ => Nil
    }

  private final val JUnitTest = "org.junit.Test"
  // Same as in ScalaNativeJUnitBootstrappers and JUnitTask.loadBootstrapper
  private final val BootstrapperSuffix = "$scalanative$junit$bootstrapper$"

  // Base classes like org.scalatest.funsuite.AnyFunSuite are not abstract
  private val ScalaTestStyle =
    Pattern.compile("org\\.scalatest\\.\\w+\\.Any\\w+")

  private def hasNoArgCtor(cls: InstantiatableClass): Boolean =
    cls.getConstructor().isDefined

  private def subclassNames(
      classes: List[Class[_]],
      fingerprint: SubclassFingerprint
  ): List[String] =
    classes
      .filter(isSubclass(_, fingerprint.superclassName()))
      .map(_.getName())

  private def isSubclass(cls: Class[_], parent: String): Boolean =
    cls != null && {
      cls.getName() == parent ||
      isSubclass(cls.getSuperclass(), parent) ||
      cls.getInterfaces().exists(isSubclass(_, parent))
    }
}
