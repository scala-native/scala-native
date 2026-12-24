package scala.scalanative.cli.options

import scala.scalanative.cli.settings.Options

case class PrinterOptions(
    classNames: List[String] = Nil,
    classpath: List[String] = "." :: Nil,
    usingDefaultClassPath: Boolean = true,
    fromPath: Boolean = false,
    verbose: Boolean = false
)

object PrinterOptions extends Options[PrinterOptions]("Other options:") {
  val classpath = value[String]("--classpath", "--cp")(
    "<path>",
    "Specify where to find user class files.",
    repeatable = true
  )((c, x) =>
    if (c.usingDefaultClassPath)
      c.copy(classpath = x :: Nil, usingDefaultClassPath = false)
    else c.copy(classpath = c.classpath :+ x)
  )

  val fromPath = flag("--from-path")(
    "Instead of passing class/object names, pass NIR file paths."
  )(_.copy(fromPath = true))

  val verbose = flag("--verbose", "-v")(
    "Print all informations about NIR, including method definitions."
  )(_.copy(verbose = true))
}
