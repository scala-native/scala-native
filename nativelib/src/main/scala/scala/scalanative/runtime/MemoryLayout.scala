package scala.scalanative.runtime

import scala.scalanative.annotation.alwaysinline
import scala.scalanative.meta.LinktimeInfo.{
  isCompactObjectHeadersEnabled, isMultithreadingEnabled
}
import scala.scalanative.runtime.Intrinsics.{castRawSizeToInt, sizeOf}

private[runtime] object MemoryLayout {

  /*  Even though it might seem non-idiomatic to use `def` instead of `final val`
   *  for the constants it actually can be faster at runtime. Vals would require
   *  a fieldload operation and loading the module instance. Def would be
   *  evaluated and inlined in the optimizer - it would result with replacing
   *  method call with a constant value.
   */
  @alwaysinline private def PtrSize = castRawSizeToInt(sizeOf[RawPtr])
  @alwaysinline private def IntSize = 4

  private def requiresEnabledMulithreading = throw new IllegalStateException(
    "Field available only in multithreading mode"
  )

  /* The lock word is an Int, see monitor.LockWord. In a compact header it is
   * the lower half of the word that holds the class.
   */
  @alwaysinline private def HeaderLockWordOffset =
    if (!isMultithreadingEnabled) requiresEnabledMulithreading
    else if (isCompactObjectHeadersEnabled) 0
    else PtrSize

  // Size of the header common to objects, arrays and RTTI
  @alwaysinline private def HeaderSize =
    if (isMultithreadingEnabled && !isCompactObjectHeadersEnabled) 2 * PtrSize
    else PtrSize

  /* The first word of an object holds its class. Read it with
   * ObjectHeader.rtti: it is not a pointer on 64-bit targets.
   */
  object Rtti {
    @alwaysinline def ClassOffset = 0
    @alwaysinline def LockWordOffset = HeaderLockWordOffset
    @alwaysinline def FlagsOffset = HeaderSize
    @deprecated("Class ids were replaced by flags", since = "0.5.13")
    @alwaysinline def IdOffset = FlagsOffset

    @deprecated("No longer used", since = "0.5.6") @alwaysinline
    def TraitIdOffset = -1
    @alwaysinline def InterfacesCountOffset = FlagsOffset + IntSize
    @alwaysinline def InterfacesOffset = InterfacesCountOffset + IntSize
    @alwaysinline def NameOffset = InterfacesOffset + PtrSize

    @deprecated("Not a part of Rtti layout", since = "0.5.6") @alwaysinline
    def SizeOffset = NameOffset + PtrSize
    @deprecated("Not a part of Rtti layout", since = "0.5.6") @alwaysinline
    def IdRangeEndOffset = SizeOffset + IntSize
    @deprecated("Not a part of Rtti layout", since = "0.5.6") @alwaysinline
    def ReferenceMapOffset = IdRangeEndOffset + IntSize

    @alwaysinline def size = NameOffset + PtrSize
  }

  object ClassRtti {
    @alwaysinline def RttiOffset = 0
    @alwaysinline def SizeOffset = RttiOffset + Rtti.size
    // Remaining fields has optional or contain intrinsic data,
    // they should never be accessed in the runtime
  }

  object Object {
    @alwaysinline def RttiOffset = 0
    @alwaysinline def LockWordOffset = HeaderLockWordOffset
    @alwaysinline def FieldsOffset = HeaderSize
  }

  object Array {
    @alwaysinline def RttiOffset = 0
    @alwaysinline def LockWordOffset = HeaderLockWordOffset
    @alwaysinline def LengthOffset = HeaderSize
    @alwaysinline def StrideOffset = LengthOffset + IntSize
    // 8-byte aligned, for elements of 64 bits
    @alwaysinline def ValuesOffset = (StrideOffset + IntSize + 7) & ~7
  }

}
