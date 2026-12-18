package scala.scalanative.junit.plugin

import dotty.tools.dotc.core.Contexts._
import dotty.tools.dotc.core.NameOps._
import dotty.tools.dotc.core.Symbols._
import dotty.tools.io.JarArchive

private[plugin] object ZincProducts {

  /** Since Scala 3.5 Zinc learns about class files in the `sbt-api` phase, so
   *  it would never clean up the products of classes created after it.
   */
  def registerModule(moduleClass: ClassSymbol)(using Context): Unit =
    ctx.withIncCallback { cb =>
      val fullClassName = moduleClass.fullName.stripModuleClassSuffix.toString
      val binaryClassName = moduleClass.binaryClassName
      val mirrorClassName = binaryClassName.stripSuffix("$")

      for (binaryName <- List(binaryClassName, mirrorClassName)) {
        val path =
          binaryName.replace('.', java.io.File.separatorChar) + ".class"
        val classFile = ctx.settings.outputDir.value match {
          case jar: JarArchive => new java.io.File(s"$jar!$path")
          case outputDir       => new java.io.File(outputDir.file, path)
        }
        cb.generatedNonLocalClass(
          ctx.compilationUnit.source,
          classFile.toPath(),
          binaryName,
          fullClassName
        )
      }
    }
}
