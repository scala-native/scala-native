package scala.scalanative.runtime

import scala.scalanative.unsafe.{extern, name}

/** Access to the header of objects.
 *
 *  The first word of the header holds the class of the object. Its encoding
 *  depends on the target, see `codegen.ClassReference`. Do not load or store it
 *  directly.
 */
@extern
private[runtime] object ObjectHeader {

  /** The RTTI of the class of a non-null object. The code generator replaces
   *  calls with a load from the header.
   */
  @name("scalanative_object_rtti")
  def rtti(obj: RawPtr): RawPtr = extern

  /** Whether the class of a non-null object is the one with the RTTI `rtti`, a
   *  constant. The code generator replaces calls with a test of the header.
   */
  @name("scalanative_object_has_rtti")
  def hasRtti(obj: RawPtr, rtti: RawPtr): Boolean = extern

  /** Initializes the header of an object allocated outside of the GC and of
   *  zones, which set it themselves: `cls` is the `java.lang.Class` of the
   *  object.
   */
  @name("scalanative_object_set_rtti")
  def setRtti(obj: RawPtr, cls: RawPtr): Unit = extern
}
