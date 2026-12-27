// scalafmt: { maxColumn = 120 }
package scala.scalanative
package codegen

import scala.collection.mutable

import scala.scalanative.build.{Discover, GC, Mode, NativeConfig}
import scala.scalanative.linker.{ClassRef, ReachabilityAnalysis}
import scala.scalanative.nir.ControlFlow.{Block, Graph}

/** Bump allocation of Immix and Commix generated inline. The mutator thread starts with its allocator, the metadata of
 *  an object is a byte at its address / 16 from a base. The build passes the layout to the GC, which checks it, see
 *  gc/immix_commix/AllocationFastPath.h.
 */
private[scalanative] object AllocationFastPath {
  val CurrentMutatorThreadName = Extern("currentMutatorThread")
  private val CurrentMutatorThread = nir.Val.Global(CurrentMutatorThreadName, nir.Type.Ptr)

  // The address of a thread-local, LLVM hoists it like a load of a constant
  private val ThreadLocalAddressName = Extern("llvm.threadlocal.address.p0")
  private val ThreadLocalAddress = nir.Val.Global(ThreadLocalAddressName, nir.Type.Ptr)
  private val ThreadLocalAddressSig = nir.Type.Function(Seq(nir.Type.Ptr), nir.Type.Ptr)

  // As the C fast path, prefetch the memory after the object
  private val PrefetchName = Extern("llvm.prefetch.p0")
  private val Prefetch = nir.Val.Global(PrefetchName, nir.Type.Ptr)
  private val PrefetchSig =
    nir.Type.Function(Seq(nir.Type.Ptr, nir.Type.Int, nir.Type.Int, nir.Type.Int), nir.Type.Unit)

  // The fast path is likely, as UNLIKELY marks the slow one in C
  private val ExpectName = Extern("llvm.expect.i1")
  private val Expect = nir.Val.Global(ExpectName, nir.Type.Ptr)
  private val ExpectSig = nir.Type.Function(Seq(nir.Type.Bool, nir.Type.Bool), nir.Type.Bool)

  private final val AllocatorOffset = 0
  private final val ObjectMetaBaseOffset = 0
  private final val CursorOffset = 8
  private final val LimitOffset = 16
  private final val AlignmentShift = 4
  private final val Alignment = 1 << AlignmentShift
  private final val Allocated = 2
  private final val PrefetchDistance = 36 * 8
  private final val MaxSize = Lower.LARGE_OBJECT_MIN_SIZE

  private final val CDefine = "SCALANATIVE_INLINE_ALLOC"

  /** What the generated code relies on, the GC checks each value */
  private val layout = Seq(
    "MUTATOR_THREAD_ALLOCATOR" -> AllocatorOffset,
    "ALLOCATOR_OBJECT_META_BASE" -> ObjectMetaBaseOffset,
    "ALLOCATOR_CURSOR" -> CursorOffset,
    "ALLOCATOR_LIMIT" -> LimitOffset,
    "ALIGNMENT" -> Alignment,
    "OBJECT_ALLOCATED" -> Allocated,
    "MAX_SIZE" -> MaxSize
  )

  /** release-fast and release-full builds with Immix or Commix on 64-bit targets, unless the GC checks its allocations
   *  (release-size keeps the call: the fast path adds about 100 bytes to each allocation). Programs that suspend
   *  continuations with multithreading keep the call: a resumed frame can run on another thread than the one it read
   *  the thread-local from.
   */
  def isUsed(config: NativeConfig, analysis: ReachabilityAnalysis.Result): Boolean = {
    def threadLocalIsSafe =
      !config.multithreadingSupport ||
        !analysis.usesContinuations && Discover.features.threadLocalAddress(config).isAvailable
    (config.gc == GC.Immix || config.gc == GC.Commix) &&
      !config.is32BitPlatform &&
      (config.mode == Mode.ReleaseFast || config.mode == Mode.ReleaseFull) &&
      !assertsAllocations(config.compileOptions ++ config.cOptions) &&
      threadLocalIsSafe
  }

  // -DGC_ASSERTIONS[=value], also split as -D GC_ASSERTIONS
  private def assertsAllocations(options: Seq[String]): Boolean = {
    def isAssertions(define: String) = define == "GC_ASSERTIONS" || define.startsWith("GC_ASSERTIONS=")
    options.exists(o => o.startsWith("-D") && isAssertions(o.drop(2))) ||
      options.zip(options.drop(1)).exists { case (flag, define) => flag == "-D" && isAssertions(define) }
  }

  def compileOptions(config: NativeConfig, analysis: ReachabilityAnalysis.Result): Seq[String] =
    if (!isUsed(config, analysis)) Nil
    else s"-D$CDefine" +: layout.map { case (name, value) => s"-D${CDefine}_$name=$value" }

  /** Declarations of what the fast path uses */
  def injects(implicit meta: Metadata): Seq[nir.Defn] = {
    implicit val pos: nir.SourcePosition = nir.SourcePosition.NoPosition
    val extern = nir.Attrs.None.withIsExtern(true)
    val threadLocalAddress =
      if (meta.platform.isMultithreadingEnabled)
        Seq(nir.Defn.Declare(extern, ThreadLocalAddressName, ThreadLocalAddressSig))
      else Nil
    Seq(
      nir.Defn.Var(extern, CurrentMutatorThreadName, nir.Type.Ptr, nir.Val.Null),
      nir.Defn.Declare(extern, PrefetchName, PrefetchSig),
      nir.Defn.Declare(extern, ExpectName, ExpectSig)
    ) ++ threadLocalAddress
  }

  private val none = nir.Next.None

  /** Blocks of a method where an allocation keeps the call, as speed does not pay for the size of the fast path:
   *    - all paths from the block end with a throw, most allocate the exception and its message
   *    - the block runs once: initialization of a module or a class, outside of loops
   */
  final class ColdBlocks(defn: nir.Defn.Define, graph: Graph)(implicit analysis: ReachabilityAnalysis.Result) {
    def contains(block: Block): Boolean = neverReturns.contains(block) || (isInitializer && !isInLoop(block))

    private def isUnwind(edge: nir.ControlFlow.Edge) = edge.next.isInstanceOf[nir.Next.Unwind]

    // Computed for methods that allocate only
    private lazy val neverReturns: collection.Set[Block] = {
      val found = mutable.HashSet.empty[Block]
      var todo = graph.all
        .filter(_.insts.last match {
          case _: nir.Inst.Throw | _: nir.Inst.Unreachable => true
          case _                                           => false
        })
        .toList
      found ++= todo
      while (todo.nonEmpty) {
        val block = todo.head
        todo = todo.tail
        block.inEdges.foreach { edge =>
          val pred = edge.from
          if (!isUnwind(edge) && !found(pred) && pred.outEdges.forall(e => isUnwind(e) || found(e.to))) {
            found += pred
            todo ::= pred
          }
        }
      }
      found
    }

    private lazy val isInitializer = defn.name match {
      case nir.Global.Member(ClassRef(cls), sig) => sig.isClinit || (cls.isModule && sig.isCtor)
      case _                                     => false
    }

    private def isInLoop(block: Block): Boolean = {
      val visited = mutable.HashSet.empty[Block]
      var todo = block.succ.toList
      while (todo.nonEmpty && !visited(block)) {
        val next = todo.head
        todo = todo.tail
        if (visited.add(next)) next.succ.foreach(todo ::= _)
      }
      visited(block)
    }
  }

  /** Binds `n` to `bytes` of zeroed memory from the allocator of the current mutator thread, as Allocator_Alloc, `init`
   *  writes the header. A size that does not fit or is large calls `slowPath`.
   */
  def genAlloc(
      buf: nir.InstructionBuilder,
      fresh: nir.Fresh,
      n: nir.Local,
      ty: nir.Type.RefKind,
      bytes: nir.Val,
      slowPath: nir.Op,
      unwind: nir.Next
  )(init: nir.Val => Unit)(implicit meta: Metadata, srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Unit = {
    def field(base: nir.Val, offset: Long) =
      if (offset == 0) base else buf.elem(nir.Type.Byte, base, Seq(nir.Val.Long(offset)), none)

    def bump(size: nir.Val, small: nir.Val): Unit = {
      val fastL, slowL, joinL = fresh()
      val mutatorThread =
        if (meta.platform.isMultithreadingEnabled)
          buf.call(ThreadLocalAddressSig, ThreadLocalAddress, Seq(CurrentMutatorThread), none)
        else CurrentMutatorThread
      val allocator = buf.load(nir.Type.Ptr, field(mutatorThread, AllocatorOffset), none)
      val cursorField = field(allocator, CursorOffset)
      /* The collector clears the allocator of a thread stopped at a safepoint poll, which LLVM sees as touching no
       * memory: atomic loads keep it from reusing a cursor or limit read before the poll. They also keep it from
       * loading both as a pair, which would overlap the store of the previous allocation and wait for it.
       */
      val start = buf.load(nir.Type.Ptr, cursorField, none, Some(nir.MemoryOrder.Monotonic))
      val limit = buf.load(nir.Type.Ptr, field(allocator, LimitOffset), none, Some(nir.MemoryOrder.Monotonic))
      // Without a block both are null, no size fits
      val end = buf.elem(nir.Type.Byte, start, Seq(size), none)
      val inLimit = buf.comp(nir.Comp.Ule, nir.Type.Ptr, end, limit, none)
      val fits = if (small == nir.Val.True) inLimit else buf.bin(nir.Bin.And, nir.Type.Bool, small, inLimit, none)
      val likely = buf.call(ExpectSig, Expect, Seq(fits, nir.Val.True), none)
      buf.branch(likely, nir.Next(fastL), nir.Next(slowL))

      buf.label(fastL)
      buf.store(nir.Type.Ptr, cursorField, end, none)
      val objectMetaBase = buf.load(nir.Type.Ptr, field(allocator, ObjectMetaBaseOffset), none)
      val address = buf.conv(nir.Conv.Ptrtoint, nir.Type.Long, start, none)
      val index = buf.bin(nir.Bin.Lshr, nir.Type.Long, address, nir.Val.Long(AlignmentShift), none)
      val objectMeta = buf.elem(nir.Type.Byte, objectMetaBase, Seq(index), none)
      buf.store(nir.Type.Byte, objectMeta, nir.Val.Byte(Allocated.toByte), none)
      // Prefetch for reading, high locality, data
      val ahead = field(start, PrefetchDistance)
      buf.call(PrefetchSig, Prefetch, Seq(ahead, nir.Val.Int(0), nir.Val.Int(3), nir.Val.Int(1)), none)
      init(start)
      buf.jump(joinL, Seq(buf.conv(nir.Conv.Bitcast, ty, start, none)))

      buf.label(slowL)
      buf.jump(joinL, Seq(buf.let(slowPath, unwind)))
      buf.label(joinL, Seq(nir.Val.Local(n, ty)))
    }

    bytes match {
      case nir.Val.Size(bytes) =>
        val size = MemoryLayout.align(bytes, Alignment)
        if (size < MaxSize) bump(nir.Val.Size(size), nir.Val.True)
        else buf.let(n, slowPath, unwind)
      case _ =>
        val unaligned = buf.bin(nir.Bin.Iadd, nir.Type.Size, bytes, nir.Val.Size(Alignment - 1), none)
        val size = buf.bin(nir.Bin.And, nir.Type.Size, unaligned, nir.Val.Size(-Alignment), none)
        bump(size, buf.comp(nir.Comp.Ult, nir.Type.Size, size, nir.Val.Size(MaxSize), none))
    }
  }
}
