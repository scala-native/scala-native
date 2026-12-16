// scalafmt: { maxColumn = 120 }
package scala.scalanative.codegen.llvm.ir

import scala.collection.mutable

/** The growable buffers of the function being built, kept by the module builder and reused: building a function
 *  allocates for what it keeps only.
 */
private[ir] final class FunctionScratch {
  val localTypes = new IntBuf(256)
  val localNames = new LongBuf(256)
  var defined = new Array[Boolean](256)

  // The instructions of all blocks, block after block
  val insts = new mutable.ArrayBuffer[Inst](1024)
  val results = new IntBuf(1024)
  val debugLocs = new IntBuf(1024)
  // Of each instruction if any has some, else empty
  val attachments = new IntBuf(1024)
  val attachmentPool = new IntBuf(64)

  val blockNames = new LongBuf(64)
  // Index of the first instruction, -1 until started
  val blockStarts = new IntBuf(64)
  val blockOrder = new IntBuf(64)

  val locLine = new LongBuf(64)
  val locColumn = new LongBuf(64)
  val locScope = new IntBuf(64)
  val locInlinedAt = new IntBuf(64)
  val locSlot = new IntBuf(64)
  var probeLine, probeColumn = 0L
  var probeScope, probeInlinedAt = 0
  val locSet = new IdHashSet(64) {
    protected def hashOf(id: Int): Int =
      FunctionScratch.locHash(locLine(id), locColumn(id), locScope(id), locInlinedAt(id))
    protected def matchesProbe(id: Int): Boolean =
      locLine(id) == probeLine && locColumn(id) == probeColumn &&
        locScope(id) == probeScope && locInlinedAt(id) == probeInlinedAt
  }

  val constantsUsed = new IntBuf(256)

  def clear(): Unit = {
    java.util.Arrays.fill(defined, 0, math.min(localTypes.size, defined.length), false)
    localTypes.clear()
    localNames.clear()
    insts.clear()
    results.clear()
    debugLocs.clear()
    attachments.clear()
    attachmentPool.clear()
    blockNames.clear()
    blockStarts.clear()
    blockOrder.clear()
    locLine.clear()
    locColumn.clear()
    locScope.clear()
    locInlinedAt.clear()
    locSlot.clear()
    locSet.clear()
    constantsUsed.clear()
  }
}
private[ir] object FunctionScratch {
  def locHash(line: Long, column: Long, scope: Int, inlinedAt: Int): Int =
    Hash.mix(Hash.mix(Hash.mix(Hash.mix(Hash.Seed, line), column), scope), inlinedAt)
}
