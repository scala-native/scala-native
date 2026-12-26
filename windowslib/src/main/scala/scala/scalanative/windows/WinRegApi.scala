package scala.scalanative.windows

import scala.scalanative.runtime.Intrinsics.castLongToRawPtr
import scala.scalanative.runtime.fromRawPtr
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

@link("advapi32")
@extern
object WinRegApi {
  type HKey = CVoidPtr

  def RegGetValueW(
      key: HKey,
      subKey: CWString,
      value: CWString,
      flags: DWord,
      valueType: Ptr[DWord],
      data: CVoidPtr,
      dataSize: Ptr[DWord]
  ): DWord = extern
}

object WinRegApiExt {
  import WinRegApi.HKey

  final val HKEY_CLASSES_ROOT: HKey = fromRawPtr(castLongToRawPtr(0x80000000))
  final val RRF_RT_REG_SZ = 0x00000002.toUInt
}
