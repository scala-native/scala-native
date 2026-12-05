package scala.scalanative
package interflow

import scala.annotation.tailrec
import scala.collection.mutable

private[interflow] final class MergeBlock(
    val label: nir.Inst.Label,
    val id: nir.Local
) {

  var incoming = mutable.Map.empty[nir.Local, (Seq[nir.Val], State)]
  var outgoing = mutable.Map.empty[nir.Local, MergeBlock]
  var phis: Seq[MergePhi] = _
  var start: State = _
  var end: State = _
  var cf: nir.Inst.Cf = _
  var invalidations: Int = 0
  // Blocks that the instructions of this block unwind to, see UnwindSite
  val trampolines = mutable.UnrolledBuffer.empty[MergeBlock]
  implicit def cfPos: nir.SourcePosition = {
    if (cf != null) cf.pos
    else label.pos
  }
  private var stackSavePtr: Option[nir.Val.Local] = None
  private[interflow] var emitStackSaveOp = false
  private[interflow] var emitStackRestoreFromBlocks: List[MergeBlock] = Nil

  /* Values that each predecessor passes to the phis of this block, in the
   * order of the phis. A handler has a predecessor per unwind site, and
   * looking the values of each of them up in every phi is quadratic in the
   * number of sites.
   */
  private var indexedPhis: Seq[MergePhi] = _
  private var phiValues: mutable.Map[nir.Local, mutable.ArrayBuffer[nir.Val]] =
    null
  private def phiValuesFrom(pred: nir.Local): Seq[nir.Val] = {
    if (indexedPhis ne phis) {
      val values = mutable.Map.empty[nir.Local, mutable.ArrayBuffer[nir.Val]]
      phis.foreach { phi =>
        phi.incoming.foreach {
          case (id, value) =>
            values.getOrElseUpdate(id, mutable.ArrayBuffer.empty) += value
        }
      }
      phiValues = values
      indexedPhis = phis
    }
    phiValues.get(pred).fold(Seq.empty[nir.Val])(_.toSeq)
  }

  def toInsts(): Seq[nir.Inst] = toInstsCached
  private lazy val toInstsCached: Seq[nir.Inst] = {
    import Interflow.LLVMIntrinsics._
    val block = this
    val result = new nir.InstructionBuilder()(nir.Fresh(0))

    def mergeNext(next: nir.Next.Label): nir.Next.Label = {
      val nextBlock = outgoing(next.id)
      nir.Next.Label(nextBlock.id, nextBlock.phiValuesFrom(block.label.id))
    }
    val params = block.phis.map(_.param)
    result.label(block.id, params)

    if (emitStackSaveOp) {
      val id = block.end.fresh()
      if (emitIfMissing(
            id = id,
            op = nir.Op.Call(StackSaveSig, StackSave, Nil)
          )(result, block)) {
        block.stackSavePtr = Some(nir.Val.Local(id, nir.Type.Ptr))
      }
    }
    block.emitStackRestoreFromBlocks
      .filterNot(block == _)
      .flatMap(_.stackSavePtr)
      .distinct
      .foreach { stackSavePtr =>
        emitIfMissing(
          end.fresh(),
          nir.Op.Call(StackRestoreSig, StackRestore, Seq(stackSavePtr))
        )(result, block)
      }

    result ++= block.end.emit
    block.cf match {
      case ret: nir.Inst.Ret =>
        result += ret
      case nir.Inst.Jump(next: nir.Next.Label) =>
        result.jump(mergeNext(next))
      case nir.Inst.If(
            cond,
            thenNext: nir.Next.Label,
            elseNext: nir.Next.Label
          ) =>
        result.branch(cond, mergeNext(thenNext), mergeNext(elseNext))
      case nir.Inst.Switch(scrut, defaultNext: nir.Next.Label, cases) =>
        val mergeCases = cases.map {
          case nir.Next.Case(v, next: nir.Next.Label) =>
            nir.Next.Case(v, mergeNext(next))
          case _ =>
            util.unreachable
        }
        result.switch(scrut, mergeNext(defaultNext), mergeCases)
      // An unwind edge goes to a trampoline, which has no values to merge
      case nir.Inst.Throw(v, unwind) =>
        result.raise(v, unwind)
      case nir.Inst.Unreachable(unwind) =>
        result.unreachable(unwind)
      case unknown =>
        throw BailOut(s"MergeUnwind unknown Inst: ${unknown.show}")
    }
    result.toSeq
  }

  private def emitIfMissing(
      id: => nir.Local,
      op: nir.Op.Call
  )(result: nir.InstructionBuilder, block: MergeBlock): Boolean = {
    // Check if original defn already contains this op
    val alreadyEmmited = block.end.emit.exists {
      case nir.Inst.Let(_, `op`, _) =>
        true
      case _ =>
        false
    }
    if (alreadyEmmited) false
    else {
      // TODO: resolving actual scopeId. Currently not really important becouse used only to introduce stack guard intrinsics
      implicit def scopeId: nir.ScopeId = nir.ScopeId.TopLevel
      result.let(id, op, nir.Next.None)
      true
    }
  }

}
