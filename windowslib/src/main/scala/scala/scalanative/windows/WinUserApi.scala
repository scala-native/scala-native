package scala.scalanative.windows

import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows.HandleApi.Handle

@link("user32")
@extern()
object WinUserApi {
  def PostMessageW(
      window: Handle,
      msg: UInt,
      wParam: CSize,
      lParam: CSSize
  ): Boolean = extern
}

object WinUserApiExt {
  final val WM_CLOSE = 0x0010.toUInt
}
