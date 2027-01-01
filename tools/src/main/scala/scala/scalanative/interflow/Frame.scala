package scala.scalanative
package interflow

import scala.collection.mutable

/** What the frame of the method being optimized holds, counting the callees
 *  inlined into it so far.
 *
 *  A stack allocation outside of the entry block makes a frame dynamically
 *  sized, and such a frame cannot be relocated when a virtual thread is
 *  suspended in it. Lowering moves the allocations of a fixed size to the entry
 *  block (see codegen.StaticStackallocs), but not the ones a loop carries to
 *  its next iteration, and not the ones of a dynamic size. Before exception
 *  handlers were evaluated nothing was inlined into a method that has them, nor
 *  such a method into another one. Methods that suspend in a synchronized
 *  block, where the monitor allocates on the stack, rely on it. So inlining
 *  never brings handlers and stack allocations together in a frame, whichever
 *  comes first.
 *
 *  The exception are callees whose allocations are transient (see
 *  `Frame.allocatesTransiently`), such as the slot of the expected value of a
 *  compare-and-swap. When they are inlined next to handlers, their allocations
 *  are made in the entry block of the frame instead, where they have a fixed
 *  place whatever the control flow around them.
 *
 *  It is created for a method by `Opt`, shared with the callees inlined into
 *  it, and only `Inline` updates it. A callee stays recorded when the block of
 *  its call is evaluated again, which only makes inlining more careful.
 */
private[interflow] final class Frame(
    private var hasHandlers: Boolean,
    private var hasStackallocs: Boolean,
    targetFeatures: Seq[String]
) {
  private var hoisting = false
  private val entryAllocations = mutable.ListBuffer.empty[nir.Inst.Let]

  /** Whether inlining a callee keeps handlers and stack allocations apart. A
   *  frame that has both already takes more handlers.
   */
  def admits(callee: nir.Defn.Define): Boolean = {
    val handlesNextToAllocations =
      callee.hasUnwind && hasStackallocs && !hasHandlers
    (!allocatesNextToHandlers(callee) || Frame.allocatesTransiently(callee)) &&
      !handlesNextToAllocations
  }

  /** Whether the code of a callee can run in this method, which is compiled
   *  only for the CPU features that it declares.
   */
  def hasFeaturesOf(callee: nir.Defn.Define): Boolean =
    callee.attrs.targetFeatures.forall(targetFeatures.contains)

  /** Whether this method is compiled for CPU features that a callee does not
   *  declare.
   */
  def hasMoreFeaturesThan(callee: nir.Defn.Define): Boolean =
    !targetFeatures.forall(callee.attrs.targetFeatures.contains)

  private def allocatesNextToHandlers(callee: nir.Defn.Define): Boolean =
    callee.hasStackalloc && (hasHandlers || callee.hasUnwind)

  /** Records a callee admitted by `admits` and evaluates its body. */
  def inlining[T](callee: nir.Defn.Define)(body: => T): T = {
    val hoists = allocatesNextToHandlers(callee)
    hasHandlers ||= callee.hasUnwind
    hasStackallocs ||= callee.hasStackalloc && !hoists
    val outer = hoisting
    hoisting = hoists
    try body
    finally hoisting = outer
  }

  /** Whether the stack allocations being evaluated go to the entry block. Only
   *  callees whose allocations are transient are evaluated that way: a callee
   *  inlined into them that allocates is either evaluated that way too, or not
   *  inlined, as the frame has handlers by then.
   */
  def hoistsStackallocs: Boolean = hoisting

  /** Allocates a slot in the entry block. */
  def allocateInEntry(id: nir.Local, op: nir.Op.Stackalloc)(implicit
      srcPosition: nir.SourcePosition
  ): nir.Val.Local = {
    entryAllocations += nir.Inst.Let(id, op, nir.Next.None)(
      srcPosition,
      nir.ScopeId.TopLevel
    )
    nir.Val.Local(id, op.resty)
  }

  /** Instructions of the method with the slots allocated in its entry block.
   *  The slots of the evaluations that were discarded are left out.
   */
  def withEntryAllocations(insts: Seq[nir.Inst]): Seq[nir.Inst] =
    if (entryAllocations.isEmpty) insts
    else {
      val allocated = entryAllocations.iterator.map(_.id).toSet
      val used = mutable.Set.empty[nir.Local]
      val uses = new nir.Traverse {
        override def onVal(value: nir.Val): Unit = value match {
          case nir.Val.Local(id, _) => if (allocated.contains(id)) used += id
          case _                    => super.onVal(value)
        }
      }
      uses.onInsts(insts)
      val slots = entryAllocations.filter(inst => used.contains(inst.id))
      insts.head +: (slots.toList ++ insts.tail)
    }
}

private[interflow] object Frame {
  def of(defn: nir.Defn.Define): Frame =
    new Frame(
      defn.hasUnwind,
      defn.hasStackalloc,
      defn.attrs.targetFeatures
    )

  /** Whether every stack allocation of a method is a single element whose
   *  address is used only in the block that allocates it, and does not leave
   *  it: not stored, returned or passed to another block, neither are the
   *  values computed from it, such as an integer or an aggregate holding it. An
   *  execution of the allocation is then done with its slot before the next
   *  one, and a single slot allocated in the entry block of the frame serves
   *  all of them.
   *
   *  The address may be passed to a call, which is assumed not to keep it past
   *  the end of the execution of the allocation: the same is assumed when the
   *  allocation is in a loop and the stack is restored at every iteration (see
   *  MergePostProcessor), and the slot of a callee that is not inlined is gone
   *  once it returns. The address may still come back from the call through the
   *  slot itself, which is then tracked.
   */
  def allocatesTransiently(defn: nir.Defn.Define): Boolean = {
    // Addresses of the allocations and the values derived from them in the
    // same block, with that block. A block may come before the ones it is
    // dominated by, so they are all found before their uses are checked
    val addresses = mutable.Map.empty[nir.Local, nir.Local]
    var block = nir.Local(-1)
    var mentioned = false
    var escapes = false
    val uses = new nir.Traverse {
      override def onVal(value: nir.Val): Unit = value match {
        case nir.Val.Local(id, _) =>
          addresses.get(id).foreach { owner =>
            mentioned = true
            if (owner != block) escapes = true
          }
        case _ => super.onVal(value)
      }
    }
    def mentions(f: => Unit): Boolean = {
      mentioned = false
      f
      mentioned
    }
    def isSlot(op: nir.Op.Stackalloc) =
      op.n == nir.Val.Size(1) && nir.Val.Zero(op.ty).canonicalize.isCanonical

    // Whether a call of the current block was given an address, and may have
    // stored it, encoded, in the slot
    var exposed = false
    defn.insts.foreach {
      case nir.Inst.Label(id, _) =>
        block = id
        exposed = false
      case nir.Inst.Let(id, op: nir.Op.Stackalloc, _) =>
        if (isSlot(op)) addresses(id) = block else escapes = true
      // Any value computed from an address may tell where the slot is: an
      // integer, an aggregate, what a call returns, what is loaded through
      // the address once a call has been given one. Not a comparison, the
      // status a call returns, or a primitive loaded before such a call
      case nir.Inst.Let(id, op, _) =>
        val opaque = op match {
          case _: nir.Op.Comp => true
          case _: nir.Op.Call =>
            op.resty == nir.Type.Bool || op.resty == nir.Type.Unit
          case _: nir.Op.Load =>
            !exposed && !nir.Type.isPtrType(op.resty)
          case _ => false
        }
        val derived = mentions(uses.onOp(op))
        if (derived && !opaque) addresses(id) = block
        if (derived && op.isInstanceOf[nir.Op.Call]) exposed = true
      case _ => ()
    }
    val iter = defn.insts.iterator
    while (!escapes && iter.hasNext) iter.next() match {
      case nir.Inst.Label(id, _) =>
        block = id
      case nir.Inst.Let(_, op, unwind) =>
        // An address stored in memory may be read after the slot is reused
        val stored = op match {
          case nir.Op.Store(_, _, value, _, _, _) => mentions(uses.onVal(value))
          case _: nir.Op.Fieldstore | _: nir.Op.Arraystore |
              _: nir.Op.Varstore =>
            mentions(uses.onOp(op))
          case _ => false
        }
        if (stored || mentions(uses.onNext(unwind))) escapes = true
        else uses.onOp(op)
      case inst =>
        if (mentions(uses.onInst(inst))) escapes = true
    }
    !escapes
  }
}
