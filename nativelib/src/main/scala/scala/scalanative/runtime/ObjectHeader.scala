package scala.scalanative.runtime

import scala.scalanative.unsafe.{extern, name}

/** Access to the header of objects.
 *
 *  The first word of the header names the class of the object. Its encoding
 *  depends on the target and is defined by the code generator, see
 *  `codegen.ClassReference`: never load or store it directly.
 */
@extern
private[runtime] object ObjectHeader {

  /** The RTTI of the class of a non-null object, a `java.lang.Class`.
   *
   *  Calls are replaced by the code generator with an inline load from the
   *  header.
   */
  @name("scalanative_object_rtti")
  def rtti(obj: RawPtr): RawPtr = extern

  /** Initializes the header of an object allocated outside of the GC and of
   *  zones, which set it themselves: `cls` is the `java.lang.Class` of the
   *  object.
   */
  @name("scalanative_object_set_rtti")
  def setRtti(obj: RawPtr, cls: RawPtr): Unit = extern
}
