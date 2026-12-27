package scala.scalanative
package interflow

import scala.collection.immutable.HashMap
import scala.collection.mutable

import scalanative.codegen.{JavaStrings, Lower}
import scalanative.linker._
import scalanative.util.unreachable

/** @param inOuterRegion
 *    this is a state of a callee inlined at an instruction with a handler,
 *    either in its direct caller or further up
 *  @param blockFresh
 *    names the blocks of the method being optimized
 */
private[interflow] final class State(
    val blockId: nir.Local,
    val inOuterRegion: Boolean,
    blockFresh: nir.Fresh,
    var heap: mutable.LongMap[Instance],
    var locals: LocalsMap,
    var localNames: mutable.OpenHashMap[nir.Local, String],
    var virtualNames: mutable.LongMap[String]
)(preserveDebugInfo: Boolean) {

  /** A state with no values yet. */
  def this(blockId: nir.Local, inOuterRegion: Boolean, blockFresh: nir.Fresh)(
      preserveDebugInfo: Boolean
  ) = this(
    blockId,
    inOuterRegion,
    blockFresh,
    mutable.LongMap.empty[Instance],
    LocalsMap.empty,
    if (preserveDebugInfo) mutable.OpenHashMap.empty[nir.Local, String]
    else null,
    if (preserveDebugInfo) mutable.LongMap.empty[String] else null
  )(preserveDebugInfo)

  var fresh = nir.Fresh(blockId.id)
  /* A state is copied for every block and every unwind site, so the cost of
   * a copy matters most. The heap and the locals are copied. The delayed and
   * the emitted operations only grow, in persistent maps that copies share.
   *
   * The names, kept when debug information is preserved, are only added to:
   * the copy for an unwind site shares the maps of its block, as copying them
   * per site made the optimizer quadratic in the size of a try region.
   */
  var delayed: HashMap[nir.Op, nir.Val] = HashMap.empty
  var emitted: HashMap[nir.Op, nir.Val.Local] = HashMap.empty
  var emit = new nir.InstructionBuilder()(fresh)
  // The first class test of the polymorphic-inline type switches emitted into
  // this state, by receiver and class: back-to-back virtual calls on the same
  // receiver share it.
  var classTests: HashMap[(nir.Val, nir.Global), nir.Val] = HashMap.empty

  /* Exception handling context, see [[UnwindSite]].
   *
   * `handler` is the handler of the instruction being evaluated,
   * `nir.Next.None` if it has none. Eval sets it for every instruction and
   * clears it when it is done with the block, so that what is emitted when
   * states are merged has no handler. An instruction that may throw is
   * emitted with an unwind edge if it has a handler here or in a caller, and
   * `sites` collects those edges.
   */
  var handler: nir.Next = nir.Next.None
  // Most states have none
  private var ownSites: mutable.ListBuffer[UnwindSite] = _
  def sites: Iterable[UnwindSite] = if (ownSites == null) Nil else ownSites
  def addSite(site: UnwindSite): Unit = {
    if (ownSites == null) ownSites = mutable.ListBuffer.empty
    ownSites += site
  }
  def inTryRegion: Boolean = (handler ne nir.Next.None) || inOuterRegion

  private def alloc(
      kind: Kind,
      cls: Class,
      values: Array[nir.Val],
      zone: Option[nir.Val]
  )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): Addr = {
    val addr = fresh().id
    heap(addr) = VirtualInstance(kind, cls, values, zone)
    addr
  }
  def allocClass(cls: Class, zone: Option[nir.Val])(implicit
      srcPosition: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): Addr = {
    val fields = cls.fields.map(fld => nir.Val.Zero(fld.ty).canonicalize)
    alloc(ClassKind, cls, fields.toArray[nir.Val], zone)
  }
  private def fieldIndex(name: nir.Global.Member)(implicit
      analysis: ReachabilityAnalysis.Result
  ): Int = analysis.infos(name).asInstanceOf[Field].index

  def allocLambda(
      cls: Class,
      desc: nir.LambdaDescriptor,
      impl: nir.Val.Global,
      captures: Seq[nir.Val]
  )(implicit
      analysis: ReachabilityAnalysis.Result,
      srcPosition: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): Addr = {
    val values =
      cls.fields.map(fld => nir.Val.Zero(fld.ty).canonicalize).toArray[nir.Val]
    if (LambdaClasses.usesImplField(cls))
      values(fieldIndex(desc.implField)) = impl
    desc.captureFields.zip(captures).foreach {
      case (fld, value) => values(fieldIndex(fld)) = value
    }
    alloc(LambdaKind, cls, values, zone = None)
  }
  def allocArray(elemty: nir.Type, count: Int, zone: Option[nir.Val])(implicit
      analysis: ReachabilityAnalysis.Result,
      srcPosition: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): Addr = {
    val zero = nir.Val.Zero(elemty).canonicalize
    val values = Array.fill[nir.Val](count)(zero)
    alloc(ArrayKind, arrayClass(elemty), values, zone)
  }
  private def arrayClass(elemty: nir.Type)(implicit
      analysis: ReachabilityAnalysis.Result
  ): Class =
    analysis.infos(nir.Type.arrayClassName(elemty)).asInstanceOf[Class]
  def allocBox(boxname: nir.Global, value: nir.Val)(implicit
      analysis: ReachabilityAnalysis.Result,
      srcPosition: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): Addr = {
    val boxcls = analysis.infos(boxname).asInstanceOf[Class]
    alloc(BoxKind, boxcls, Array(value), zone = None)
  }
  def allocString(value: String)(implicit
      analysis: ReachabilityAnalysis.Result,
      srcPosition: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): Addr = {
    // Compact strings: Latin1 content is stored one byte per char
    val latin1 = JavaStrings.isLatin1(value)
    val elemty = if (latin1) nir.Type.Byte else nir.Type.Char
    val values = new Array[nir.Val](nir.Rt.jlStringFields.length)
    values(analysis.StringOffsetField.index) = nir.Val.Int(0)
    values(analysis.StringCountField.index) = nir.Val.Int(value.length)
    values(analysis.StringCachedHashCodeField.index) =
      nir.Val.Int(JavaStrings.hashCode(value))
    values(analysis.StringCoderField.index) =
      nir.Val.Byte(JavaStrings.coder(latin1))
    val stringAddr = alloc(StringKind, analysis.StringClass, values, None)
    val chars = Array.tabulate[nir.Val](value.length) { i =>
      val c = value.charAt(i)
      if (latin1) nir.Val.Byte(c.toByte) else nir.Val.Char(c)
    }
    val charsAddr = alloc(
      LiteralArrayKind(value, stringAddr),
      arrayClass(elemty),
      chars,
      zone = None
    )
    values(analysis.StringValueField.index) = nir.Val.Virtual(charsAddr)
    stringAddr
  }
  def delay(
      op: nir.Op
  )(implicit srcPosition: nir.SourcePosition, scopeId: nir.ScopeId): nir.Val = {
    // Not `getOrElse(op, ...)`: its closure is allocated for every operation
    val known = delayed.getOrElse[nir.Val](op, null)
    if (known != null) known
    else {
      val addr = fresh().id
      heap(addr) = DelayedInstance(op)
      val value = nir.Val.Virtual(addr)
      delayed = delayed.updated(op, value)
      value
    }
  }
  def emit(
      op: nir.Op,
      idempotent: Boolean = false,
      mayThrow: Boolean = true,
      reuse: Boolean = true
  )(implicit
      srcPosition: nir.SourcePosition,
      scopeId: nir.ScopeId
  ): nir.Val.Local = {
    def let(): nir.Val.Local =
      if (mayThrow && inTryRegion && UnwindSite.mayThrow(op)) {
        emit.let(op, newUnwindSite().unwind)
      } else emit.let(op, nir.Next.None)

    if (reuse && (op.isIdempotent || idempotent)) {
      val known = emitted.getOrElse[nir.Val.Local](op, null)
      if (known != null) known
      else {
        val value = let()
        emitted = emitted.updated(op, value)
        value
      }
    } else let()
  }

  /** Records an unwind edge leaving this state at the current point. The
   *  handler will see the state as it is now.
   */
  def newUnwindSite(): UnwindSite.Unwinding = {
    val trampoline = MergeProcessor.newBlockId(blockFresh)
    val site = new UnwindSite.Unwinding(
      trampoline = trampoline,
      exc = nir.Val.Local(fresh(), nir.Rt.Throwable),
      origin =
        if (handler ne nir.Next.None) fullClone(trampoline, shareNames = true)
        else inheritableClone(trampoline),
      ownHandler = handler
    )
    addSite(site)
    site
  }

  /** Records a throw of an inlined callee, which the handler of a caller will
   *  take without unwinding. This state, the one at the end of the block that
   *  throws, is not changed afterwards.
   */
  def newThrownSite(value: nir.Val): UnwindSite.Thrown = {
    val site = new UnwindSite.Thrown(
      trampoline = MergeProcessor.newBlockId(blockFresh),
      value = value,
      origin = this
    )
    addSite(site)
    site
  }

  /** Emits an allocation or an operation that has been delayed. It gets no
   *  unwind edge: it is emitted where its value is needed, which may be under
   *  another handler than the one it was written under. A delayed operation
   *  that may throw is written outside of try regions, where Eval emits the
   *  others in place.
   *
   *  That holds for an allocation in a zone as well, which throws when the zone
   *  is closed: the handler of the region where it is first needed is not one
   *  the program would enter, and unwinding there would also create an unwind
   *  site in the middle of materialization.
   */
  def emitVirtual(
      addr: Addr
  )(
      op: nir.Op,
      idempotent: Boolean = false,
      reuse: Boolean = true
  ): nir.Val.Local = {
    val instance = heap(addr)
    import instance.{srcPosition, scopeId}

    val value = emit(op, idempotent, mayThrow = false, reuse = reuse)
    // there might be cases when virtualName for given address might be assigned to two different instances
    // It can happen when we deal with partially-evaluated instances, e.g. arrayalloc + arraystore
    // Don't emit local names for ops returning unit value
    if (preserveDebugInfo && op.resty != nir.Type.Unit) {
      virtualNames.get(addr).foreach { name =>
        this.localNames += value.id -> name
      }
    }
    value
  }

  def deref(addr: Addr): Instance = {
    heap(addr)
  }
  def derefVirtual(addr: Addr): VirtualInstance = {
    heap(addr).asInstanceOf[VirtualInstance]
  }
  def derefDelayed(addr: Addr): DelayedInstance = {
    heap(addr).asInstanceOf[DelayedInstance]
  }
  def derefEscaped(addr: Addr): EscapedInstance = {
    heap(addr).asInstanceOf[EscapedInstance]
  }
  def isVirtual(addr: Addr): Boolean = {
    heap(addr).isInstanceOf[VirtualInstance]
  }
  def isVirtual(value: nir.Val): Boolean = value match {
    case nir.Val.Virtual(addr) =>
      isVirtual(addr)
    case _ =>
      false
  }
  def isDelayed(addr: Addr): Boolean = {
    heap(addr).isInstanceOf[DelayedInstance]
  }
  def isDelayed(value: nir.Val): Boolean = value match {
    case nir.Val.Virtual(addr) =>
      isDelayed(addr)
    case _ =>
      false
  }
  def hasEscaped(addr: Addr): Boolean = {
    heap(addr).isInstanceOf[EscapedInstance]
  }
  def hasEscaped(value: nir.Val): Boolean = value match {
    case nir.Val.Virtual(addr) =>
      hasEscaped(addr)
    case _ =>
      false
  }
  def loadLocal(local: nir.Local): nir.Val = {
    locals(local)
  }
  def storeLocal(local: nir.Local, value: nir.Val): Unit = {
    locals(local) = value
  }
  def newVar(ty: nir.Type): nir.Local = {
    val local = nir.Local(-fresh().id)
    locals(local) = nir.Val.Zero(ty).canonicalize
    local
  }
  def loadVar(local: nir.Local): nir.Val = {
    assert(local.id < 0)
    locals(local)
  }
  def storeVar(local: nir.Local, value: nir.Val): Unit = {
    assert(local.id < 0)
    locals(local) = value
  }
  def inherit(other: State, roots: Seq[nir.Val]): Unit = {
    inheritHeap(other, roots)
    if (other.emitted ne emitted) emitted = emitted ++ other.emitted
    inheritNames(other)
  }

  private def inheritHeap(other: State, roots: Seq[nir.Val]): Unit = {
    // Besides what the other state reaches from the roots, it may have
    // attached new objects to one this state reaches and the other one has
    // detached from them
    val own = heapClosure(roots)
    val closure = own ++ other.heapClosure(
      roots ++ own.iterator.map(nir.Val.Virtual(_))
    )

    for {
      addr <- closure
      // Ignore keys no longer existing in other state
      obj <- other.heap.get(addr)
    } {
      val clone = obj.clone()
      clone match {
        case DelayedInstance(op) =>
          delayed = delayed.updated(op, nir.Val.Virtual(addr))
        case _ =>
          ()
      }
      heap(addr) = clone
    }
  }

  private def inheritNames(other: State): Unit =
    if (preserveDebugInfo) {
      if (localNames ne other.localNames)
        localNames.addMissing(other.localNames)
      if (virtualNames ne other.virtualNames)
        virtualNames.addMissing(other.virtualNames)
    }
  def heapClosure(roots: Seq[nir.Val]): mutable.Set[Addr] = {
    val reachable = mutable.Set.empty[Addr]

    def reachAddr(addr: Addr): Unit = {
      if (heap.contains(addr) && !reachable.contains(addr)) {
        reachable += addr
        heap(addr) match {
          case VirtualInstance(_, _, vals, zone) =>
            vals.foreach(reachVal)
            zone.foreach(reachVal)
          case EscapedInstance(value) =>
            reachVal(value)
          case DelayedInstance(op) =>
            reachOp(op)
        }
      }
    }

    def reachVal(v: nir.Val): Unit = v match {
      case nir.Val.Virtual(addr) =>
        reachAddr(addr)
      case nir.Val.ArrayValue(_, vals) =>
        vals.foreach(reachVal)
      case nir.Val.StructValue(vals) =>
        vals.foreach(reachVal)
      case _ =>
        ()
    }

    def reachOp(op: nir.Op): Unit = op match {
      case nir.Op.Call(_, v, vs)         => reachVal(v); vs.foreach(reachVal)
      case nir.Op.Load(_, v, _, _)       => reachVal(v)
      case nir.Op.Store(_, v1, v2, _, _) => reachVal(v1); reachVal(v2)
      case nir.Op.Elem(_, v, vs)         => reachVal(v); vs.foreach(reachVal)
      case nir.Op.Extract(v, _)          => reachVal(v)
      case nir.Op.Insert(v1, v2, _)      => reachVal(v1); reachVal(v2)
      case nir.Op.Stackalloc(_, v)       => reachVal(v)
      case nir.Op.Bin(_, _, v1, v2)      => reachVal(v1); reachVal(v2)
      case nir.Op.Comp(_, _, v1, v2)     => reachVal(v1); reachVal(v2)
      case nir.Op.Conv(_, _, v)          => reachVal(v)
      case nir.Op.Fence(_)               => ()
      case nir.Op.AtomicLoad(_, v1, v2)  => reachVal(v1); reachVal(v2)
      case nir.Op.AtomicStore(_, v1, v2, v3) =>
        reachVal(v1); reachVal(v2); reachVal(v3)
      case nir.Op.AtomicUpdate(_, _, v1, v2, v3) =>
        reachVal(v1); reachVal(v2); reachVal(v3)
      case nir.Op.CmpXchg(_, v1, v2, v3, _, v4, v5) =>
        reachVal(v1); reachVal(v2); reachVal(v3); reachVal(v4); reachVal(v5)
      case nir.Op.AtomicFence(v, _) => reachVal(v)

      case nir.Op.Classalloc(_, zh)        => zh.foreach(reachVal)
      case nir.Op.Fieldload(_, v, _)       => reachVal(v)
      case nir.Op.Fieldstore(_, v1, _, v2) => reachVal(v1); reachVal(v2)
      case nir.Op.Field(v, _)              => reachVal(v)
      case nir.Op.Method(v, _)             => reachVal(v)
      case nir.Op.Dynmethod(v, _)          => reachVal(v)
      case _: nir.Op.Module                => ()
      case nir.Op.As(_, v)                 => reachVal(v)
      case nir.Op.Is(_, v)                 => reachVal(v)
      case nir.Op.Copy(v)                  => reachVal(v)
      case _: nir.Op.SizeOf                => ()
      case _: nir.Op.AlignmentOf           => ()
      case nir.Op.Box(_, v)                => reachVal(v)
      case nir.Op.Unbox(_, v)              => reachVal(v)
      case _: nir.Op.Var                   => ()
      case nir.Op.Varload(v)               => reachVal(v)
      case nir.Op.Varstore(v1, v2)         => reachVal(v1); reachVal(v2)
      case nir.Op.Arrayalloc(_, v1, zh)    => reachVal(v1); zh.foreach(reachVal)
      case nir.Op.Lambda(_, _, vs)         => vs.foreach(reachVal)
      case nir.Op.Arrayload(_, v1, v2)     => reachVal(v1); reachVal(v2)
      case nir.Op.Arraystore(_, v1, v2, v3) =>
        reachVal(v1); reachVal(v2); reachVal(v3)
      case nir.Op.Arraylength(v) => reachVal(v)
    }

    roots.foreach(reachVal)

    reachable
  }

  /** A copy of this state to continue in another block. It starts without a
   *  handler and without unwind sites, which belong to this block.
   */
  def fullClone(
      block: nir.Local,
      shareNames: Boolean = false,
      emittedOps: HashMap[nir.Op, nir.Val.Local] = emitted
  ): State = {
    copyWith(
      block,
      heap.mapValuesNow(_.clone()),
      locals.clone(),
      ownNames = preserveDebugInfo && !shareNames,
      emittedOps
    )
  }

  private def copyWith(
      block: nir.Local,
      heap: mutable.LongMap[Instance],
      locals: LocalsMap,
      ownNames: Boolean,
      emittedOps: HashMap[nir.Op, nir.Val.Local]
  ): State = {
    val newstate = new State(
      block,
      inOuterRegion,
      blockFresh,
      heap,
      locals,
      if (ownNames) localNames.clone() else localNames,
      if (ownNames) virtualNames.mapValuesNow(identity) else virtualNames
    )(preserveDebugInfo)
    newstate.delayed = delayed
    newstate.emitted = emittedOps
    newstate.classTests = classTests
    newstate
  }

  /** Successors still to merge this end state, when each merges it exactly
   *  once; zero otherwise.
   */
  var takers: Int = 0

  /** The state a successor with no other predecessor starts with: a copy,
   *  except that the last of the `takers` gets the heap and the locals
   *  themselves. This state must not be used afterwards.
   */
  def continueIn(block: nir.Local): State =
    if (takers != 1) {
      if (takers > 1) takers -= 1
      fullClone(block)
    } else {
      takers = 0
      val newstate =
        copyWith(block, heap, locals.cloneInPlace(), preserveDebugInfo, emitted)
      // Fail fast on any later use
      heap = null
      locals = null
      newstate
    }

  /** The heap and the locals as they are now, to compare with a later state:
   *  much smaller than a copy.
   */
  def snapshot(): State.Snapshot = {
    val heapKeys = new Array[Long](heap.size)
    val heapValues = new Array[Instance](heap.size)
    // Keys and values are visited in the same order
    var idx = 0
    heap.foreachKey { addr =>
      heapKeys(idx) = addr
      idx += 1
    }
    idx = 0
    heap.foreachValue { instance =>
      // Virtual instances are updated in place
      heapValues(idx) = instance.clone()
      idx += 1
    }
    val (localKeys, localValues) = locals.entries()
    new State.Snapshot(heapKeys, heapValues, localKeys, localValues)
  }

  /** A copy of this state, the one of a caller at a call, for the handler of an
   *  unwind site of the callee.
   *
   *  @param frames
   *    states at the site in the inlined callees, outermost first, each with
   *    the values that link it to the state of its caller
   */
  def siteClone(
      block: nir.Local,
      frames: List[(State, Seq[nir.Val])]
  ): State = {
    /* A callee starts with the operations emitted by its caller and only
     * adds to them, so the innermost frame has the ones of all the others.
     */
    val newstate = fullClone(block, shareNames = true, frames.last._1.emitted)
    frames.foreach {
      case (frame, roots) =>
        newstate.inheritHeap(frame, roots)
        newstate.inheritNames(frame)
    }
    newstate
  }

  /** A copy of what `inherit` reads from this state. It is enough for a state
   *  that is only passed to a caller, which is much cheaper than `fullClone`
   *  when most of the instructions of a callee inlined in a try region are
   *  unwind sites.
   */
  private def inheritableClone(block: nir.Local): State = {
    val newstate = new State(
      block,
      inOuterRegion,
      blockFresh,
      heap.mapValuesNow(_.clone()),
      LocalsMap.empty,
      localNames,
      virtualNames
    )(preserveDebugInfo)
    newstate.emitted = emitted
    newstate
  }

  def materialize(
      rootValue: nir.Val
  )(implicit analysis: ReachabilityAnalysis.Result): nir.Val = {
    // Most values are not virtual and need no map
    var materialized: mutable.Map[Addr, nir.Val] = null
    def locals: mutable.Map[Addr, nir.Val] = {
      if (materialized == null) materialized = mutable.Map.empty
      materialized
    }
    // Lambda instances materialized using a single nir.Op.Lambda
    var lambdaOps: mutable.Set[Addr] = null
    def reachAddr(addr: Addr): Unit = {
      if (!locals.contains(addr)) {
        val local = reachAlloc(addr)
        val instance = heap(addr)
        locals(addr) = local
        reachInit(local, addr)
        heap(addr) = new EscapedInstance(local, instance)
      }
    }

    def holdsLiteral(values: Array[nir.Val], literal: String): Boolean =
      values.length == literal.length && values.indices.forall { i =>
        values(i) match {
          case nir.Val.Byte(v) => (v & 0xff) == literal.charAt(i)
          case nir.Val.Char(v) => v == literal.charAt(i)
          case _               => false
        }
      }

    def reachAlloc(addr: Addr): nir.Val = heap(addr) match {
      // Unchanged, it is the array of the literal, reached first to stay a constant
      case VirtualInstance(LiteralArrayKind(literal, owner), cls, values, _)
          if holdsLiteral(values, literal) =>
        heap.get(owner) match {
          case Some(VirtualInstance(StringKind, _, fields, _))
              if fields(analysis.StringValueField.index) ==
                nir.Val.Virtual(addr) =>
            reachAddr(owner)
          case _ => ()
        }
        val array = emitVirtual(addr)(
          nir.Op.Fieldload(
            analysis.StringValueField.ty,
            nir.Val.String(literal),
            analysis.StringValueField.name
          ),
          idempotent = true
        )
        val arrayTy = nir.Type.Ref(cls.name, exact = true, nullable = false)
        emitVirtual(addr)(nir.Op.Conv(nir.Conv.Bitcast, arrayTy, array))
      case VirtualInstance(
            ArrayKind | _: LiteralArrayKind,
            cls,
            values,
            zone
          ) =>
        val ArrayRef(elemty, _) = cls.ty: @unchecked
        val canConstantInit =
          (!elemty.isInstanceOf[nir.Type.RefKind]
            && values.forall(_.isCanonical)
            && values.exists(v => !v.isDefaultValue))
        val init =
          if (canConstantInit) {
            nir.Val.ArrayValue(elemty, values.toSeq)
          } else {
            nir.Val.Int(values.length)
          }
        emitVirtual(addr)(
          nir.Op.Arrayalloc(elemty, init, zone.map(escapedVal))
        )
      case VirtualInstance(BoxKind, cls, Array(value), zone) =>
        reachVal(value)
        zone.foreach(reachVal)
        // A box that always allocates is another object than an equal one
        emitVirtual(addr)(
          nir.Op.Box(nir.Type.Ref(cls.name), escapedVal(value)),
          reuse = !Combine.boxAllocates(cls.name)
        )
      case VirtualInstance(StringKind, _, values, zone)
          if !hasEscaped(values(analysis.StringValueField.index)) =>
        val nir.Val.Virtual(charsAddr) = values(
          analysis.StringValueField.index
        ): @unchecked
        val chars = derefVirtual(charsAddr).values
          .map {
            case nir.Val.Char(v) => v
            case nir.Val.Byte(v) => (v & 0xff).toChar
            case _               => unreachable
          }
          .toArray[Char]
        nir.Val.String(new java.lang.String(chars))
      case VirtualInstance(LambdaKind, cls, values, _)
          if canMaterializeAsLambdaOp(cls, values) =>
        val desc = cls.lambdaDescriptor.get
        val impl = lambdaImplOf(cls, values).get
        val captures = desc.captureFields.map(f => values(fieldIndex(f)))
        captures.foreach(reachVal)
        if (lambdaOps == null) lambdaOps = mutable.Set.empty
        lambdaOps += addr
        val lambda = emitVirtual(addr)(
          nir.Op.Lambda(desc, impl, captures.map(escapedVal))
        )
        // Op.Lambda is typed as the functional interface, but optimizer
        // might have already specialized code for the exact lambda class
        val clsTy = nir.Type.Ref(cls.name, exact = true, nullable = false)
        emitVirtual(addr)(nir.Op.Conv(nir.Conv.Bitcast, clsTy, lambda))
      case VirtualInstance(_, cls, values, zone) =>
        emitVirtual(addr)(
          nir.Op.Classalloc(cls.name, zone.map(escapedVal))
        )
      case DelayedInstance(op) =>
        reachOp(op)
        emitVirtual(addr)(
          escapedOp(op),
          idempotent = true
        )
      case EscapedInstance(value) =>
        reachVal(value)
        escapedVal(value)
    }

    def lambdaImplOf(
        cls: Class,
        values: Array[nir.Val]
    ): Option[nir.Val.Global] =
      cls.lambdaImpl match {
        case Some(impl) => Some(nir.Val.Global(impl, nir.Type.Ptr))
        case None       =>
          cls.lambdaDescriptor.flatMap { desc =>
            values(fieldIndex(desc.implField)) match {
              case impl: nir.Val.Global => Some(impl)
              case _                    => None
            }
          }
      }

    // Atomic Op.Lambda only if no capture is an unmaterialized virtual
    // instance, which might reference the lambda itself
    def canMaterializeAsLambdaOp(cls: Class, values: Array[nir.Val]): Boolean =
      cls.lambdaDescriptor.isDefined && lambdaImplOf(cls, values).isDefined && {
        values.forall {
          case nir.Val.Virtual(addr) =>
            locals.contains(addr) || (heap(addr) match {
              case _: VirtualInstance => false
              case _                  => true
            })
          case _ => true
        }
      }

    def reachInit(local: nir.Val, addr: Addr): Unit = heap(addr) match {
      case VirtualInstance(LambdaKind, _, _, _)
          if lambdaOps != null && lambdaOps.contains(addr) =>
        ()
      // Unchanged literal arrays store nothing: their values are constants
      case VirtualInstance(
            ArrayKind | _: LiteralArrayKind,
            cls,
            values,
            zone
          ) =>
        val ArrayRef(elemty, _) = cls.ty: @unchecked
        val canConstantInit =
          (!elemty.isInstanceOf[nir.Type.RefKind]
            && values.forall(_.isCanonical)
            && values.exists(v => !v.isDefaultValue))
        if (!canConstantInit) {
          values.zipWithIndex.foreach {
            case (value, idx) =>
              if (!value.isDefaultValue) {
                reachVal(value)
                zone.foreach(reachVal)
                emitVirtual(addr)(
                  nir.Op.Arraystore(
                    ty = elemty,
                    arr = local,
                    idx = nir.Val.Int(idx),
                    value = escapedVal(value)
                  )
                )
              }
          }
        }
      case VirtualInstance(BoxKind, cls, Array(value), _) =>
        ()
      case VirtualInstance(StringKind, _, values, _)
          if !hasEscaped(values(analysis.StringValueField.index)) =>
        ()
      case VirtualInstance(_, cls, vals, zone) =>
        cls.fields.zip(vals).foreach {
          case (fld, value) =>
            if (!value.isDefaultValue) {
              reachVal(value)
              zone.foreach(reachVal)
              emitVirtual(addr)(
                nir.Op.Fieldstore(
                  ty = fld.ty,
                  obj = local,
                  name = fld.name,
                  value = escapedVal(value)
                )
              )
            }
        }
      case DelayedInstance(op)    => ()
      case EscapedInstance(value) => ()
    }

    def reachVal(v: nir.Val): Unit = v match {
      case nir.Val.Virtual(addr) =>
        reachAddr(addr)
      case nir.Val.ArrayValue(_, vals) =>
        vals.foreach(reachVal)
      case nir.Val.StructValue(vals) =>
        vals.foreach(reachVal)
      case _ =>
        ()
    }

    def reachOp(op: nir.Op): Unit = op match {
      case nir.Op.Call(_, v, vs)         => reachVal(v); vs.foreach(reachVal)
      case nir.Op.Load(_, v, _, _)       => reachVal(v)
      case nir.Op.Store(_, v1, v2, _, _) => reachVal(v1); reachVal(v2)
      case nir.Op.Elem(_, v, vs)         => reachVal(v); vs.foreach(reachVal)
      case nir.Op.Extract(v, _)          => reachVal(v)
      case nir.Op.Insert(v1, v2, _)      => reachVal(v1); reachVal(v2)
      case nir.Op.Stackalloc(_, v)       => reachVal(v)
      case nir.Op.Bin(_, _, v1, v2)      => reachVal(v1); reachVal(v2)
      case nir.Op.Comp(_, _, v1, v2)     => reachVal(v1); reachVal(v2)
      case nir.Op.Conv(_, _, v)          => reachVal(v)
      case nir.Op.Fence(_)               => ()
      case nir.Op.AtomicLoad(_, v1, v2)  => reachVal(v1); reachVal(v2)
      case nir.Op.AtomicStore(_, v1, v2, v3) =>
        reachVal(v1); reachVal(v2); reachVal(v3)
      case nir.Op.AtomicUpdate(_, _, v1, v2, v3) =>
        reachVal(v1); reachVal(v2); reachVal(v3)
      case nir.Op.CmpXchg(_, v1, v2, v3, _, v4, v5) =>
        reachVal(v1); reachVal(v2); reachVal(v3); reachVal(v4); reachVal(v5)
      case nir.Op.AtomicFence(v, _) => reachVal(v)

      case nir.Op.Classalloc(_, zh)        => zh.foreach(reachVal)
      case nir.Op.Fieldload(_, v, _)       => reachVal(v)
      case nir.Op.Fieldstore(_, v1, _, v2) => reachVal(v1); reachVal(v2)
      case nir.Op.Field(v, _)              => reachVal(v)
      case nir.Op.Method(v, _)             => reachVal(v)
      case nir.Op.Dynmethod(v, _)          => reachVal(v)
      case _: nir.Op.Module                => ()
      case nir.Op.As(_, v)                 => reachVal(v)
      case nir.Op.Is(_, v)                 => reachVal(v)
      case nir.Op.Copy(v)                  => reachVal(v)
      case _: nir.Op.SizeOf                => ()
      case _: nir.Op.AlignmentOf           => ()
      case nir.Op.Box(_, v)                => reachVal(v)
      case nir.Op.Unbox(_, v)              => reachVal(v)
      case _: nir.Op.Var                   => ()
      case nir.Op.Varload(v)               => reachVal(v)
      case nir.Op.Varstore(v1, v2)         => reachVal(v1); reachVal(v2)
      case nir.Op.Arrayalloc(_, v1, zh)    => reachVal(v1); zh.foreach(reachVal)
      case nir.Op.Lambda(_, _, vs)         => vs.foreach(reachVal)
      case nir.Op.Arrayload(_, v1, v2)     => reachVal(v1); reachVal(v2)
      case nir.Op.Arraystore(_, v1, v2, v3) =>
        reachVal(v1); reachVal(v2); reachVal(v3)
      case nir.Op.Arraylength(v) => reachVal(v)
    }

    def escapedVal(v: nir.Val): nir.Val = v match {
      case nir.Val.Virtual(addr) =>
        locals(addr)
      case _ =>
        v
    }

    def escapedOp(op: nir.Op): nir.Op = op match {
      case nir.Op.Call(ty, v, vs) =>
        nir.Op.Call(ty, escapedVal(v), vs.map(escapedVal))
      case op @ nir.Op.Load(_, v, _, _) =>
        op.copy(ptr = escapedVal(v))
      case op @ nir.Op.Store(_, v1, v2, _, _) =>
        op.copy(ptr = escapedVal(v1), value = escapedVal(v2))
      case nir.Op.Elem(ty, v, vs) =>
        nir.Op.Elem(ty, escapedVal(v), vs.map(escapedVal))
      case nir.Op.Extract(v, idxs) =>
        nir.Op.Extract(escapedVal(v), idxs)
      case nir.Op.Insert(v1, v2, idxs) =>
        nir.Op.Insert(escapedVal(v1), escapedVal(v2), idxs)
      case nir.Op.Stackalloc(ty, v) =>
        nir.Op.Stackalloc(ty, escapedVal(v))
      case nir.Op.Bin(bin, ty, v1, v2) =>
        nir.Op.Bin(bin, ty, escapedVal(v1), escapedVal(v2))
      case nir.Op.Comp(comp, ty, v1, v2) =>
        nir.Op.Comp(comp, ty, escapedVal(v1), escapedVal(v2))
      case nir.Op.Conv(conv, ty, v) =>
        nir.Op.Conv(conv, ty, escapedVal(v))
      case nir.Op.Fence(_)                   => op
      case nir.Op.AtomicLoad(ty, ptr, order) =>
        nir.Op.AtomicLoad(ty, escapedVal(ptr), escapedVal(order))
      case nir.Op.AtomicStore(ty, ptr, value, order) =>
        nir.Op.AtomicStore(
          ty,
          escapedVal(ptr),
          escapedVal(value),
          escapedVal(order)
        )
      case nir.Op.AtomicUpdate(update, ty, ptr, value, order) =>
        nir.Op.AtomicUpdate(
          update,
          ty,
          escapedVal(ptr),
          escapedVal(value),
          escapedVal(order)
        )
      case nir.Op.CmpXchg(ty, ptr, expected, desired, weak, success, failure) =>
        nir.Op.CmpXchg(
          ty,
          escapedVal(ptr),
          escapedVal(expected),
          escapedVal(desired),
          weak,
          escapedVal(success),
          escapedVal(failure)
        )
      case nir.Op.AtomicFence(order, singleThread) =>
        nir.Op.AtomicFence(escapedVal(order), singleThread)

      case op: nir.Op.Classalloc =>
        op
      case nir.Op.Fieldload(ty, v, n) =>
        nir.Op.Fieldload(ty, escapedVal(v), n)
      case nir.Op.Fieldstore(ty, v1, n, v2) =>
        nir.Op.Fieldstore(ty, escapedVal(v1), n, escapedVal(v2))
      case nir.Op.Field(v, n) =>
        nir.Op.Field(escapedVal(v), n)
      case nir.Op.Method(v, n) =>
        nir.Op.Method(escapedVal(v), n)
      case nir.Op.Dynmethod(v, n) =>
        nir.Op.Dynmethod(escapedVal(v), n)
      case op: nir.Op.Module =>
        op
      case nir.Op.As(ty, v) =>
        nir.Op.As(ty, escapedVal(v))
      case nir.Op.Is(ty, v) =>
        nir.Op.Is(ty, escapedVal(v))
      case nir.Op.Copy(v) =>
        nir.Op.Copy(escapedVal(v))
      case op: nir.Op.SizeOf      => op
      case op: nir.Op.AlignmentOf => op
      case nir.Op.Box(ty, v)      =>
        nir.Op.Box(ty, escapedVal(v))
      case nir.Op.Unbox(ty, v) =>
        nir.Op.Unbox(ty, escapedVal(v))
      case op: nir.Op.Var =>
        op
      case nir.Op.Varload(v) =>
        nir.Op.Varload(escapedVal(v))
      case nir.Op.Varstore(v1, v2) =>
        nir.Op.Varstore(escapedVal(v1), escapedVal(v2))
      case nir.Op.Arrayalloc(ty, v1, zh) =>
        nir.Op.Arrayalloc(ty, escapedVal(v1), zh.map(escapedVal))
      case nir.Op.Lambda(desc, impl, vs) =>
        nir.Op.Lambda(desc, impl, vs.map(escapedVal))
      case nir.Op.Arrayload(ty, v1, v2) =>
        nir.Op.Arrayload(ty, escapedVal(v1), escapedVal(v2))
      case nir.Op.Arraystore(ty, v1, v2, v3) =>
        nir.Op.Arraystore(ty, escapedVal(v1), escapedVal(v2), escapedVal(v3))
      case nir.Op.Arraylength(v) =>
        nir.Op.Arraylength(escapedVal(v))
    }

    reachVal(rootValue)
    escapedVal(rootValue)
  }

}

private[interflow] object State {

  /** The heap and the locals that a state had, see [[State.snapshot]]. */
  final class Snapshot(
      heapKeys: Array[Long],
      heapValues: Array[Instance],
      localKeys: Array[Long],
      localValues: Array[nir.Val]
  ) {

    /** Whether the state is equal to the one this is a snapshot of. */
    def matches(state: State): Boolean =
      state.heap.size == heapKeys.length &&
        state.locals.size == localKeys.length &&
        sameHeap(state.heap) && sameLocals(state.locals)

    private def sameHeap(heap: mutable.LongMap[Instance]): Boolean =
      heapKeys.indices.forall { idx =>
        heapValues(idx) == heap.getOrNull(heapKeys(idx))
      }

    private def sameLocals(locals: LocalsMap): Boolean =
      localKeys.indices.forall { idx =>
        localValues(idx) == locals.getOrNull(nir.Local(localKeys(idx)))
      }
  }
}
