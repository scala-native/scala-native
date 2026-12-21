package scala.scalanative.cli.options

import java.nio.file.{Path, Paths}

import scala.scalanative.cli.settings.{Read, Settings}

case class SourceLevelDebuggingConfigOptions(
    enabled: Option[Boolean] = None,
    genFunctionSourcePositions: Option[Boolean] = None,
    genLocalVariables: Option[Boolean] = None,
    customSourceRoots: Seq[Path] = Nil
)

object SourceLevelDebuggingConfigOptions {
  def declare(s: Settings[LinkerOptions]): Unit = {
    def update(c: LinkerOptions)(
        fn: SourceLevelDebuggingConfigOptions => SourceLevelDebuggingConfigOptions
    ) =
      c.copy(sourceLevelDebuggingConfig = fn(c.sourceLevelDebuggingConfig))
    s.section("Source Level Debugging options:")
    s.value[Boolean]("--debug-info", "---debug-info")(
      "<value>",
      "Should enable generation of source level debug metadata"
    )((x, c) => update(c)(_.copy(enabled = Some(x))))
    s.flag("--debug-all", "-g")(
      "Should enable all debug metadata generation"
    )(c =>
      update(c)(
        _.copy(
          enabled = Some(true),
          genFunctionSourcePositions = Some(true),
          genLocalVariables = Some(true)
        )
      )
    )
    s.value[Boolean]("--debug-function-source-positions")(
      "<value>",
      "Should enable generation of function source position for stack traces"
    )((x, c) => update(c)(_.copy(genFunctionSourcePositions = Some(x))))
    s.value[Boolean]("--debug-local-variables")(
      "<value>",
      "Should enable generation of localv variables metadata"
    )((x, c) => update(c)(_.copy(genLocalVariables = Some(x))))
    s.value[String]("--debug-source-root")(
      "<value>",
      "Add custom sources root directory",
      repeatable = true
    )((x, c) =>
      update(c)(cc =>
        cc.copy(customSourceRoots = Paths.get(x) +: cc.customSourceRoots)
      )
    )
  }
}
