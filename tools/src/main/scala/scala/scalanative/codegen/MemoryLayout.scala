package scala.scalanative
package codegen

import scala.annotation.tailrec
import scala.collection.mutable

import scala.scalanative.build.{BuildException, Config}
import scala.scalanative.linker.{ClassRef, Field}
import scala.scalanative.nir.Attr.Alignment
import scalanative.codegen.MemoryLayout.PositionedType
import scalanative.util.unsupported

private[codegen] final case class MemoryLayout(
    size: Long,
    tys: Seq[MemoryLayout.PositionedType]
) {

  /** Offsets in bytes, from the start of the object, of fields holding
   *  references. Used by the GC for scanning objects.
   */
  private[codegen] def referenceFieldsOffsets(implicit
      meta: Metadata
  ): Seq[Int] = {
    import nir.Type._
    val offsets =
      tys.collect {
        // offset in words without object header
        case MemoryLayout.PositionedType(
              _: RefKind | // normal or alligned reference field
              StructValue((_: RefKind) :: ArrayValue(nir.Type.Byte, _) :: Nil),
              offset
            ) =>
          offset.toInt
      }
    offsets
  }

  /** Offsets in bytes, from the start of the object, of raw pointer fields. */
  private[codegen] def rawPointerFieldsOffsets: Seq[Int] =
    tys.collect {
      case MemoryLayout.PositionedType(nir.Type.Ptr, offset) => offset.toInt
    }

  /** A list of offsets pointing to all inner reference types excluding object
   *  header from the start of the object address.
   */
  def fieldOffsets: Seq[Long] = tys.drop(1).map(_.offset)
}

private[scalanative] object MemoryLayout {
  final val BITS_IN_BYTE = 8
  final val BYTES_IN_LONG = 8

  final case class PositionedType(ty: nir.Type, offset: Long)

  def sizeOf(ty: nir.Type)(implicit platform: PlatformInfo): Long =
    ty match {
      case _: nir.Type.RefKind | nir.Type.Nothing | nir.Type.Ptr =>
        platform.sizeOfPtr
      case nir.Type.Size =>
        platform.sizeOfPtr
      case t: nir.Type.PrimitiveKind =>
        math.max(t.width / BITS_IN_BYTE, 1)
      case nir.Type.ArrayValue(ty, n) =>
        sizeOf(ty) * n
      case nir.Type.StructValue(tys) =>
        MemoryLayout(tys).size
      case nir.Type.Vector(ty, n) =>
        sizeOf(ty) * n
      case _ =>
        unsupported(s"sizeof $ty")
    }

  def alignmentOf(ty: nir.Type)(implicit platform: PlatformInfo): Long =
    ty match {
      case nir.Type.Long | nir.Type.Double =>
        platform.alignmentOf64BitPrimitives
      case nir.Type.Size =>
        platform.sizeOfPtr
      case nir.Type.Nothing | nir.Type.Ptr | _: nir.Type.RefKind =>
        platform.sizeOfPtr
      case t: nir.Type.PrimitiveKind =>
        math.max(t.width / BITS_IN_BYTE, 1)
      case nir.Type.ArrayValue(ty, n) =>
        alignmentOf(ty)
      case nir.Type.StructValue(Seq()) =>
        1
      case nir.Type.StructValue(tys) =>
        tys.map(alignmentOf).max
      case _: nir.Type.Vector =>
        val size = sizeOf(ty)
        if (size == 16) platform.alignmentOf128BitVectors
        else size
      case _ =>
        unsupported(s"alignment $ty")
    }

  /** Alignment of fields, array elements and stack slots. Atomic operations
   *  need 64-bit values to be 8-byte aligned, more than the i386 System V ABI
   *  does.
   */
  def variableAlignmentOf(ty: nir.Type)(implicit platform: PlatformInfo): Long =
    ty match {
      case nir.Type.Long | nir.Type.Double => BYTES_IN_LONG
      case nir.Type.ArrayValue(ty, _)      => variableAlignmentOf(ty)
      case nir.Type.StructValue(tys)       =>
        tys.foldLeft(1L)((max, ty) => max.max(variableAlignmentOf(ty)))
      case _ => alignmentOf(ty)
    }

  /** Alignment assumed by loads and stores, raw pointers to 64-bit values are
   *  not guaranteed to be 8-byte aligned on 32-bit targets. Neither are vectors
   *  aligned to their size: objects on the heap are aligned to a word.
   */
  def accessAlignmentOf(ty: nir.Type)(implicit platform: PlatformInfo): Long =
    alignmentOf(ty).min(platform.sizeOfPtr)

  def align(offset: Long, alignment: Long): Long = {
    val padding = (alignment - offset % alignment) % alignment
    offset + padding
  }

  def apply(
      tys: Seq[nir.Type]
  )(implicit platform: PlatformInfo): MemoryLayout = {
    val pos = mutable.UnrolledBuffer.empty[PositionedType]
    var offset = 0L

    val maxAlign = tys.foldLeft(1L) {
      case (maxAlign, ty) =>
        val align = alignmentOf(ty)

        offset = this.align(offset, align)
        pos += PositionedType(ty, offset)
        offset += sizeOf(ty)

        align.max(maxAlign)
    }

    MemoryLayout(align(offset, maxAlign), pos.toSeq)
  }

  /** The layout of an object, padded explicitly where LLVM would align a field
   *  less than required.
   */
  def ofFields(
      fields: Seq[Field]
  )(implicit platform: PlatformInfo, meta: Metadata): MemoryLayout = {
    import meta.layouts.ObjectHeader

    val pos = mutable.UnrolledBuffer.empty[PositionedType]
    var offset = 0L
    var maxAlign = 1L

    def addPadding(alignment: Int): Unit = {
      val remainingPadding = align(offset, alignment) - offset
      if (remainingPadding > 0) {
        val last = pos.last
        // Update last postion to set correct padding by replaceing the type with struct{ty, array[byte]}
        pos.update(
          pos.indexOf(last),
          last.copy(ty =
            nir.Type.StructValue(
              Seq(
                last.ty,
                nir.Type.ArrayValue(nir.Type.Byte, remainingPadding.toInt)
              )
            )
          )
        )
        offset += remainingPadding
      }
    }

    def addField(ty: nir.Type, fieldAlignment: Option[Int] = None): Unit = {
      val required = variableAlignmentOf(ty)
      if (required > alignmentOf(ty)) addPadding(required.toInt)
      val alignment = fieldAlignment.fold(required)(required.max(_))
      maxAlign = maxAlign.max(alignment)

      offset = align(offset, alignment)
      pos += PositionedType(ty, offset)
      offset += sizeOf(ty)
    }

    lazy val dynamicAlignmentWidth = {
      val propName =
        "scala.scalanative.meta.linktimeinfo.contendedPaddingWidth"
      meta.analysis.resolvedVals
        .get(propName)
        .collectFirst {
          case nir.Val.Int(value)                      => value
          case nir.Val.Short(value)                    => value.toInt
          case nir.Val.Byte(value)                     => value.toInt
          case nir.Val.Long(value) if value.isValidInt => value.toInt
        }
        .map { value =>
          // power of 2 so that it divides the other alignments of its group
          if (value < 8 || value > 8192 || (value & (value - 1)) != 0)
            throw new BuildException(
              s"Link-time property $propName must be a power of 2 between 8 and 8192, got $value"
            )
          value
        }
        .getOrElse(
          throw new BuildException(
            s"Unable to resolve size of dynamic field alignment, linktime property not found: $propName"
          )
        )
    }
    def resolveAlignWidth(align: Alignment): Int = align.size match {
      case nir.Attr.Alignment.linktimeResolved => dynamicAlignmentWidth
      case fixedWidth                          => fixedWidth
    }

    def isGroupAligned(field: Field) =
      field.attrs.align.flatMap(_.group).isDefined

    // fields should be already ordered by group names
    @tailrec def loop(fields: List[Field]): Unit = fields match {
      case Nil           => ()
      case field :: tail =>
        val alignInfo = field.attrs.align
        val groupName = alignInfo.flatMap(_.group)
        val groupTail =
          if (isGroupAligned(field))
            tail.takeWhile(_.attrs.align.flatMap(_.group) == groupName)
          else Nil
        val headAlignSize = alignInfo.map(resolveAlignWidth)
        // Align size is equal to maximal alignment of all fields in the group
        val alignSize = headAlignSize.map {
          groupTail.foldLeft(_) {
            case (maxSize, field) =>
              field.attrs.align
                .map(resolveAlignWidth)
                .map(_.max(maxSize))
                .getOrElse(maxSize)
          }
        }

        alignSize.foreach(addPadding)
        addField(field.ty, alignSize)
        groupTail.foreach(field => addField(field.ty))
        alignSize.foreach(addPadding)

        loop(tail.drop(groupTail.size))
    }

    addField(ObjectHeader.layout)
    loop(fields.toList)
    MemoryLayout(align(offset, maxAlign), pos.toSeq)
  }
}
