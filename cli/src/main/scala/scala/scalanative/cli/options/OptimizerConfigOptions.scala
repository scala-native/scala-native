package scala.scalanative.cli.options

import scala.scalanative.cli.settings.{Read, Settings}

case class OptimizerConfigOptions(
    maxInlineDepth: Option[Int] = None,
    maxCalleeSize: Option[Int] = None,
    maxCallerSize: Option[Int] = None,
    maxInlineSize: Option[Int] = None
)

object OptimizerConfigOptions {
  def declare(s: Settings[LinkerOptions]): Unit = {
    def update(c: LinkerOptions)(
        fn: OptimizerConfigOptions => OptimizerConfigOptions
    ) =
      c.copy(optimizerConifg = fn(c.optimizerConifg))
    s.section("Optimizer options:")
    s.value[Int]("--max-inline-depth")(
      "<value>",
      "Maximal number of allowed nested inlines."
    )((x, c) => update(c)(_.copy(maxInlineDepth = Some(x))))
    s.value[Int]("--max-caller-size")(
      "<value>",
      "Maximal size (number of instructions) of the caller method which can accept inlines."
    )((x, c) => update(c)(_.copy(maxCallerSize = Some(x))))
    s.value[Int]("--max-callee-size")(
      "<value>",
      "Maximal size (number of instructions) of the method to be inlined."
    )((x, c) => update(c)(_.copy(maxCalleeSize = Some(x))))
    s.value[Int]("--max-inline-size")(
      "<value>",
      "Maximal size (number of instructions) of the inlined method."
    )((x, c) => update(c)(_.copy(maxInlineSize = Some(x))))
  }
}
