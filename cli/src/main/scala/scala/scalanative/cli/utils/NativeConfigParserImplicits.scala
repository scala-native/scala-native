package scala.scalanative.cli.utils

import scala.scalanative.build._
import scala.scalanative.cli.settings.Read

object NativeConfigParserImplicits {

  implicit val ltoRead: Read[LTO] =
    Read.choice("none" -> LTO.none, "thin" -> LTO.thin, "full" -> LTO.full)

  implicit val gcRead: Read[GC] =
    Read.choice(
      "immix" -> GC.immix,
      "commix" -> GC.commix,
      "boehm" -> GC.boehm,
      "none" -> GC.none
    )

  implicit val modeRead: Read[Mode] =
    Read.choice(
      "debug" -> Mode.debug,
      "release-fast" -> Mode.releaseFast,
      "release-size" -> Mode.releaseSize,
      "release-full" -> Mode.releaseFull
    )

  implicit val buildTargetRead: Read[BuildTarget] =
    Read.choice(
      "application" -> BuildTarget.application,
      "app" -> BuildTarget.application,
      "default" -> BuildTarget.application,
      "library-dynamic" -> BuildTarget.libraryDynamic,
      "library-shared" -> BuildTarget.libraryDynamic,
      "library-static" -> BuildTarget.libraryStatic
    )
}
