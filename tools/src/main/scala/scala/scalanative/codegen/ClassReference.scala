package scala.scalanative
package codegen

import scalanative.linker.Class

/** The encoding of the class in the first word of an object header.
 *
 *  On 64-bit targets the word is a 64-bit integer. The bits from `Shift` up
 *  hold the class reference: the signed offset in bytes from the symbol
 *  `BaseName` to the class RTTI. The bits below `Shift` hold the lock word if
 *  the header is compact, see `usesCompactHeaders`, and are zero otherwise. On
 *  32-bit targets the word is a pointer to the RTTI.
 *
 *  The C runtime gets `Shift` as `CDefine`, see objectHeader.h.
 *  ScalaNativeLLDBFormatter.py has a copy of the encoding.
 */
private[scalanative] object ClassReference {

  /** First bit of the class reference in the header word */
  final val Shift = 32

  /** Offset in bytes of the class reference, an Int, in the header word. The
   *  word is little-endian, see objectHeader.h
   */
  final val ReferenceOffset = Shift / 8L

  final val CDefine = "SCALANATIVE_COMPACT_CLASS_REF_SHIFT"

  /** The symbol that class references are relative to, see `ClassBase` */
  val BaseName: nir.Global.Member = Extern("__scalanative_class_base")
  val Base: nir.Val.Global = nir.Val.Global(BaseName, nir.Type.Ptr)

  def isUsed(config: build.NativeConfig): Boolean =
    !config.is32BitPlatform && isEnabled

  /** For internal use and benchmarks only. Set this system property to `false`
   *  in the JVM that runs the build to use RTTI pointers on 64-bit targets.
   */
  def isEnabled: Boolean =
    internalSwitch("scalanative.internal.compactClassReferences")

  final val CompactHeaderCDefine = "SCALANATIVE_COMPACT_OBJECT_HEADER"

  /** The header is a single word, its lower half is the lock word. It stays
   *  zero in programs without multithreading.
   */
  def usesCompactHeaders(config: build.NativeConfig): Boolean =
    isUsed(config) && isCompactHeaderEnabled

  /** For internal use and benchmarks only, see `isEnabled`: `false` keeps the
   *  lock word in a word of its own, if the program has multithreading.
   */
  def isCompactHeaderEnabled: Boolean =
    internalSwitch("scalanative.internal.compactObjectHeaders")

  /** The switches that change the layout, for the checksums of a build */
  def switches: Seq[Boolean] = Seq(isEnabled, isCompactHeaderEnabled)

  private def internalSwitch(property: String): Boolean = sys.props
    .get(property)
    .flatMap(build.BooleanOption.tryParse(_).toOption)
    .getOrElse(true)

  def compileOptions(config: build.NativeConfig): Seq[String] =
    (if (isUsed(config)) Seq(s"-D$CDefine=$Shift") else Nil) ++
      (if (usesCompactHeaders(config)) Seq(s"-D$CompactHeaderCDefine") else Nil)

  /** A class reference can address RTTI up to 2 GB from the base. All RTTI is
   *  in one section, thus the total size of the RTTI is a safe limit.
   */
  def checkRange(totalRttiSize: Long): Unit = {
    // Not expected in practice. The unit tests of this repository have
    // 24,800 classes and traits and 4.2 MB of RTTI: 168 bytes for each. The
    // limit is then 12.8 million classes, 500 times as many. A program of that
    // size would have 24 GB of machine code.
    if (totalRttiSize > MaxSpan)
      throw new build.BuildException(
        s"The metadata of the classes of the program takes $totalRttiSize " +
          s"bytes, a class reference in an object header can address $MaxSpan"
      )
  }

  private final val MaxSpan = Int.MaxValue.toLong - 4096

  /** The header word for a class with RTTI at `offset` bytes from the base */
  def headerWord(offset: Long): Long = {
    require(
      offset == offset.toInt && (offset & 7) == 0,
      s"Invalid offset of a class from $BaseName: $offset"
    )
    offset << Shift
  }
}

/** The block of static data that class references are relative to.
 *
 *  The header of a statically allocated object must be a constant of the object
 *  file. Object files cannot hold the difference of two symbols from other
 *  object files. Thus the RTTI of the classes of such objects is stored in this
 *  block, and the class reference is the offset in the block.
 *
 *  The block starts with a zero word, so that a zeroed header is not a class
 *  reference. Then it holds the RTTI of java.lang.Class, CharArray, ByteArray
 *  and java.lang.String, of the classes of cached boxes, then the RTTI of
 *  constant modules and of lambdas allocated statically or on the stack.
 */
private[codegen] final class ClassBase(implicit meta: Metadata) {
  import meta.platform

  private implicit def analysis: linker.ReachabilityAnalysis.Result =
    meta.analysis

  val members: Seq[Class] =
    if (!meta.usesCompactClassRefs) Nil
    else {
      def cls(name: nir.Global) = meta.analysis.infos(name).asInstanceOf[Class]
      // First: all compilation units use their offsets. The offsets must not
      // change with the set of constant modules.
      val wellKnown = Seq(
        cls(nir.Rt.Class.name),
        cls(Lower.CharArrayName),
        cls(Lower.ByteArrayName),
        cls(nir.Rt.StringName)
      )
      val boxes = meta.boxCaches.map(_._1)
      val constantModules = meta.classes
        .filter(cls => cls.isModule && cls.allocated && cls.isConstantModule)
        .filterNot(wellKnown.contains)
        .sortBy(_.name.mangle)
      val lambdas = (meta.constantLambdas.iterator.map(_._3) ++
        meta.stackAllocatedLambdas.valuesIterator.flatMap(
          _.underlying.valuesIterator
        )).toSeq.distinct
        .map(cls => cls.name.mangle -> cls)
        .sortBy(_._1)
        .map(_._2)
      wellKnown ++ boxes ++ constantModules ++ lambdas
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

  /** The offset of the RTTI in the block, if the block contains it */
  def offsetOf(rttiName: nir.Global): Option[Long] =
    offsets.get(rttiName)

  def headerWord(cls: Class): nir.Val =
    offsetOf(meta.rtti(cls).name) match {
      case Some(offset) => nir.Val.Long(ClassReference.headerWord(offset))
      case None         =>
        throw new build.BuildException(
          s"Instances of ${cls.name.id} cannot be allocated statically: " +
            s"its RTTI is not a part of ${ClassReference.BaseName.sig.unmangled}"
        )
    }

  /** Has no source position, as the RTTI stored here, see Generate. This keeps
   *  them in the same compilation unit.
   */
  def defn: nir.Defn.Var =
    meta.globalSections.define(
      GlobalSections.ClassInfo,
      nir.Defn.Var(nir.Attrs.None, ClassReference.BaseName, layout, value)(
        nir.SourcePosition.NoPosition
      )
    )
}
