package scala.scalanative.cli.options

import scala.scalanative.build.{JVMMemoryModelCompliance, SemanticsConfig}
import scala.scalanative.cli.settings.{Options, Read}

object SemanticsConfigOptions extends Options[SemanticsConfig]("Semantics options:") {
  implicit val finalFieldsRead: Read[JVMMemoryModelCompliance] =
    Read.choice(
      "none" -> JVMMemoryModelCompliance.None,
      "relaxed" -> JVMMemoryModelCompliance.Relaxed,
      "strict" -> JVMMemoryModelCompliance.Strict
    )

  val finalFields = value[JVMMemoryModelCompliance]("--final-fields-semantics")(
    "<final-fields-semantics> (none, relaxed, or stricts)",
    "JVM memory model compliance for final, either 'none' (no special handling), 'relaxed' (default, synchronization of annotated fiedls), `strict` (synchronization of all final fields)"
  )(_.withFinalFields(_))

  val strictExternCalls = value[Boolean]("--strict-extern-call-semantics")(
    "<value>",
    "Should runtime notify GC when entering unmanaged (foreign, native) code. When enabled every extern call would notify GC, otherwise (default) only annotated blocking methods notify GC."
  )(_.withStrictExternCallSemantics(_))

  val strictArrayCasts = value[Boolean]("--strict-array-casts")(
    "<value>",
    "Should casts to arrays of references check the element type. When enabled (default) an Object[] cannot be cast to String[], otherwise casts accept any array of references. Type tests always check the element type."
  )(_.withStrictArrayCasts(_))
}
