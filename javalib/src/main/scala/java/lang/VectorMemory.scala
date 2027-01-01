package java.lang

import scala.scalanative.annotation.alwaysinline
import scala.scalanative.runtime.{Intrinsics, RawPtr, fromRawPtr}
import scala.scalanative.simd._
import scala.scalanative.unsafe.Ptr
import scala.scalanative.unsigned._

/** Access to raw memory with vectors. */
private[java] object VectorMemory {
  @alwaysinline
  private def address[T](raw: RawPtr, offset: scala.Long): Ptr[T] =
    fromRawPtr[T](
      Intrinsics.elemRawPtr(raw, Intrinsics.castLongToRawSize(offset))
    )

  // Addresses of elements of memory at `raw`

  @alwaysinline def bytes(raw: RawPtr, i: scala.Long): Ptr[UByte] =
    address(raw, i)

  @alwaysinline def signedBytes(raw: RawPtr, i: scala.Long): Ptr[scala.Byte] =
    address(raw, i)

  @alwaysinline def chars(raw: RawPtr, i: scala.Long): Ptr[UShort] =
    address(raw, i << 1)
}
