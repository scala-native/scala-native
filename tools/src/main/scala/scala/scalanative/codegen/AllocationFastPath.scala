package scala.scalanative
package codegen

import scala.scalanative.build.{GC, Mode}

/** Bump allocation of Immix and Commix generated inline, keep in sync with
 *  gc/immix_commix/AllocationFastPath.h. The mutator thread starts with its
 *  allocator, the bytemap has a byte for each 16 bytes of the heap.
 */
private[codegen] object AllocationFastPath {
  val CurrentMutatorThreadName = Extern("currentMutatorThread")
  val CurrentMutatorThread =
    nir.Val.Global(CurrentMutatorThreadName, nir.Type.Ptr)

  // The address of a thread-local, LLVM hoists it like a load of a constant
  val ThreadLocalAddressName = Extern("llvm.threadlocal.address.p0")
  val ThreadLocalAddress = nir.Val.Global(ThreadLocalAddressName, nir.Type.Ptr)
  val ThreadLocalAddressSig = nir.Type.Function(Seq(nir.Type.Ptr), nir.Type.Ptr)

  // Prefetch for reading with high locality, as the C fast path
  val PrefetchName = Extern("llvm.prefetch.p0")
  val Prefetch = nir.Val.Global(PrefetchName, nir.Type.Ptr)
  val PrefetchSig = nir.Type.Function(
    Seq(nir.Type.Ptr, nir.Type.Int, nir.Type.Int, nir.Type.Int),
    nir.Type.Unit
  )

  final val BytemapOffset = 0
  final val CursorOffset = 8
  final val LimitOffset = 16
  final val BytemapDataOffset = 24
  final val AlignmentShift = 4
  final val Alignment = 1 << AlignmentShift
  final val Allocated: Byte = 2
  final val PrefetchDistance = 36 * 8
  final val MaxSize = Lower.LARGE_OBJECT_MIN_SIZE

  /** Declarations of what the fast path uses, LLVM 15 has no
   *  `llvm.threadlocal.address`
   */
  def injects: Seq[nir.Defn] = {
    implicit val pos: nir.SourcePosition = nir.SourcePosition.NoPosition
    val extern = nir.Attrs.None.withIsExtern(true)
    Seq(
      nir.Defn
        .Var(extern, CurrentMutatorThreadName, nir.Type.Ptr, nir.Val.Null),
      nir.Defn.Declare(extern, ThreadLocalAddressName, ThreadLocalAddressSig),
      nir.Defn.Declare(extern, PrefetchName, PrefetchSig)
    )
  }

  def alignedSize(size: Long): Long = (size + Alignment - 1) & -Alignment

  /** Programs that suspend continuations with multithreading keep the call: a
   *  resumed frame can run on another thread than the one it read the
   *  thread-local from.
   */
  def isUsed(meta: Metadata): Boolean = {
    val config = meta.config
    val usesContinuations = meta.analysis.preprocessorDefinitions
      .exists(_.name.startsWith("__SCALANATIVE_DELIMCC_"))
    (config.gc == GC.Immix || config.gc == GC.Commix) &&
      !meta.platform.is32Bit &&
      config.mode != Mode.Debug &&
      (!meta.platform.isMultithreadingEnabled ||
      !usesContinuations && build.Discover.hasThreadLocalAddress(config)) &&
      !config.compileOptions.contains("-DGC_ASSERTIONS")
  }
}
