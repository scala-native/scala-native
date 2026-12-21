package scala.scalanative.cli.options

import java.nio.file.Paths

import scala.scalanative.build.SourceLevelDebuggingConfig
import scala.scalanative.cli.settings.Options

object SourceLevelDebuggingConfigOptions
    extends Options[SourceLevelDebuggingConfig](
      "Source Level Debugging options:"
    ) {
  val enabled = value[Boolean]("--debug-info", "---debug-info")(
    "<value>",
    "Should enable generation of source level debug metadata"
  )(_.enabled(_))
  val all = flag("--debug-all", "-g")(
    "Should enable all debug metadata generation"
  )(
    _.enabled(true)
      .generateFunctionSourcePositions(true)
      .generateLocalVariables(true)
  )
  val functionSourcePositions =
    value[Boolean]("--debug-function-source-positions")(
      "<value>",
      "Should enable generation of function source position for stack traces"
    )(_.generateFunctionSourcePositions(_))
  val localVariables = value[Boolean]("--debug-local-variables")(
    "<value>",
    "Should enable generation of localv variables metadata"
  )(_.generateLocalVariables(_))
  val sourceRoot = value[String]("--debug-source-root")(
    "<value>",
    "Add custom sources root directory",
    repeatable = true
  )((c, x) => c.withCustomSourceRoots(Paths.get(x) +: c.customSourceRoots))
}
