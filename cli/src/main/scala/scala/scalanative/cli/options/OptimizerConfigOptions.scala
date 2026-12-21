package scala.scalanative.cli.options

import scala.scalanative.build.OptimizerConfig
import scala.scalanative.cli.settings.Options

object OptimizerConfigOptions
    extends Options[OptimizerConfig]("Optimizer options:") {
  val maxInlineDepth = value[Int]("--max-inline-depth")(
    "<value>",
    "Maximal number of allowed nested inlines."
  )(_.withMaxInlineDepth(_))

  val maxCallerSize = value[Int]("--max-caller-size")(
    "<value>",
    "Maximal size (number of instructions) of the caller method which can accept inlines."
  )(_.withMaxCallerSize(_))

  val maxCalleeSize = value[Int]("--max-callee-size")(
    "<value>",
    "Maximal size (number of instructions) of the method to be inlined."
  )(_.withMaxCalleeSize(_))

  val maxInlineSize = value[Int]("--max-inline-size")(
    "<value>",
    "Maximal size (number of instructions) of the inlined method."
  )(_.withSmallFunctionSize(_))
}
