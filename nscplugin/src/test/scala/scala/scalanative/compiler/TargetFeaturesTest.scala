package scala.scalanative
package compiler

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.buildinfo.ScalaNativeBuildInfo.scalaVersion
import scala.scalanative.linker._
import scala.scalanative.nir.TargetFeature

class TargetFeaturesTest {
  private def source(code: String): (String, String) =
    "Test.scala" ->
      s"""|import scala.scalanative.annotation._
          |import scala.scalanative.annotation.TargetFeature._
          |import scala.scalanative.meta.CpuFeatures
          |import scala.scalanative.unsafe._
          |$code""".stripMargin

  private def assertRejected(expected: String)(code: String): Unit =
    assertCompileError(source(code.stripMargin)._2, expected)

  /** Features of a method with the annotation in an object. */
  private def assertFeatures(expected: String*)(annotation: String): Unit =
    compileAndLoad(
      source(
        s"""|object Constants { final val Own = "aarch64.sha2" }
            |object Test { $annotation def test(): Unit = () }""".stripMargin
      )
    ) { defns =>
      assertEquals(
        annotation,
        expected.toList,
        findMethod(defns, "test").attrs.targetFeatures.toList
      )
    }

  @Test def acceptedArguments(): Unit = {
    assertFeatures()("")
    assertFeatures("aarch64.sha2")("@targetFeatures(AArch64.sha2)")
    assertFeatures("x86.sse4.1", "x86.aes")(
      "@targetFeatures(X86.sse41, X86.aes)"
    )
    assertFeatures("aarch64.aes")("""@targetFeatures("aarch64.aes")""")
    assertFeatures("aarch64.sha2")("@targetFeatures(Constants.Own)")
    assertFeatures("x86.avx512f")("""@targetFeatures("x86." + "avx512f")""")
    assertFeatures("sse4.1", "x86.sha")(
      """@targetFeatures("sse4.1", X86.sha)"""
    )
    assertFeatures("aarch64.aes")("@targetFeatures(AArch64.aes, AArch64.aes)")
    assertFeatures("x86.sha")("@inline @targetFeatures(X86.sha)")
  }

  @Test def rejectedArguments(): Unit = {
    def rejected(expected: String)(
        args: String,
        member: String = ""
    ): Unit = assertRejected(expected) {
      s"object Test { $member; @targetFeatures($args) def f(): Unit = () }"
    }
    val NotConstant = "Target features have to be string constants"
    rejected(NotConstant)("name", """def name = "aes"""")
    rejected(NotConstant)("name", """val name = "aes"""")
    rejected(NotConstant)("X86.aes, name", """val name: String = "aes"""")
    // Scala 2 already rejects a sequence as an argument of an annotation
    val NotSequence =
      if (scalaVersion.startsWith("3.")) NotConstant
      else "annotations are only allowed in arguments to *-parameters"
    rejected(NotSequence)("names: _*", """val names = Seq("aes")""")
    rejected("needs at least one feature")("")
    rejected("Target feature can only be enabled, not disabled: -aes")(
      """"-aes""""
    )
    Seq("+aes", "aes,sha2", "aes, sha2", "", " aes", "x86.", "x86 .aes")
      .foreach { name =>
        rejected(s"Invalid name of a target feature: '$name'")(s""""$name"""")
      }
  }

  @Test def rejectedMethods(): Unit = {
    assertRejected("can only be used on methods with a body") {
      "trait Test { @targetFeatures(X86.aes) def f(): Unit }"
    }
    assertRejected("can only be used on methods with a body") {
      "@extern object Test { @targetFeatures(X86.aes) def f(): Unit = extern }"
    }
    assertRejected("cannot be used with `@alwaysinline`") {
      "object Test { @alwaysinline @targetFeatures(X86.aes) def f(): Unit = () }"
    }
    if (scalaVersion.startsWith("3.")) {
      assertRejected("cannot be used on `inline` methods") {
        "object Test { @targetFeatures(X86.aes) inline def f(): Unit = () }"
      }
    }
  }

  @Test def bridgesHaveNoTargetFeatures(): Unit = compileAndLoad(
    source(
      """|trait Op[T] { def apply(v: T): T }
         |object Test extends Op[String] {
         |  @targetFeatures(X86.aes) def apply(v: String): String = v
         |}""".stripMargin
    )
  ) { defns =>
    val features = defns.collect {
      case defn @ nir.Defn.Define(
            _,
            nir.Global.Member(nir.Global.Top("Test$"), sig),
            _,
            _,
            _
          ) if methodName(sig).contains("apply") =>
        defn.attrs.targetFeatures.toList
    }
    assertEquals(Set(List("x86.aes"), Nil), features.toSet)
  }

  /** Names of constants in the library and their values */
  private def constantsOf(module: AnyRef): Seq[(String, String)] =
    module
      .getClass()
      .getDeclaredMethods()
      .toSeq
      .filter { method =>
        method.getReturnType() == classOf[String] &&
        method.getParameterCount() == 0
      }
      .map(method => method.getName() -> method.invoke(module).toString)
      .distinct
      .sorted

  @Test def constantsCanBeChecked(): Unit = Seq(
    TargetFeature.X86 -> constantsOf(annotation.TargetFeature.X86),
    TargetFeature.AArch64 -> constantsOf(annotation.TargetFeature.AArch64),
    TargetFeature.RiscV -> constantsOf(annotation.TargetFeature.RiscV)
  ).foreach {
    case (arch, constants) =>
      val (names, values) = constants.unzip
      assertEquals(arch.detections.keySet, values.toSet)
      assertEquals(arch.detections.size, values.size)
      val accessed = names.map(name => s"$arch.$name")
      compileAndLoad(
        source(
          s"""|object Test {
              |  @targetFeatures(${accessed.mkString(", ")})
              |  def test(): Unit = ()
              |  def has = Seq(
              |    ${accessed.map(v => s"CpuFeatures.has($v)").mkString(", ")}
              |  )
              |}""".stripMargin
        )
      ) { defns =>
        val features = defns.flatMap(_.attrs.targetFeatures).toList
        assertEquals(values.toList, features)
      }
  }

  @Test def rejectedChecks(): Unit = {
    def rejected(expected: String)(arg: String): Unit =
      Seq(s"CpuFeatures.has($arg)", s"if (CpuFeatures.has($arg)) () else ???")
        .foreach { expr =>
          assertRejected(expected) {
            s"""|object Test {
                |  val name: String = "x86.aes"
                |  def test(): Any = $expr
                |}"""
          }
        }
    rejected("Target features have to be string constants")("name")
    rejected("Cannot check if the CPU has 'aes'")(""""aes"""")
    rejected("Cannot check if the CPU has 'x86.amx-tile'")(""""x86.amx-tile"""")
    rejected("Cannot check if the CPU has 'x86.sha2'")(""""x86.sha2"""")
    assertRejected("Target features have to be string constants") {
      "object Test { def test = Seq(X86.aes).map(CpuFeatures.has) }"
    }
    Seq("", "name", "X86.aes, name", "Seq(X86.aes): _*").foreach { args =>
      assertRejected("Target features have to be string constants") {
        s"""|object Test {
            |  val name: String = "x86.aes"
            |  def test(): Any = CpuFeatures.hasAllOf($args)
            |}"""
      }
    }
    assertRejected("Cannot check if the CPU has 'aes'") {
      """object Test { def test = CpuFeatures.hasAllOf(X86.sse, "aes") }"""
    }
  }

  @Test def operatorsOfOtherClassesInConditions(): Unit = compileAndLoad(
    source(
      """|class Gate(open: Boolean) {
         |  def &&(other: Boolean): Boolean = open && other
         |  def ||(other: Boolean): Boolean = open || other
         |}
         |object Test {
         |  def and(gate: Gate): Int = if (gate && CpuFeatures.has(X86.aes)) 1 else 2
         |  def or(gate: Gate): Int = if (gate || CpuFeatures.has(X86.aes)) 1 else 2
         |}""".stripMargin
    )
  ) { defns =>
    Seq("and" -> "$amp$amp", "or" -> "$bar$bar").foreach {
      case (method, operator) =>
        val insts = findMethod(defns, method).insts.map(_.show)
        assertTrue(insts.mkString("\n"), insts.exists(_.contains(operator)))
    }
  }

  @Test def checksAreNotLinktimeConstants(): Unit =
    assertRejected("Cannot resolve given condition in linktime") {
      """|object Test {
         |  @resolvedAtLinktime def aes: Boolean = CpuFeatures.has(X86.aes)
         |}"""
    }
}
