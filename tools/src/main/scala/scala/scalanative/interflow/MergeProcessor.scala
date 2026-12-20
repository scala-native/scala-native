package scala.scalanative
package interflow

import scala.collection.immutable.HashMap
import scala.collection.mutable

import scala.scalanative.linker._
import scala.scalanative.nir.Defn.Define.DebugInfo
import scala.scalanative.util.unreachable

private[interflow] final class MergeProcessor(
    insts: Array[nir.Inst],
    debugInfo: DebugInfo,
    blockFresh: nir.Fresh,
    doInline: Boolean,
    scopeMapping: nir.ScopeId => nir.ScopeId,
    eval: Eval,
    inOuterRegion: Boolean,
    val frame: Frame
)(implicit analysis: ReachabilityAnalysis.Result) {
  import MergeProcessor.{IncomingBox, MergeBlockOffset}
  assert(
    insts.length < MergeBlockOffset,
    s"Too big function, ${insts.length} instructions, max allowed ${MergeBlockOffset}"
  )

  // Label -> instruction offset
  val offsets: nir.LocalMap[Int] = {
    // Sized up front: some methods have thousands of blocks
    val labels = insts.count(_.isInstanceOf[nir.Inst.Label])
    val m = nir.LocalMap.withInitialSize[Int](2 * labels)
    var i = 0
    while (i < insts.length) {
      insts(i) match {
        case nir.Inst.Label(local, _) => m(local) = i
        case _                        => ()
      }
      i += 1
    }
    m
  }
  val blocks =
    nir.LocalMap.withInitialSize[MergeBlock](2 * offsets.size)

  // References to each label by its offset, up to two; filled below
  private val labelRefs = new Array[Byte](insts.length)
  /* Offset of the first label reached by a backward jump. Blocks are evaluated
   * in label order, so the blocks before it are evaluated exactly once.
   */
  private val firstLoopOffset: Int = {
    var firstLoop = insts.length
    def onNext(next: nir.Next, from: Int): Unit = next match {
      case nir.Next.Label(id, _) =>
        val offset = offsets(id)
        if (labelRefs(offset) < 2)
          labelRefs(offset) = (labelRefs(offset) + 1).toByte
        if (offset <= from && offset < firstLoop) firstLoop = offset
      case nir.Next.Unwind(_, next) => onNext(next, from)
      case nir.Next.Case(_, next)   => onNext(next, from)
      case nir.Next.None            => ()
    }
    var i = 0
    while (i < insts.length) {
      insts(i) match {
        case nir.Inst.Let(_, _, unwind)   => onNext(unwind, i)
        case nir.Inst.Jump(next)          => onNext(next, i)
        case nir.Inst.If(_, thenp, elsep) =>
          onNext(thenp, i); onNext(elsep, i)
        case nir.Inst.Switch(_, default, cases) =>
          onNext(default, i); cases.foreach(onNext(_, i))
        case nir.Inst.Throw(_, unwind)    => onNext(unwind, i)
        case nir.Inst.Unreachable(unwind) => onNext(unwind, i)
        case _                            => ()
      }
      i += 1
    }
    firstLoop
  }
  private def hasOneRef(label: nir.Local): Boolean =
    labelRefs(offsets(label)) == 1

  // Label offsets of the blocks to merge, lowest first; none is below
  // `todoFrom`
  private val todo = new java.util.BitSet(insts.length)
  private var todoFrom = 0
  private def labelAt(offset: Int): nir.Inst.Label =
    insts(offset).asInstanceOf[nir.Inst.Label]
  private def enqueue(label: nir.Local): Unit = {
    val offset = offsets(label)
    todo.set(offset)
    if (offset < todoFrom) todoFrom = offset
  }
  private def retainTodo(keep: nir.Local => Boolean): Unit = {
    var offset = todo.nextSetBit(todoFrom)
    while (offset >= 0) {
      if (!keep(labelAt(offset).id)) todo.clear(offset)
      offset = todo.nextSetBit(offset + 1)
    }
  }

  // Instructions emitted so far, recounted only when a block is added
  private var sizedBlocks = 0
  private var lastSize = 0
  def currentSize(): Int = {
    if (blocks.size != sizedBlocks) {
      sizedBlocks = blocks.size
      lastSize = 0
      blocks.foreachValue { block =>
        if (block.end != null) lastSize += block.end.emit.size
      }
    }
    lastSize
  }

  def findMergeBlock(id: nir.Local): MergeBlock = {
    val known = blocks.getOrNull(id)
    if (known != null) known
    else {
      val block = newMergeBlock(labelAt(offsets(id)))
      blocks(id) = block
      block
    }
  }

  private def newMergeBlock(label: nir.Inst.Label): MergeBlock =
    new MergeBlock(label, MergeProcessor.newBlockId(blockFresh))

  private def merge(
      block: MergeBlock
  )(implicit analysis: ReachabilityAnalysis.Result): (Seq[MergePhi], State) = {
    import block.cfPos
    // Has an incoming edge from a block that does not precede it
    val isLoopHeader = offsets.get(block.label.id).exists { offset =>
      block.incoming.keysIterator
        .exists(l => offsets.get(l).exists(_ >= offset))
    }
    merge(
      block.id,
      block.label.params,
      // Most blocks have one predecessor
      if (block.incoming.size == 1) block.incoming.head :: Nil
      else block.incoming.toSeq.sortBy(_._1.id),
      isLoopHeader,
      liveLocals =
        if (offsets.contains(block.label.id)) liveIn(block.label.id)
        else null
    )
  }

  // Computed only for the methods that need it
  private lazy val liveness = Liveness.liveIn(insts)
  // The contents of the variables is kept in synthetic locals (see
  // State.newVar), for simplicity these are assumed to be live.
  private def liveIn(label: nir.Local): nir.Local => Boolean =
    local => local.id < 0 || liveness(label).contains(local)

  // The arguments of an inlined method belong to its caller
  private var entryArgs: Seq[nir.Val] = Nil

  private def merge(
      merge: nir.Local,
      params: Seq[nir.Val.Local],
      incoming: Seq[(nir.Local, (Seq[nir.Val], State))],
      isLoopHeader: Boolean,
      liveLocals: nir.Local => Boolean
  )(implicit analysis: ReachabilityAnalysis.Result): (Seq[MergePhi], State) = {
    incoming match {
      case Seq() =>
        unreachable
      case Seq((nir.Local(id), (values, state))) =>
        val newstate = state.continueIn(merge)
        params.iterator.zip(values.iterator).foreach {
          case (param, value) => newstate.storeLocal(param.id, value)
        }
        val phis =
          if (id == -1 && !doInline) {
            values.map { value =>
              val param = value match {
                case param: nir.Val.Local => param
                // A box passed by value, the parameter is the boxed value
                case nir.Val.Virtual(addr) =>
                  state.derefVirtual(addr).values match {
                    case Array(param: nir.Val.Local) => param
                    case _                           => unreachable
                  }
                case _ => unreachable
              }
              MergePhi(param, Seq.empty[(nir.Local, nir.Val)])
            }
          } else Seq.empty

        (phis, newstate)
      case _ =>
        val localIds = incoming.map { case (n, (_, _)) => n }
        val states = incoming.map { case (_, (_, s)) => s }
        val headState = states.head
        /* Only what all the incoming states have is merged, and the last
         * state is asked first. A handler has an incoming state per unwind
         * site, the ones of the earlier sites come last, and most of what the
         * head state has was added after them. The entries are still taken
         * in the order of the head state, which is the order of the phis.
         */
        val lastFirst = states.reverseIterator.toArray

        var mergeFresh = nir.Fresh(merge.id)
        val mergeLocals = LocalsMap.empty
        val mergeLocalNames =
          mutable.OpenHashMap.empty[nir.Local, nir.LocalName]
        val mergeHeap = mutable.LongMap.empty[Instance]
        val mergePhis = mutable.UnrolledBuffer.empty[MergePhi]
        var mergeDelayed = HashMap.empty[nir.Op, nir.Val]
        var mergeEmitted = HashMap.empty[nir.Op, nir.Val.Local]
        val newEscapes = mutable.Set.empty[Addr]
        val mergedBoxes = mutable.Map.empty[Seq[nir.Val], nir.Val]
        val mergeVirtualNames = mutable.LongMap.empty[nir.LocalName]

        def isSingleValue(values: Seq[nir.Val]): Boolean =
          if (values.nonEmpty) {
            val h = values.head
            values.forall(_ == h)
          } else false

        /* Boxes cross the merge by value: when every incoming value is a
         * box of the same class that is not allocated yet, only the boxed
         * values are merged and the result is again a box that is not
         * allocated. This gives up the identity of the incoming boxes, so
         * it applies only to boxes that have none: the ones the compiler
         * inserted to box a primitive, and all boxes of the native value
         * types (pointers, unsigned integers). An instance of a `java.lang`
         * box class created with `new` is merged as any other object.
         *
         * In a loop header the already allocated boxes of the native value
         * types are unboxed as well. Otherwise the box of a value updated in
         * the loop, e.g. of a pointer that is incremented, would be allocated
         * on each iteration. A pointer object wrapping the null address, which
         * only pointer arithmetic can create, becomes null this way.
         *
         * The same incoming boxes merge to the same box, so that aliases of
         * a box remain aliases after the merge.
         */
        def mergeBoxes(
            values: Seq[nir.Val],
            localName: Option[String]
        ): Option[nir.Val] =
          // Only a virtual value can be a box that is not allocated yet
          if (!values.exists(_.isInstanceOf[nir.Val.Virtual])) None
          else
            mergedBoxes.get(values).orElse {
              val merged = mergeNewBoxes(values, localName)
              merged.foreach(mergedBoxes(values) = _)
              merged
            }

        def mergeNewBoxes(
            values: Seq[nir.Val],
            localName: Option[String]
        ): Option[nir.Val] = {
          val incoming = states.zip(values).flatMap {
            case (state, value) => IncomingBox(value)(state, analysis)
          }
          val pending = incoming.collect {
            case box: IncomingBox.Pending => box
          }
          val hasAllocated = pending.size < incoming.size

          pending.headOption
            .filter { head =>
              val hasIdentity = IncomingBox.hasIdentity(head.cls)
              // A pointer box created with `new` is never null, the result
              // of boxing a pointer is: they cannot be told apart afterwards.
              def sameConstruction =
                !nir.Type.isPtrBox(nir.Type.Ref(head.cls.name)) ||
                  pending.forall(_.instantiated == head.instantiated)
              incoming.size == values.size &&
                pending.forall(_.cls == head.cls) &&
                sameConstruction &&
                // An allocated box that has identity must remain the same object
                (!hasAllocated || (isLoopHeader && !hasIdentity))
            }
            .flatMap { head =>
              val boxTy = nir.Type.Ref(head.cls.name)
              nir.Type.unbox
                .get(boxTy)
                .filter(canUnbox(incoming, boxTy, _))
                .map(mergeUnboxed(incoming, head, boxTy, _, localName))
            }
        }

        // The boxed values end up in a phi of the primitive type, and
        // unboxing must not fail: only a pointer box can be null, in which
        // case it unboxes to a null pointer.
        def canUnbox(
            incoming: Seq[IncomingBox],
            boxTy: nir.Type.Ref,
            unboxedTy: nir.Type
        ): Boolean = {
          val isPtrBox = nir.Type.isPtrBox(boxTy)
          states.zip(incoming).forall {
            case (state, box: IncomingBox.Pending) =>
              val ty =
                InstanceRef.unapply(box.value)(state).getOrElse(box.value.ty)
              ty == unboxedTy || (isPtrBox && ty == nir.Type.Null)
            case (_, IncomingBox.Allocated(value)) =>
              value.ty match {
                case nir.Type.Null                   => isPtrBox
                case nir.Type.Ref(name, _, nullable) =>
                  name == boxTy.name && (isPtrBox || !nullable)
                case _ => false
              }
          }
        }

        def mergeUnboxed(
            incoming: Seq[IncomingBox],
            head: IncomingBox.Pending,
            boxTy: nir.Type.Ref,
            unboxedTy: nir.Type,
            localName: Option[String]
        ): nir.Val = {
          import head.instance.{srcPosition, scopeId}
          val unboxed = states.zip(incoming).map {
            case (_, box: IncomingBox.Pending)            => box.value
            case (_, IncomingBox.Allocated(nir.Val.Null)) => nir.Val.Null
            case (state, IncomingBox.Allocated(value))    =>
              state.emit(nir.Op.Unbox(boxTy, value))
          }
          val value = mergeMaterialized(unboxed, Some(unboxedTy), localName)

          def virtual(instance: Instance): nir.Val = {
            val addr = mergeFresh().id
            mergeHeap(addr) = instance
            if (eval.preserveDebugInfo) {
              localName.foreach(mergeVirtualNames.getOrElseUpdate(addr, _))
            }
            nir.Val.Virtual(addr)
          }
          // A box created with `new` is never null, unlike the result of
          // boxing a pointer, which stays a delayed operation.
          val allInstantiated = incoming.forall {
            case box: IncomingBox.Pending => box.instantiated
            case _                        => false
          }
          if (allInstantiated)
            virtual(VirtualInstance(ClassKind, head.cls, Array(value), None))
          else if (!nir.Type.isPtrBox(boxTy))
            virtual(VirtualInstance(BoxKind, head.cls, Array(value), None))
          else {
            val op = nir.Op.Box(boxTy, value)
            mergeDelayed.getOrElse(
              op, {
                val value = virtual(DelayedInstance(op))
                mergeDelayed = mergeDelayed.updated(op, value)
                value
              }
            )
          }
        }

        /* Non-box VirtualInstance values for immutable scala.Tuple2 (and its
         * specialized subclasses) cross control-flow merges by fields when
         * every incoming value is an unescaped, heap-allocated VirtualInstance
         * of the exact same class whose identity cannot be observed after the
         * merge. The same incoming tuple sequence merges to the same virtual
         * address so aliases stay aliased.
         */
        def mergeVirtualTuples(
            values: Seq[nir.Val],
            localName: Option[String]
        ): Option[nir.Val] =
          if (!values.forall(_.isInstanceOf[nir.Val.Virtual])) None
          else
            mergedBoxes.get(values).orElse {
              val merged = mergeNewVirtualTuples(values, localName)
              merged.foreach(mergedBoxes(values) = _)
              merged
            }

        def mergeNewVirtualTuples(
            values: Seq[nir.Val],
            localName: Option[String]
        ): Option[nir.Val] = {
          val n = values.size
          val instances = new Array[VirtualInstance](n)
          val addrs = new Array[Addr](n)
          var i = 0
          var ok = n > 0
          var headCls: linker.Class = null
          var fieldCount = 0
          while (ok && i < n) {
            val state = states(i)
            values(i) match {
              case nir.Val.Virtual(addr) if !state.hasEscaped(addr) =>
                state.heap.getOrNull(addr) match {
                  case inst @ VirtualInstance(ClassKind, cls, fieldVals, None)
                      if MergeProcessor.isVirtualTuple2Class(cls.name) =>
                    if (i == 0) {
                      headCls = cls
                      fieldCount = fieldVals.length
                    } else if (
                      cls != headCls || fieldVals.length != fieldCount
                    ) {
                      ok = false
                    }
                    instances(i) = inst
                    addrs(i) = addr
                  case _ => ok = false
                }
              case _ => ok = false
            }
            i += 1
          }
          if (!ok) None
          else {
            // An instance present in every incoming state may survive the merge
            // directly under its original address, where `eq` can compare it
            // with the merged value.
            val survivesInAll = addrs.exists { addr =>
              lastFirst.forall(state => state.heap.contains(addr))
            }
            if (survivesInAll || !allAliasesMatch(values, addrs)) None
            else {
              val head = instances(0)
              val mergedFields = new Array[nir.Val](fieldCount)
              var idx = 0
              while (idx < fieldCount) {
                val fieldValues = new Array[nir.Val](n)
                var j = 0
                while (j < n) {
                  fieldValues(j) = instances(j).values(idx)
                  j += 1
                }
                val bound = Some(head.cls.fields(idx).ty)
                mergedFields(idx) = mergePhi(
                  fieldValues.toSeq,
                  bound,
                  localName
                )
                idx += 1
              }
              val addr = mergeFresh().id
              mergeHeap(addr) = VirtualInstance(
                ClassKind,
                head.cls,
                mergedFields,
                None
              )(head.srcPosition, head.scopeId)
              if (eval.preserveDebugInfo) {
                localName.foreach(mergeVirtualNames.getOrElseUpdate(addr, _))
              }
              Some(nir.Val.Virtual(addr))
            }
          }
        }

        def allAliasesMatch(
            values: Seq[nir.Val],
            addrs: Array[Addr]
        ): Boolean = {
          val n = addrs.length
          var i = 0
          var ok = true
          while (ok && i < n) {
            val state = states(i)
            val target = nir.Val.Virtual(addrs(i))
            state.locals.foreach { (local, v) =>
              if (
                ok && v == target && lastFirst.forall(_.locals.getOrNull(local) ne null)
              ) {
                var j = 0
                while (ok && j < n) {
                  if (states(j).locals.getOrNull(local) != values(j))
                    ok = false
                  j += 1
                }
              }
            }
            if (ok) {
              state.heap.foreach { case (otherAddr, inst) =>
                if (ok && lastFirst.forall(_.heap.contains(otherAddr))) {
                  inst match {
                    case VirtualInstance(_, _, fieldVals, _) =>
                      var f = 0
                      while (ok && f < fieldVals.length) {
                        if (fieldVals(f) == target) ok = false
                        f += 1
                      }
                    case _ => ()
                  }
                }
              }
            }
            i += 1
          }
          ok
        }

        def mergePhi(
            values: Seq[nir.Val],
            bound: Option[nir.Type],
            localName: Option[String] = None
        ): nir.Val =
          if (isSingleValue(values)) values.head
          else
            mergeBoxes(values, localName)
              .orElse(mergeVirtualTuples(values, localName))
              .getOrElse(mergeMaterialized(values, bound, localName))

        def mergeMaterialized(
            values: Seq[nir.Val],
            bound: Option[nir.Type],
            localName: Option[String]
        ): nir.Val =
          if (isSingleValue(values)) values.head
          else {
            val materialized = states.zip(values).map {
              case (s, v) =>
                v match {
                  case nir.Val.Virtual(addr) if !s.hasEscaped(addr) =>
                    newEscapes += addr
                  case _ => ()
                }
                s.materialize(v)
            }
            val id = mergeFresh()
            val paramty = Sub.lub(materialized.map(_.ty), bound)
            val param = nir.Val.Local(id, paramty)
            if (eval.preserveDebugInfo) {
              localName.foreach(mergeLocalNames.getOrElseUpdate(id, _))
            }
            mergePhis += MergePhi(param, localIds.zip(materialized))
            param
          }

        // The states of the unwind sites of a block share their names, so a
        // handler looks a name up once per block rather than once per site
        lazy val localNames =
          MergeProcessor.distinctByIdentity(states.map(_.localNames))
        lazy val virtualNames =
          MergeProcessor.distinctByIdentity(states.map(_.virtualNames))

        def localNameOf(local: nir.Local) = if (eval.preserveDebugInfo) {
          debugInfo.localNames
            .get(local)
            .orElse(mergeLocalNames.get(local))
            .orElse(MergeProcessor.findNameOf(localNames)(_.get(local)))
        } else None

        def virtualNameOf(addr: Addr): Option[nir.LocalName] =
          if (eval.preserveDebugInfo) {
            MergeProcessor.findNameOf(virtualNames)(_.get(addr))
          } else None

        /* A box allocated on some of the incoming edges, but not on the
         * others. Merging it would allocate it on all the edges, although
         * it might not be used any more, e.g. a box that was passed by value
         * to an equality test and is needed only to call `equals` of the
         * other operand. The liveness
         * of locals decides then what has to be merged.
         */
        def partiallyAllocatedBox(addr: Addr): Boolean =
          // Most of the heap is not a box: checked first
          states.forall { state =>
            state.heap.getOrNull(addr) match {
              case VirtualInstance(BoxKind, _, _, _) => true
              case _: EscapedInstance                => true
              case _                                 => false
            }
          } &&
            states.exists(_.hasEscaped(addr)) &&
            states.exists(!_.hasEscaped(addr))
        var liveOnly = false

        def computeMerge(): Unit = {
          // `keysIterator` would box every address
          if (!liveOnly && liveLocals != null)
            headState.heap.foreachKey { addr =>
              liveOnly ||= partiallyAllocatedBox(addr)
            }
          def isLive(local: nir.Local) = !liveOnly || liveLocals(local)
          // Allocations reachable from what is still going to be used
          lazy val reachable: mutable.Set[Addr] = {
            val reachable = mutable.Set.empty[Addr]
            incoming.foreach {
              case (_, (args, state)) =>
                val roots = mutable.UnrolledBuffer.empty[nir.Val]
                roots ++= args
                roots ++= entryArgs
                state.locals.foreach { (local, value) =>
                  if (isLive(local)) roots += value
                }
                reachable ++= state.heapClosure(roots.toSeq)
            }
            reachable
          }

          // 1. Merge locals
          def mergeLocal(local: nir.Local, value: nir.Val): Unit = {
            // Runs for every local of every merge: loops, not closures
            var idx = 0
            var inAll = true
            // Most locals have the same value in all the states
            var same = true
            while (inAll && idx < lastFirst.length) {
              val incoming = lastFirst(idx).locals.getOrNull(local)
              if (incoming eq null) inAll = false
              else if (same && !(incoming == value)) same = false
              idx += 1
            }
            if (inAll && same) mergeLocals(local) = value
            else if (inAll) {
              val values = lastFirst.foldLeft(List.empty[nir.Val]) {
                (values, state) => state.locals.getOrNull(local) :: values
              }
              mergeLocals(local) = mergePhi(
                values,
                Some(value.ty),
                localNameOf(local)
              )
            }
          }
          headState.locals.foreach { (local, value) =>
            if (isLive(local)) mergeLocal(local, value)
          }

          // 2. Merge heap
          def includeAddr(addr: Addr): Boolean =
            lastFirst.forall { state => state.heap.contains(addr) }
          def escapes(addr: Addr): Boolean =
            states.exists(_.hasEscaped(addr))

          def skipAddr(addr: Addr): Boolean =
            liveOnly && partiallyAllocatedBox(addr) && !reachable(addr)

          headState.heap.foreachKey { addr =>
            if (includeAddr(addr) && !skipAddr(addr)) {
              val headInstance = headState.deref(addr)
              headInstance match {
                case _ if escapes(addr) =>
                  val values = states.map { s =>
                    s.deref(addr) match {
                      case EscapedInstance(value) => value
                      case _                      => nir.Val.Virtual(addr)
                    }
                  }
                  // The merged value has to be materialized as well
                  mergeHeap(addr) = new EscapedInstance(
                    mergeMaterialized(values, None, virtualNameOf(addr)),
                    headInstance
                  )
                case head: VirtualInstance =>
                  val mergeValues = head.values.zipWithIndex.map {
                    case (_, idx) =>
                      val values = states.map { state =>
                        if (state.hasEscaped(addr)) restart()
                        state.derefVirtual(addr).values(idx)
                      }
                      val bound = head.kind match {
                        case ClassKind => Some(head.cls.fields(idx).ty)
                        case _         => None
                        // No need for bound type since each would be either primitive type or j.l.Object
                      }
                      mergePhi(values, bound, virtualNameOf(addr))
                  }
                  mergeHeap(addr) = head.copy(values = mergeValues)(
                    head.srcPosition,
                    head.scopeId
                  )
                case delayed @ DelayedInstance(op) =>
                  assert(
                    states.forall(s => s.derefDelayed(addr).delayedOp == op)
                  )
                  mergeHeap(addr) = delayed
                case _ => util.unreachable
              }
            }
          }

          // 3. Merge params
          params.zipWithIndex.foreach {
            case (param, idx) =>
              val values = incoming.map {
                case (_, (values, _)) => values(idx)
              }
              mergeLocals(param.id) = mergePhi(
                values,
                Some(param.ty),
                localNameOf(param.id)
              )
          }

          // The entries of the head state that every incoming state has
          def sharedByAll[K, V](
              entries: State => HashMap[K, V]
          ): HashMap[K, V] = {
            val head = entries(headState)
            // Distinct maps other than the head's; many states share one
            val others = new Array[HashMap[K, V]](lastFirst.length)
            var count = 0
            val seen =
              if (head.isEmpty || lastFirst.length <= 8) null
              else
                new java.util.IdentityHashMap[HashMap[K, V], java.lang.Boolean]
            if (head.nonEmpty) lastFirst.foreach { state =>
              val map = entries(state)
              val isNew =
                if (map eq head) false
                else if (seen != null)
                  seen.put(map, java.lang.Boolean.TRUE) == null
                else {
                  var idx = 0
                  while (idx < count && (others(idx) ne map)) idx += 1
                  idx == count
                }
              if (isNew) {
                others(count) = map
                count += 1
              }
            }
            if (count == 0) head
            else
              head.filter {
                case (key, value) =>
                  var idx = 0
                  while (idx < count &&
                      others(idx).getOrElse[Any](key, null) == value) idx += 1
                  idx == count
              }
          }

          // 4. Merge delayed ops
          val delayedInAll = sharedByAll(_.delayed)
          mergeDelayed =
            if (mergeDelayed.isEmpty) delayedInAll
            else mergeDelayed ++ delayedInAll

          // 5. Merge emitted ops
          mergeEmitted = sharedByAll(_.emitted)
        }

        def restart(): Nothing =
          throw MergeProcessor.Restart

        // Retry until no new escapes are found
        var retries = 0
        while ({
          retries += 1
          mergeFresh = nir.Fresh(merge.id)
          // Nothing to clear the first time
          if (retries > 1) {
            mergeLocals.clear()
            mergeLocalNames.clear()
            mergeHeap.clear()
            mergePhis.clear()
            mergeDelayed = HashMap.empty
            mergeEmitted = HashMap.empty
            newEscapes.clear()
            mergedBoxes.clear()
            mergeVirtualNames.clear()
          }
          try computeMerge()
          catch { case MergeProcessor.Restart => () }
          if (retries > 128) {
            throw BailOut("too many state merge retries")
          }
          newEscapes.nonEmpty
        }) ()

        // Wrap up anre rturn a new merge state

        if (eval.preserveDebugInfo) {
          localNames.foreach(mergeLocalNames.addMissing(_))
          virtualNames.foreach(mergeVirtualNames.addMissing(_))
        }
        val mergeState = new State(
          merge,
          inOuterRegion,
          blockFresh,
          mergeHeap,
          mergeLocals,
          if (eval.preserveDebugInfo) mergeLocalNames else null,
          if (eval.preserveDebugInfo) mergeVirtualNames else null
        )(eval.preserveDebugInfo)
        mergeState.emit = new nir.InstructionBuilder()(mergeFresh)
        mergeState.fresh = mergeFresh
        mergeState.delayed = mergeDelayed
        mergeState.emitted = mergeEmitted
        (mergePhis.toSeq, mergeState)
    }
  }

  def done(): Boolean =
    todo.isEmpty()

  def invalidate(rootBlock: MergeBlock): Unit = {
    val invalid = mutable.Map.empty[nir.Local, MergeBlock]

    def visitBlock(from: MergeBlock, block: MergeBlock): Unit = {
      val fromName = from.label.id
      val name = block.label.id
      if (!invalid.contains(name)) {
        if (offsets(name) > offsets(fromName)) {
          invalid(name) = block
          if (block.cf != null) {
            visitCf(from, block.cf)
          }
          block.trampolines.foreach(trampoline => visitCf(from, trampoline.cf))
        }
      }
    }

    def visitLabel(from: MergeBlock, next: nir.Next.Label): Unit =
      visitBlock(from, findMergeBlock(next.id))

    def visitCf(from: MergeBlock, cf: nir.Inst.Cf): Unit = {
      cf match {
        case _: nir.Inst.Ret =>
          ()
        case nir.Inst.Jump(next: nir.Next.Label) =>
          visitLabel(from, next)
        case nir.Inst.If(
              _,
              thenNext: nir.Next.Label,
              elseNext: nir.Next.Label
            ) =>
          visitLabel(from, thenNext)
          visitLabel(from, elseNext)
        case nir.Inst.Switch(_, defaultNext: nir.Next.Label, cases) =>
          visitLabel(from, defaultNext)
          cases.foreach {
            case nir.Next.Case(_, caseNext: nir.Next.Label) =>
              visitLabel(from, caseNext)
            case _ =>
              unreachable
          }
        // Unwind edges go through the trampolines of the block
        case _: nir.Inst.Throw | _: nir.Inst.Unreachable =>
          ()
        case _ =>
          unreachable
      }
    }

    if (rootBlock.cf != null) {
      visitCf(rootBlock, rootBlock.cf)
    }
    rootBlock.trampolines.foreach { trampoline =>
      visitCf(rootBlock, trampoline.cf)
    }

    invalid.values.foreach { block =>
      dropTrampolines(block)
      block.incoming = block.incoming.filter {
        case (name, _) =>
          !invalid.contains(name)
      }
      block.outgoing.clear()
      block.phis = null
      block.start = null
      block.end = null
      block.cf = null
    }

    retainTodo(!invalid.contains(_))
  }

  def updateDirectSuccessors(block: MergeBlock): Unit = {
    def nextLabel(next: nir.Next.Label): Unit = {
      val nextMergeBlock = findMergeBlock(next.id)
      block.outgoing(next.id) = nextMergeBlock
      nextMergeBlock.incoming(block.label.id) = (next.args, block.end)
      enqueue(next.id)
    }
    block.end.takers = takersOf(block.cf)
    block.cf match {
      case _: nir.Inst.Ret =>
        ()
      case nir.Inst.Jump(next: nir.Next.Label) =>
        nextLabel(next)
      case nir.Inst.If(_, thenNext: nir.Next.Label, elseNext: nir.Next.Label) =>
        nextLabel(thenNext)
        nextLabel(elseNext)
      case nir.Inst.Switch(_, defaultNext: nir.Next.Label, cases) =>
        nextLabel(defaultNext)
        cases.foreach {
          case nir.Next.Case(_, caseNext: nir.Next.Label) =>
            nextLabel(caseNext)
          case _ =>
            unreachable
        }
      // Unwind edges go through the trampolines of the block
      case _: nir.Inst.Throw | _: nir.Inst.Unreachable =>
        ()
      case _ =>
        unreachable
    }
  }

  /* When this block is the only predecessor of every successor, each merges
   * the end state exactly once, so the last one may take it over.
   */
  private def takersOf(cf: nir.Inst.Cf): Int = cf match {
    case nir.Inst.Jump(next: nir.Next.Label) if hasOneRef(next.id) => 1
    case nir.Inst.If(_, thenNext: nir.Next.Label, elseNext: nir.Next.Label)
        if hasOneRef(thenNext.id) && hasOneRef(elseNext.id) =>
      2
    case _ => 0
  }

  private def dropTrampolines(block: MergeBlock): Unit = {
    block.trampolines.foreach { trampoline =>
      trampoline.outgoing.valuesIterator.foreach(
        _.incoming -= trampoline.label.id
      )
    }
    block.trampolines.clear()
  }

  /** Connects the unwind sites of a block that has just been evaluated to their
   *  handlers, each through a trampoline of its own.
   */
  private def addTrampolines(block: MergeBlock): Unit = {
    val scopeId = scopeMapping(nir.ScopeId.TopLevel)
    block.end.sites.foreach { site =>
      site.handler match {
        case nir.Next.Unwind(exc, nir.Next.Label(handlerName, handlerArgs)) =>
          implicit val pos: nir.SourcePosition = block.cfPos
          val state = site.state()
          val params = site match {
            case _: UnwindSite.Unwinding =>
              val param = nir.Val.Local(state.fresh(), nir.Rt.Throwable)
              state.storeLocal(exc.id, param)
              Seq(param)
            case site: UnwindSite.Thrown =>
              state.storeLocal(exc.id, site.value)
              Seq.empty
          }
          val args = handlerArgs.map(eval.eval(_)(state, pos, scopeId))

          // Named with an id no label of the method can have
          val name = nir.Local(-site.trampoline.id)
          val trampoline =
            new MergeBlock(nir.Inst.Label(name, params), site.trampoline)
          val handler = findMergeBlock(handlerName)
          trampoline.phis = params.map(MergePhi(_, Seq.empty))
          trampoline.end = state
          trampoline.cf = nir.Inst.Jump(nir.Next.Label(handlerName, args))
          trampoline.incoming(block.label.id) = (Seq.empty, block.end)
          trampoline.outgoing(handlerName) = handler
          block.outgoing(name) = trampoline
          block.trampolines += trampoline
          handler.incoming(name) = (args, state)
          enqueue(handlerName)
        case _ =>
          // Passed to the caller when this method is inlined
          ()
      }
    }
  }

  def visit(
      block: MergeBlock,
      newPhis: Seq[MergePhi],
      newState: State
  ): Unit = {
    if (block.invalidations > 128) {
      throw BailOut("too many block invalidations")
    } else {
      if (block.invalidations > 0) {
        invalidate(block)
      }
      block.invalidations += 1
    }
    dropTrampolines(block)

    // Compared with the state of a later merge, see `advance`
    if (offsets(block.label.id) >= firstLoopOffset)
      block.start = newState.snapshot()
    else assert(block.cf == null, "a block before the loops is evaluated once")
    block.end = newState
    block.cf = eval.run(
      insts = insts,
      offsets = offsets,
      from = block.label.id,
      debugInfo = debugInfo,
      scopeMapping = scopeMapping
    )(newState)
    block.outgoing.clear()
    updateDirectSuccessors(block)
    addTrampolines(block)

    retainTodo(findMergeBlock(_).incoming.nonEmpty)
  }

  def advance(): Unit = {
    val head = todo.nextSetBit(todoFrom)
    val block = findMergeBlock(labelAt(head).id)
    todo.clear(head)
    todoFrom = head + 1
    val (newPhis, newState) = merge(block)
    block.phis = newPhis

    if (block.start == null || !block.start.matches(newState)) {
      visit(block, newPhis, newState)
    }
  }

  def toSeq(retTy: nir.Type): Seq[MergeBlock] = {
    // In the order of their labels
    val sortedBlocks: Seq[MergeBlock] = {
      val result = Vector.newBuilder[MergeBlock]
      insts.foreach {
        case label: nir.Inst.Label =>
          val block = blocks.getOrNull(label.id)
          // A label defined twice has the block of its last definition
          if (block != null && (block.label eq label) && block.cf != null)
            result += block
        case _ => ()
      }
      result.result()
    }

    val retMergeBlocks = sortedBlocks.collect {
      case block if block.cf.isInstanceOf[nir.Inst.Ret] =>
        block
    }

    // The entry block comes first, whatever it ends with
    val entryBlock = sortedBlocks.head
    def isExceptional(block: MergeBlock): Boolean = {
      val cf = block.cf
      (block ne entryBlock) &&
        (cf.isInstanceOf[nir.Inst.Unreachable] || cf
          .isInstanceOf[nir.Inst.Throw])
    }

    /* A trampoline comes right before its handler. When the method is
     * inlined its blocks are visited in this order, and a handler that
     * preceded a trampoline would be visited before that predecessor is
     * known, as the header of a loop is, and once more afterwards.
     */
    val trampolinesTo =
      mutable.Map.empty[nir.Local, mutable.UnrolledBuffer[MergeBlock]]
    sortedBlocks.foreach(_.trampolines.foreach { trampoline =>
      trampoline.cf match {
        case nir.Inst.Jump(nir.Next.Label(handler, _)) =>
          trampolinesTo.getOrElseUpdate(
            handler,
            mutable.UnrolledBuffer.empty[MergeBlock]
          ) += trampoline
        case _ => unreachable
      }
    })
    val orderedBlocks = mutable.UnrolledBuffer.empty[MergeBlock]
    def addWithTrampolines(blocks: Seq[MergeBlock]): Unit =
      blocks.foreach { block =>
        trampolinesTo.remove(block.label.id).foreach(orderedBlocks ++= _)
        orderedBlocks += block
      }

    addWithTrampolines(sortedBlocks.filterNot(isExceptional))

    // Inlining expects at most one block that returns.
    // If the discovered blocks contain more than one,
    // we must merge them together using a synthetic block.
    if (doInline && retMergeBlocks.size > 1) {
      val tys = retMergeBlocks.map { block =>
        val nir.Inst.Ret(v) = block.cf: @unchecked
        implicit val state: State = block.end
        v match {
          case InstanceRef(ty) => ty
          case _               => v.ty
        }
      }

      // Create synthetic label and block where all returning blocks
      // are going tojump to. Synthetics names must be fresh relative
      // to the source instructions, not relative to generated ones.
      val syntheticFresh = nir.Fresh(insts.toSeq)
      implicit val synthticPos: nir.SourcePosition = orderedBlocks.last.cfPos
      val syntheticParam =
        nir.Val.Local(syntheticFresh(), Sub.lub(tys, Some(retTy)))
      val syntheticLabel =
        nir.Inst.Label(syntheticFresh(), Seq(syntheticParam))
      val resultMergeBlock = newMergeBlock(syntheticLabel)
      blocks(syntheticLabel.id) = resultMergeBlock
      orderedBlocks += resultMergeBlock

      // Update all returning blocks to jump to result block,
      // and update incoming/outgoing edges to include result block.
      retMergeBlocks.foreach { block =>
        val nir.Inst.Ret(v) = block.cf: @unchecked
        block.cf =
          nir.Inst.Jump(nir.Next.Label(syntheticLabel.id, Seq(v)))(block.cfPos)
        block.outgoing(syntheticLabel.id) = resultMergeBlock
        resultMergeBlock.incoming(block.label.id) = (Seq(v), block.end)
      }

      // Perform merge of all incoming edges to compute
      // state and phis in the resulting block. Synthetic
      // param value must be evaluated in end state as it
      // might be eliminated after merge processing.
      val (phis, state) = merge(resultMergeBlock)
      val syntheticScopeId: nir.ScopeId = scopeMapping(nir.ScopeId.TopLevel)
      resultMergeBlock.phis = phis
      resultMergeBlock.end = state
      resultMergeBlock.cf = nir.Inst.Ret(
        eval.eval(syntheticParam)(state, synthticPos, syntheticScopeId)
      )
    }

    addWithTrampolines(sortedBlocks.filter(isExceptional))
    assert(trampolinesTo.isEmpty, "a trampoline jumps to a handler")
    orderedBlocks.toList
  }
}

private[interflow] object MergeProcessor {
  case object Restart extends Exception with scala.util.control.NoStackTrace

  /** A value entering a merge, seen as a box. */
  private sealed abstract class IncomingBox
  private object IncomingBox {

    /** A box of class `cls` that is not allocated yet. It is `instantiated` if
     *  created with `new`, e.g. by pointer arithmetic, rather than by boxing
     *  `value`.
     */
    final case class Pending(
        cls: Class,
        value: nir.Val,
        instantiated: Boolean,
        instance: Instance
    ) extends IncomingBox

    /** A value that exists at runtime; whether it is a box depends on its type.
     */
    final case class Allocated(value: nir.Val) extends IncomingBox

    /** Boxes of JVM primitives are objects with identity when created with
     *  `new`, unlike the boxes of the native value types.
     */
    private val identityBoxes: Set[nir.Global] = nir.Type.boxClasses.collect {
      case name @ nir.Global.Top(id) if id.startsWith("java.lang.") => name
    }.toSet

    def hasIdentity(cls: Class): Boolean = identityBoxes.contains(cls.name)

    /** None if `value` is a virtual value that cannot be merged as a box. */
    def apply(value: nir.Val)(implicit
        state: State,
        analysis: ReachabilityAnalysis.Result
    ): Option[IncomingBox] = value match {
      case nir.Val.Virtual(addr) =>
        state.deref(addr) match {
          case instance @ VirtualInstance(
                kind @ (BoxKind | ClassKind),
                cls,
                Array(value),
                None
              )
              if nir.Type.boxClasses.contains(cls.name) &&
                !(kind == ClassKind && hasIdentity(cls)) =>
            Some(Pending(cls, value, kind == ClassKind, instance))
          // Boxing of a pointer is delayed rather than virtual: null boxes
          // to null.
          case instance @ DelayedInstance(
                nir.Op.Box(nir.Type.Ref(ClassRef(cls), _, _), value)
              ) =>
            Some(Pending(cls, value, instantiated = false, instance))
          case EscapedInstance(value) =>
            Some(Allocated(value))
          case _ =>
            None
        }
      case _ =>
        Some(Allocated(value))
    }
  }

  /* To mitigate risk of duplicated ids each merge block uses a dedicated
   *  namespace. Translation to the new namespace is performed by multiplicating
   *  id by value of MergeBlockOffset. This adds a restriction for maximal number
   *  of instructions within a function to no larger than value of MergeBlockOffset.
   */
  private[interflow] val MergeBlockOffset = 1000000L

  /** Name of a new block of the method whose blocks `blockFresh` names. */
  def newBlockId(blockFresh: nir.Fresh): nir.Local =
    nir.Local(blockFresh().id * MergeBlockOffset)

  def fromEntry(
      insts: Array[nir.Inst],
      args: Seq[nir.Val],
      debugInfo: DebugInfo,
      state: State,
      doInline: Boolean,
      blockFresh: nir.Fresh,
      eval: Eval,
      parentScopeId: nir.ScopeId,
      inOuterRegion: Boolean,
      frame: Frame
  )(implicit analysis: ReachabilityAnalysis.Result): MergeProcessor = {
    val builder =
      new MergeProcessor(
        insts = insts,
        debugInfo = debugInfo,
        blockFresh = blockFresh,
        doInline = doInline,
        eval = eval,
        inOuterRegion = inOuterRegion,
        frame = frame,
        scopeMapping = createScopeMapping(
          state = state,
          lexicalScopes = debugInfo.lexicalScopes,
          preserveDebugInfo = eval.preserveDebugInfo,
          doInline = doInline,
          parentScopeId = parentScopeId,
          interflow = eval.interflow
        )
      )
    val entryName = insts.head.asInstanceOf[nir.Inst.Label].id
    val entryMergeBlock = builder.findMergeBlock(entryName)
    val entryState = new State(entryMergeBlock.id, inOuterRegion, blockFresh)(
      eval.preserveDebugInfo
    )
    entryState.inherit(state, args)

    entryMergeBlock.incoming(nir.Local(-1)) = (args, entryState)
    if (doInline) builder.entryArgs = args
    builder.enqueue(entryName)
    builder
  }

  private val emptyScopeMapping: nir.ScopeId => nir.ScopeId = _ =>
    nir.ScopeId.TopLevel
  private def createScopeMapping(
      state: State,
      lexicalScopes: Seq[DebugInfo.LexicalScope],
      preserveDebugInfo: Boolean,
      doInline: Boolean,
      parentScopeId: nir.ScopeId,
      interflow: Interflow
  ): nir.ScopeId => nir.ScopeId = {
    if (!preserveDebugInfo) emptyScopeMapping
    else {
      val freshScope = interflow.currentFreshScope.get
      val scopes = interflow.currentLexicalScopes.get
      val mapping = mutable.Map.empty[nir.ScopeId, nir.ScopeId]
      def newMappingOf(scopeId: nir.ScopeId): nir.ScopeId =
        mapping.getOrElseUpdate(scopeId, nir.ScopeId.of(freshScope()))

      if (doInline) lexicalScopes.foreach {
        case scope @ DebugInfo.LexicalScope(id, parent, _) =>
          val newScope = scope.copy(
            id = newMappingOf(id),
            parent = if (id.isTopLevel) parentScopeId else newMappingOf(parent)
          )
          scopes += newScope
      }
      else {
        lexicalScopes.foreach {
          case scope @ DebugInfo.LexicalScope(id, parent, _) =>
            scopes += scope
            mapping(id) = id
            mapping(parent) = parent
        }
        // Skip N-1 fresh names to prevent duplicate ids, -1 stands for ScopeId.TopLevel
        freshScope.skip(lexicalScopes.size - 1)
      }
      mapping
    }
  }

  private def findNameOf[Names](names: Seq[Names])(
      extract: Names => Option[nir.LocalName]
  ): Option[nir.LocalName] =
    names.iterator.map(extract(_)).collectFirst { case Some(v) => v }

  /** Keeps one of the values that are the same object. The states of the unwind
   *  sites of a block share the names of the block.
   */
  private val Tuple2Name = nir.Global.Top("scala.Tuple2")

  private def isVirtualTuple2Class(name: nir.Global): Boolean = name match {
    case Tuple2Name => true
    case nir.Global.Top(id) =>
      id.startsWith("scala.Tuple2$mc") && id.endsWith("$sp")
    case _ => false
  }

  def distinctByIdentity[T <: AnyRef](values: Seq[T]): Seq[T] = {
    val seen = new java.util.IdentityHashMap[T, T]
    values.filter(value => seen.put(value, value) == null)
  }
}
