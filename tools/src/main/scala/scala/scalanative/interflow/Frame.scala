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
    private var hasStackallocs: Boolean
) {
  private var hoisting = false
  private val entryAllocations = mutable.ListBuffer.empty[nir.Inst.Let]

  /** Whether inlining a callee keeps handlers and stack allocations apart. A
   *  frame that has both already takes more handlers.
   */
  def admits(callee: nir.Defn.Define): Boolean = {
    val allocatesNextToHandlers =
      callee.hasStackalloc && (hasHandlers || callee.hasUnwind) &&
        !Frame.allocatesTransiently(callee)
    val handlesNextToAllocations =
      callee.hasUnwind && hasStackallocs && !hasHandlers
    !allocatesNextToHandlers && !handlesNextToAllocations
  }

  /** Records a callee admitted by `admits` and evaluates its body. */
  def inlining[T](callee: nir.Defn.Define)(body: => T): T = {
    val hoists = callee.hasStackalloc && (hasHandlers || callee.hasUnwind)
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
    new Frame(defn.hasUnwind, defn.hasStackalloc)

  /** Whether every stack allocation of a method is a single element whose
   *  address is used only in the block that allocates it, and does not leave
   *  it: not stored, returned or passed to another block. An execution of the
   *  allocation is then done with its slot before the next one, and a single
   *  slot allocated in the entry block of the frame serves all of them.
   *
   *  The address may be passed to a call, as it is when the allocation is in a
   *  loop and the stack is restored at every iteration (see
   *  MergePostProcessor).
   */
  def allocatesTransiently(defn: nir.Defn.Define): Boolean = {
    // Addresses of the allocations and the pointers derived from them, with
    // the block they are defined in
    val addresses = mutable.Map.empty[nir.Local, nir.Local]
    var block = nir.Local(-1)
    var escapes = false
    val mentions = mutable.ListBuffer.empty[nir.Local]
    val collect = new nir.Traverse {
      override def onVal(value: nir.Val): Unit = value match {
        case nir.Val.Local(id, _) if addresses.contains(id) =>
          if (addresses(id) != block) escapes = true
          mentions += id
        case _ => super.onVal(value)
      }
    }
    def mentioned(f: => Unit): Boolean = {
      mentions.clear()
      f
      mentions.nonEmpty
    }
    val iter = defn.insts.iterator
    while (!escapes && iter.hasNext) iter.next() match {
      case nir.Inst.Label(id, _) =>
        block = id
      case nir.Inst.Let(id, nir.Op.Stackalloc(ty, size), _) =>
        val zeroed = nir.Val.Zero(ty).canonicalize.isCanonical
        if (size == nir.Val.Size(1) && zeroed) addresses(id) = block
        else escapes = true
      case inst @ nir.Inst.Let(_, nir.Op.Store(_, ptr, value, _), unwind) =>
        if (mentioned(collect.onVal(value)) || mentioned(
              collect.onNext(unwind)
            ))
          escapes = true
        else collect.onVal(ptr)
      case inst @ nir.Inst.Let(id, op, unwind) =>
        if (mentioned(collect.onNext(unwind))) escapes = true
        else if (mentioned(collect.onOp(op))) op match {
          // What is loaded is the content of the slot, not its address
          case _: nir.Op.Load => ()
          case _ => if (nir.Type.isPtrType(op.resty)) addresses(id) = block
        }
      case inst =>
        if (mentioned(collect.onInst(inst))) escapes = true
    }
    !escapes
  }
}
