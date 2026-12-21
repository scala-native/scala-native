package scala.scalanative.cli.options

import scala.scalanative.cli.settings.{Read, Settings}

case class ConfigOptions(
    main: Option[String] = None,
    outpath: Option[String] = None,
    workdir: String = "."
)

object ConfigOptions {
  def declare(s: Settings[LinkerOptions]): Unit = {
    s.section("Config options:")
    s.value[String]("--main")(
      "<main>",
      "Main class - entry point for application"
    )((x, c) => c.copy(config = c.config.copy(main = Some(x))))
    s.value[String]("--outpath", "-o")(
      "<output-path>",
      "Path of the resulting output binary."
    )((x, c) => c.copy(config = c.config.copy(outpath = Some(x))))
    s.value[String]("--workdir")(
      "<path-to-directory>",
      "Scala Native working directory. [.]"
    )((x, c) => c.copy(config = c.config.copy(workdir = x)))
  }
}
