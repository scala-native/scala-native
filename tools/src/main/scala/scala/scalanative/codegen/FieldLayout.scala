package scala.scalanative
package codegen

import scalanative.linker.{Class, Field}

private[codegen] class FieldLayout(cls: Class)(implicit meta: Metadata) {

  import meta.layouts.{ArrayHeader, Object, ObjectHeader}
  import meta.platform

  def index(fld: Field) = entries.indexOf(fld) + Object.ValuesOffset
  // Proxy fields due to cyclic dependency
  def entries: Seq[Field] = entries0
  def layout: MemoryLayout = layout0

  private lazy val (entries0, layout0) = {
    val entries: Seq[Field] = {
      val base = cls.parent.fold {
        Seq.empty[Field]
      } { parent => meta.layout(parent).entries }
      base ++ cls.members.collect { case f: Field => f }
    }
    val usesCustomAlignment = entries.exists(_.attrs.align.isDefined)
    val isArray = nir.Type.isArray(cls.name)
    if (usesCustomAlignment) {
      assert(!isArray) // Only regular object can have custom alignmet
      val fields = entries.sortBy(_.attrs.align.flatMap(_.group))
      (fields, MemoryLayout.ofFields(fields))
    } else if (isArray)
      (entries, MemoryLayout(ArrayHeader.layout +: entries.map(_.ty)))
    else (entries, MemoryLayout.ofFields(entries))
  }

  val struct = nir.Type.StructValue(layout.tys.map(_.ty))
  val size = layout.size

  /** The constant of a statically allocated instance, padded like `struct` */
  def staticInstance(valueOf: Field => nir.Val): nir.Val.StructValue = {
    def padded(ty: nir.Type, value: nir.Val): nir.Val = ty match {
      case nir.Type.StructValue(Seq(ty, padding: nir.Type.ArrayValue)) =>
        nir.Val.StructValue(Seq(padded(ty, value), nir.Val.Zero(padding)))
      case _ => value
    }
    val header =
      nir.Val.StructValue(meta.staticHeaderWord(cls) :: meta.lockWordVals)
    nir.Val.StructValue(
      struct.tys.zip(header +: entries.map(valueOf)).map {
        case (ty, value) => padded(ty, value)
      }
    )
  }

  /* Reference map used by the GC: offsets of reference fields, -1, then
   * offsets of raw pointer fields to scan conservatively, -1. Only boxed
   * pointers (unsafe.Ptr) scan raw pointers: one can point into the heap, for
   * example to an array element, and be the only thing keeping it alive.
   * References leave out their referent, the collectors handle it.
   */
  val referenceOffsetsValue = {
    val conservative =
      if (cls.name == nir.Rt.BoxedPtr.name) layout.rawPointerFieldsOffsets
      else Nil
    val referent = referentOffset
    val strong = layout.referenceFieldsOffsets.filterNot(referent.contains)
    val offsets = (strong :+ -1) ++ (conservative :+ -1)
    nir.Val.Const(nir.Val.ArrayValue(nir.Type.Int, offsets.map(nir.Val.Int(_))))
  }

  /* Offset of the referent of java.lang.ref.Reference. The GC finds it right
   * after the object header, like the fields of String and Class.
   */
  private def referentOffset: Option[Int] =
    entries.find(_.name == FieldLayout.Referent).map { fld =>
      val offset = layout.tys(index(fld)).offset.toInt
      val expected = MemoryLayout.sizeOf(ObjectHeader.layout).toInt
      if (offset != expected)
        throw new build.BuildException(
          s"The referent of ${cls.name.id} must follow the object header at offset $expected, found at $offset"
        )
      offset
    }

}

private[codegen] object FieldLayout {
  val Reference = nir.Global.Top("java.lang.ref.Reference")
  val WeakReference = nir.Global.Top("java.lang.ref.WeakReference")
  val SoftReference = nir.Global.Top("java.lang.ref.SoftReference")
  val PhantomReference = nir.Global.Top("java.lang.ref.PhantomReference")
  // The first field of every reference object, see java.lang.ref.Reference
  val Referent: nir.Global.Member =
    Reference.member(nir.Sig.Field("_gc_modified_referent"))
}
