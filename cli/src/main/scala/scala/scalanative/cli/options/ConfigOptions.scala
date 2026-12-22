package scala.scalanative.cli.options

import java.nio.file.Paths

import scala.scalanative.cli.settings.Options

object ConfigOptions extends Options[LinkerOptions]("Config options:") {
  val main = value[String]("--main")(
    "<main>",
    "Main class - entry point for application"
  )((o, x) => o.copy(config = o.config.withMainClass(Some(x))))

  val outpath = value[String]("--outpath", "-o")(
    "<output-path>",
    "Path of the resulting output binary."
  )((o, x) => o.copy(outpath = Some(x)))

  val workdir = value[String]("--workdir")(
    "<path-to-directory>",
    "Scala Native working directory. [.]"
  )((o, x) => o.copy(config = o.config.withBaseDir(Paths.get(x))))
}
