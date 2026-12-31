package scala.scalanative.windows

import scala.scalanative.unsafe._

@extern()
object ProcessEnvApi {
  def GetEnvironmentStringsW(): CWString = extern
  def FreeEnvironmentStringsW(envBlockPtr: CWString): Boolean = extern
  def SetEnvironmentVariableW(name: CWString, value: CWString): Boolean =
    extern

  def SearchPathW(
      path: CWString,
      fileName: CWString,
      extension: CWString,
      bufferLength: DWord,
      buffer: CWString,
      filePart: Ptr[CWString]
  ): DWord = extern
}
