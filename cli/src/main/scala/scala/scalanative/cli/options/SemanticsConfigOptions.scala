package scala.scalanative.cli.options

import scala.scalanative.build
import scala.scalanative.cli.settings.{Read, Settings}

case class SemanticsConfigOptions(
    finalFields: Option[JVMMemoryModelCompliance] = None,
    strictExternCalls: Option[Boolean] = None
)

sealed abstract class JVMMemoryModelCompliance {
  import JVMMemoryModelCompliance._
  def convert: build.JVMMemoryModelCompliance = this match {
    case None    => build.JVMMemoryModelCompliance.None
    case Relaxed => build.JVMMemoryModelCompliance.Relaxed
    case Strict  => build.JVMMemoryModelCompliance.Strict
  }
}
object JVMMemoryModelCompliance {
  case object None extends JVMMemoryModelCompliance
  case object Relaxed extends JVMMemoryModelCompliance
  case object Strict extends JVMMemoryModelCompliance

  implicit val read: Read[JVMMemoryModelCompliance] =
    Read.choice(
      "none" -> JVMMemoryModelCompliance.None,
      "relaxed" -> JVMMemoryModelCompliance.Relaxed,
      "strict" -> JVMMemoryModelCompliance.Strict
    )
}

object SemanticsConfigOptions {
  def declare(s: Settings[LinkerOptions]): Unit = {
    def update(c: LinkerOptions)(
        fn: SemanticsConfigOptions => SemanticsConfigOptions
    ) =
      c.copy(semanticsConfig = fn(c.semanticsConfig))
    s.section("Semantics options:")
    s.value[JVMMemoryModelCompliance]("--final-fields-semantics")(
      "<final-fields-semantics> (none, relaxed, or stricts)",
      "JVM memory model compliance for final, either 'none' (no special handling), 'relaxed' (default, synchronization of annotated fiedls), `strict` (synchronization of all final fields)"
    )((x, c) => update(c)(_.copy(finalFields = Some(x))))
    s.value[Boolean]("--strict-extern-call-semantics")(
      "<value>",
      "Should runtime notify GC when entering unmanaged (foreign, native) code. When enabled every extern call would notify GC, otherwise (default) only annotated blocking methods notify GC."
    )((x, c) => update(c)(_.copy(strictExternCalls = Some(x))))
  }
}
