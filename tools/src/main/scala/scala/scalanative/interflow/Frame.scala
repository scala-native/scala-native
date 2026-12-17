package scala.scalanative
package interflow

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
 *  It is created for a method by `Opt`, shared with the callees inlined into
 *  it, and only `Inline` updates it. A callee stays recorded when the block of
 *  its call is evaluated again, which only makes inlining more careful.
 */
private[interflow] final class Frame(
    private var hasHandlers: Boolean,
    private var hasStackallocs: Boolean
) {

  /** Whether inlining a callee keeps handlers and stack allocations apart. A
   *  frame that has both already takes more handlers.
   */
  def admits(callee: nir.Defn.Define): Boolean = {
    val allocatesNextToHandlers =
      callee.hasStackalloc && (hasHandlers || callee.hasUnwind)
    val handlesNextToAllocations =
      callee.hasUnwind && hasStackallocs && !hasHandlers
    !allocatesNextToHandlers && !handlesNextToAllocations
  }

  def inlined(callee: nir.Defn.Define): Unit = {
    hasHandlers ||= callee.hasUnwind
    hasStackallocs ||= callee.hasStackalloc
  }
}

private[interflow] object Frame {
  def of(defn: nir.Defn.Define): Frame =
    new Frame(defn.hasUnwind, defn.hasStackalloc)
}
