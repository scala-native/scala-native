package scala.scalanative.cli.options

import scala.scalanative.cli.settings.{Read, Settings}

case class PrinterOptions(
    classNames: List[String] = Nil,
    classpath: List[String] = "." :: Nil,
    usingDefaultClassPath: Boolean = true,
    fromPath: Boolean = false,
    verbose: Boolean = false
)

object PrinterOptions {
  def declare(s: Settings[PrinterOptions]): Unit = {
    s.value[String]("--classpath", "--cp")(
      "<path>",
      "Specify where to find user class files.",
      repeatable = true
    )((x, c) =>
      if (c.usingDefaultClassPath)
        c.copy(classpath = x :: Nil, usingDefaultClassPath = false)
      else
        c.copy(classpath = c.classpath :+ x)
    )
    s.flag("--from-path")(
      "Instead of passing class/object names, pass NIR file paths."
    )(c => c.copy(fromPath = true))
    s.flag("--verbose", "-v")(
      "Print all informations about NIR, including method definitions."
    )(c => c.copy(verbose = true))

  }
}
