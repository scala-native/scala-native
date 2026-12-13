package scala.scalanative.runtime

import scala.scalanative.annotation.alwaysinline

/** Access to the header of objects: the only code of the Scala runtime that
 *  knows how the header names the class of an object.
 */
private[runtime] object ObjectHeader {

  /** The RTTI of the class of a non-null object, a `java.lang.Class`. */
  @alwaysinline def rtti(obj: RawPtr): RawPtr =
    Intrinsics.loadRawPtr(obj)

  /** Initializes the header of an object allocated outside of the GC and of
   *  zones, which set it themselves: `cls` is the `java.lang.Class` of the
   *  object.
   */
  @alwaysinline def setRtti(obj: RawPtr, cls: RawPtr): Unit =
    Intrinsics.storeRawPtr(obj, cls)
}
