package scala.scalanative
package codegen

import scala.scalanative.build.{GC, Mode, NativeConfig}
import scala.scalanative.linker.ReachabilityAnalysis

/** Bump allocation of Immix and Commix generated inline. The mutator thread
 *  starts with its allocator, the bytemap has a byte for each 16 bytes of the
 *  heap. The build passes the layout to the GC, which checks it, see
 *  gc/immix_commix/AllocationFastPath.h.
 */
private[scalanative] object AllocationFastPath {
  val CurrentMutatorThreadName = Extern("currentMutatorThread")
  val CurrentMutatorThread =
    nir.Val.Global(CurrentMutatorThreadName, nir.Type.Ptr)

  // The address of a thread-local, LLVM hoists it like a load of a constant
  private val ThreadLocalAddressName = Extern("llvm.threadlocal.address.p0")
  private val ThreadLocalAddress =
    nir.Val.Global(ThreadLocalAddressName, nir.Type.Ptr)
  private val ThreadLocalAddressSig =
    nir.Type.Function(Seq(nir.Type.Ptr), nir.Type.Ptr)

  // Prefetch for reading with high locality, as the C fast path
  private val PrefetchName = Extern("llvm.prefetch.p0")
  private val Prefetch = nir.Val.Global(PrefetchName, nir.Type.Ptr)
  private val PrefetchSig = nir.Type.Function(
    Seq(nir.Type.Ptr, nir.Type.Int, nir.Type.Int, nir.Type.Int),
    nir.Type.Unit
  )

  // The fast path is likely, as UNLIKELY marks the slow one in C
  private val ExpectName = Extern("llvm.expect.i1")
  private val Expect = nir.Val.Global(ExpectName, nir.Type.Ptr)
  private val ExpectSig =
    nir.Type.Function(Seq(nir.Type.Bool, nir.Type.Bool), nir.Type.Bool)

  private final val AllocatorOffset = 0
  private final val BytemapOffset = 0
  private final val CursorOffset = 8
  private final val LimitOffset = 16
  private final val HeapStartOffset = 0
  private final val BytemapDataOffset = 24
  private final val AlignmentShift = 4
  private final val Alignment = 1 << AlignmentShift
  private final val Allocated = 2
  private final val PrefetchDistance = 36 * 8
  private final val MaxSize = Lower.LARGE_OBJECT_MIN_SIZE

  final val CDefine = "SCALANATIVE_INLINE_ALLOC"

  /** What the generated code relies on, the GC checks each value */
  private def layout = Seq(
    "MUTATOR_THREAD_ALLOCATOR" -> AllocatorOffset,
    "ALLOCATOR_BYTEMAP" -> BytemapOffset,
    "ALLOCATOR_CURSOR" -> CursorOffset,
    "ALLOCATOR_LIMIT" -> LimitOffset,
    "BYTEMAP_FIRST_ADDRESS" -> HeapStartOffset,
    "BYTEMAP_DATA" -> BytemapDataOffset,
    "ALIGNMENT" -> Alignment,
    "OBJECT_ALLOCATED" -> Allocated,
    "MAX_SIZE" -> MaxSize
  )

  /** Programs that suspend continuations with multithreading keep the call: a
   *  resumed frame can run on another thread than the one it read the
   *  thread-local from.
   */
  def isUsed(config: NativeConfig, analysis: ReachabilityAnalysis.Result) =
    (config.gc == GC.Immix || config.gc == GC.Commix) &&
      !config.is32BitPlatform &&
      config.mode != Mode.Debug &&
      (!config.multithreadingSupport ||
      !analysis.usesContinuations && build.Discover.hasThreadLocalAddress(
        config
      )) &&
      !config.compileOptions.contains("-DGC_ASSERTIONS")

  def compileOptions(
      config: NativeConfig,
      analysis: ReachabilityAnalysis.Result
  ): Seq[String] =
    if (!isUsed(config, analysis)) Nil
    else
      s"-D$CDefine" +: layout.map {
        case (name, value) => s"-D${CDefine}_$name=$value"
      }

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
      nir.Defn.Declare(extern, PrefetchName, PrefetchSig),
      nir.Defn.Declare(extern, ExpectName, ExpectSig)
    )
  }

  /** Binds `n` to `bytes` of zeroed memory from the allocator of the current
   *  mutator thread, as Allocator_Alloc, `init` writes the header. A size that
   *  does not fit or is large calls `slowPath`.
   */
  def genAlloc(
      buf: nir.InstructionBuilder,
      fresh: nir.Fresh,
      n: nir.Local,
      ty: nir.Type.RefKind,
      bytes: nir.Val,
      slowPath: nir.Op,
      unwind: nir.Next
  )(init: nir.Val => Unit)(implicit
      meta: Metadata,
      srcPosition: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): Unit = {
    val none = nir.Next.None
    val (size, small) = bytes match {
      case nir.Val.Size(bytes) =>
        val size = (bytes + Alignment - 1) & -Alignment
        (nir.Val.Size(size), nir.Val.Bool(size < MaxSize))
      case _ =>
        val unaligned = buf.bin(
          nir.Bin.Iadd,
          nir.Type.Size,
          bytes,
          nir.Val.Size(Alignment - 1),
          none
        )
        val size = buf.bin(
          nir.Bin.And,
          nir.Type.Size,
          unaligned,
          nir.Val.Size(-Alignment),
          none
        )
        val small =
          buf.comp(
            nir.Comp.Ult,
            nir.Type.Size,
            size,
            nir.Val.Size(MaxSize),
            none
          )
        (size, small)
    }
    if (small == nir.Val.False) buf.let(n, slowPath, unwind)
    else bump(buf, fresh, n, ty, size, small, slowPath, unwind)(init)
  }

  private def bump(
      buf: nir.InstructionBuilder,
      fresh: nir.Fresh,
      n: nir.Local,
      ty: nir.Type.RefKind,
      size: nir.Val,
      small: nir.Val,
      slowPath: nir.Op,
      unwind: nir.Next
  )(init: nir.Val => Unit)(implicit
      meta: Metadata,
      srcPosition: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): Unit = {
    val none = nir.Next.None
    def field(base: nir.Val, offset: Long) =
      if (offset == 0) base
      else buf.elem(nir.Type.Byte, base, Seq(nir.Val.Long(offset)), none)
    def address(ptr: nir.Val) =
      buf.conv(nir.Conv.Ptrtoint, nir.Type.Long, ptr, none)
    def and(a: nir.Val, b: nir.Val) =
      buf.bin(nir.Bin.And, nir.Type.Bool, a, b, none)

    val limitL, fastL, slowL, joinL = fresh()
    def branchIfLikely(cond: nir.Val, thenL: nir.Local) = {
      val likely = buf.call(ExpectSig, Expect, Seq(cond, nir.Val.True), none)
      buf.branch(likely, nir.Next(thenL), nir.Next(slowL))
    }
    val mutatorThread =
      if (!meta.platform.isMultithreadingEnabled) CurrentMutatorThread
      else
        buf.call(
          ThreadLocalAddressSig,
          ThreadLocalAddress,
          Seq(CurrentMutatorThread),
          none
        )
    val allocator =
      buf.load(nir.Type.Ptr, field(mutatorThread, AllocatorOffset), none)
    val cursorField = field(allocator, CursorOffset)
    val start = buf.load(nir.Type.Ptr, cursorField, none)
    val hasBlock =
      buf.comp(nir.Comp.Ine, nir.Type.Ptr, start, nir.Val.Null, none)
    branchIfLikely(and(small, hasBlock), limitL)

    /* The limit is loaded after the branch, as in C: one load pair with the
     * cursor would overlap the store of the previous allocation and wait for
     * it instead of forwarding it.
     */
    buf.label(limitL)
    val end = buf.elem(nir.Type.Byte, start, Seq(size), none)
    val limit = buf.load(nir.Type.Ptr, field(allocator, LimitOffset), none)
    branchIfLikely(
      buf.comp(nir.Comp.Ule, nir.Type.Ptr, end, limit, none),
      fastL
    )

    buf.label(fastL)
    buf.store(nir.Type.Ptr, cursorField, end, none)
    val bytemap =
      buf.load(nir.Type.Ptr, field(allocator, BytemapOffset), none)
    val heapStart =
      buf.load(nir.Type.Ptr, field(bytemap, HeapStartOffset), none)
    val offset = buf.bin(
      nir.Bin.Isub,
      nir.Type.Long,
      address(start),
      address(heapStart),
      none
    )
    val index = buf.bin(
      nir.Bin.Lshr,
      nir.Type.Long,
      offset,
      nir.Val.Long(AlignmentShift),
      none
    )
    val objectMeta =
      buf.elem(
        nir.Type.Byte,
        field(bytemap, BytemapDataOffset),
        Seq(index),
        none
      )
    buf.store(nir.Type.Byte, objectMeta, nir.Val.Byte(Allocated.toByte), none)
    buf.call(
      PrefetchSig,
      Prefetch,
      Seq(
        field(start, PrefetchDistance),
        nir.Val.Int(0),
        nir.Val.Int(3),
        nir.Val.Int(1)
      ),
      none
    )
    init(start)
    buf.jump(joinL, Seq(buf.conv(nir.Conv.Bitcast, ty, start, none)))

    buf.label(slowL)
    buf.jump(joinL, Seq(buf.let(slowPath, unwind)))
    buf.label(joinL, Seq(nir.Val.Local(n, ty)))
  }
}
