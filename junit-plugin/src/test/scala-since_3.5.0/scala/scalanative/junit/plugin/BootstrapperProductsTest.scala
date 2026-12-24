package scala.scalanative.junit.plugin

import java.nio.file.{Files, Path}

import dotty.tools.dotc.core.Contexts.Context
import dotty.tools.dotc.core.Phases.Phase
import dotty.tools.dotc.sbt.interfaces.IncrementalCallback
import dotty.tools.dotc.util.SourceFile
import dotty.tools.dotc.{Compiler, Driver}
import scala.collection.mutable

import org.junit.Assert._
import org.junit.Test

class BootstrapperProductsTest {

  @Test def reportsBootstrapperProductsToZinc(): Unit = {
    val products = mutable.Set.empty[Path]
    val callback = new IncrementalCallback {
      override def enabled(): Boolean = true
      override def generatedNonLocalClass(
          source: SourceFile,
          classFile: Path,
          binaryClassName: String,
          srcClassName: String
      ): Unit = products += classFile
    }
    // The phase cannot be loaded as a plugin without the NIR phase it precedes
    val compiler = new Compiler {
      override protected def backendPhases: List[List[Phase]] =
        List(new ScalaNativeJUnitBootstrappers) :: super.backendPhases
    }
    val driver = new Driver {
      override protected def newCompiler(using Context): Compiler = compiler
      override protected def initCtx: Context =
        super.initCtx.fresh.setIncCallback(callback)
    }
    val outDir = Files.createTempDirectory("junit-plugin-test")
    val source = Files.writeString(
      outDir.resolve("ATest.scala"),
      """|package org.junit {
         |  class Test extends scala.annotation.StaticAnnotation
         |  class Before extends scala.annotation.StaticAnnotation
         |  class After extends scala.annotation.StaticAnnotation
         |  class BeforeClass extends scala.annotation.StaticAnnotation
         |  class AfterClass extends scala.annotation.StaticAnnotation
         |  class Ignore extends scala.annotation.StaticAnnotation
         |}
         |package scala.scalanative.junit {
         |  trait Bootstrapper
         |  class TestClassMetadata(val ignored: Boolean)
         |  class TestMetadata(
         |      val name: String,
         |      val ignored: Boolean,
         |      val annotation: org.junit.Test
         |  )
         |}
         |class ATest {
         |  @org.junit.Test def test(): Unit = ()
         |}
         |""".stripMargin
    )
    val reporter = driver.process(
      Array(
        "-classpath",
        sys.props("scalanative.scalalibrary.cp"),
        "-d",
        outDir.toString,
        source.toString
      )
    )
    assertFalse(reporter.allErrors.mkString("\n"), reporter.hasErrors)

    val bootstrapper = "ATest$scalanative$junit$bootstrapper"
    for (name <- Seq(s"$bootstrapper.class", s"$bootstrapper$$.class"))
      assertTrue(
        s"$name not reported in ${products.mkString(", ")}",
        products.exists(p => p.endsWith(name) && Files.exists(p))
      )
  }
}
