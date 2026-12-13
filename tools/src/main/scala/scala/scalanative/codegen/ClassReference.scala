package scala.scalanative
package codegen

import scalanative.linker.Class

/** How the first word of an object header names the class of the object.
 *
 *  On 64-bit targets the word is a 64-bit integer. Its bits from `Shift` up
 *  hold the class reference: the signed offset in bytes of the class RTTI from
 *  the symbol `BaseName`. The bits below `Shift` are zero and reserved. On
 *  32-bit targets the word is a pointer to the RTTI. Which one is used follows
 *  from the target alone, see `isUsed`: it is not a setting of the build.
 *
 *  This is the only definition of the encoding: the build passes `Shift` to the
 *  C runtime as `CDefine`, see ObjectHeader.h, and the Scala runtime reads and
 *  writes headers through the functions lowered by `Lower`.
 */
private[scalanative] object ClassReference {

  /** Position of the class reference in the header word */
  final val Shift = 32

  /** Bits of a class reference */
  final val Bits = 64 - Shift

  /** Name of the preprocessor definition carrying `Shift` to ObjectHeader.h */
  final val CDefine = "SCALANATIVE_COMPACT_CLASS_REF_SHIFT"

  /** Symbol class references are relative to, defined by `ClassBase` */
  val BaseName: nir.Global.Member = Extern("__scalanative_class_base")
  val Base: nir.Val.Global = nir.Val.Global(BaseName, nir.Type.Ptr)

  /** Internal switch, for the development of the toolchain and benchmarks only:
   *  the JVM running the build started with this system property set to `false`
   *  keeps a pointer to the RTTI in object headers of 64-bit targets.
   */
  private final val InternalSwitch =
    "scalanative.internal.compactClassReferences"

  def isUsed(config: build.NativeConfig): Boolean =
    !config.is32BitPlatform &&
      !sys.props.get(InternalSwitch).exists(_.trim.equalsIgnoreCase("false"))

  /** Options defining the encoding when compiling the C runtime */
  def compileOptions(config: build.NativeConfig): Seq[String] =
    if (isUsed(config)) Seq(s"-D$CDefine=$Shift")
    else Nil

  /** A class reference reaches RTTI up to 2 GB away from the base. All RTTI is
   *  emitted to one section, so it is within reach when its total size is.
   */
  def checkRange(totalRttiSize: Long): Unit =
    if (totalRttiSize > MaxSpan)
      throw new build.BuildException(
        s"The metadata of the classes of the program takes $totalRttiSize " +
          s"bytes, a class reference in an object header can address $MaxSpan"
      )
  private final val MaxSpan = Int.MaxValue.toLong - 4096

  /** Header word of an object whose class RTTI is `offset` bytes after the base
   */
  def headerWord(offset: Long): Long = {
    require(
      offset == offset.toInt && (offset & 7) == 0,
      s"Invalid offset of a class from $BaseName: $offset"
    )
    offset << Shift
  }
}

/** The block of static data class references are relative to.
 *
 *  A class reference stored in the header of a statically allocated object has
 *  to be a constant of the object file. No object format supported on x86-64
 *  and AArch64 ELF, or on x86-64 Mach-O, can relocate the difference of two
 *  symbols defined in other object files, so the classes of such objects are
 *  laid out here, in one variable, and are referred to by their offset in it: a
 *  plain integer. The RTTI of any other class is a variable of its own, only
 *  generated code and the runtime compute its reference, from the two
 *  addresses.
 *
 *  The block starts with a zero word, so a zeroed header is not a class
 *  reference, followed by the RTTI of java.lang.Class (the class of every
 *  RTTI), of the character array and of java.lang.String (string literals), and
 *  then of constant modules. Only the offsets of the first three are used
 *  outside of the compilation unit of the block, and they depend only on the
 *  virtual tables of java.lang.Class and CharArray.
 */
private[codegen] final class ClassBase(implicit meta: Metadata) {
  import meta.platform

  private implicit def analysis: linker.ReachabilityAnalysis.Result =
    meta.analysis

  val members: Seq[Class] =
    if (!meta.usesCompactClassRefs) Nil
    else {
      def cls(name: nir.Global) = meta.analysis.infos(name).asInstanceOf[Class]
      val wellKnown = Seq(
        cls(nir.Rt.Class.name),
        cls(ClassBase.CharArrayName),
        cls(nir.Rt.StringName)
      )
      val constantModules = meta.classes
        .filter(cls => cls.isModule && cls.allocated && cls.isConstantModule)
        .filterNot(wellKnown.contains)
        .sortBy(_.name.mangle)
      wellKnown ++ constantModules
    }

  lazy val layout: nir.Type.StructValue =
    nir.Type.StructValue(nir.Type.Long +: members.map(meta.rtti(_).struct))

  lazy val value: nir.Val.StructValue =
    nir.Val.StructValue(nir.Val.Long(0L) +: members.map(meta.rtti(_).value))

  private lazy val offsets: Map[nir.Global, Long] = {
    val positions = MemoryLayout(layout.tys).tys.tail.map(_.offset)
    members
      .map(cls => meta.rtti(cls).name: nir.Global)
      .zip(positions)
      .toMap
  }

  /** Offset in the block of the RTTI named `name`, if it is stored there */
  def offsetOf(rttiName: nir.Global): Option[Long] =
    if (members.isEmpty) None else offsets.get(rttiName)

  def contains(cls: Class): Boolean = offsetOf(meta.rtti(cls).name).isDefined

  /** Header word of a statically allocated instance of `cls` */
  def headerWord(cls: Class): nir.Val =
    offsetOf(meta.rtti(cls).name) match {
      case Some(offset) => nir.Val.Long(ClassReference.headerWord(offset))
      case None         =>
        throw new build.BuildException(
          s"Instances of ${cls.name.id} cannot be allocated statically: " +
            s"its RTTI is not a part of ${ClassReference.BaseName.sig.unmangled}"
        )
    }

  def defn: nir.Defn.Var =
    meta.globalSections.define(
      GlobalSections.ClassInfo,
      nir.Defn.Var(nir.Attrs.None, ClassReference.BaseName, layout, value)(
        nir.SourcePosition.NoPosition
      )
    )
}

private[codegen] object ClassBase {
  val CharArrayName: nir.Global.Top =
    nir.Global.Top("scala.scalanative.runtime.CharArray")
}
