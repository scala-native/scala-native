package scala.scalanative
package codegen

import scala.collection.mutable

/** Whether lowered instructions allocate stack memory and use its address other
 *  than to load from it or store to it. ASan leaves the other allocations, such
 *  as those of mutable variables, in the frame.
 */
private[codegen] object StackMemoryEscapes {
  def apply(insts: Seq[nir.Inst]): Boolean = {
    val slots = mutable.Set.empty[nir.Local]
    insts.foreach {
      case nir.Inst.Let(id, _: nir.Op.Stackalloc, _) => slots += id
      case _                                         => ()
    }
    slots.nonEmpty && {
      val uses = new AddressUses(slots)
      uses.onInsts(insts)
      uses.found
    }
  }

  private class AddressUses(slots: mutable.Set[nir.Local])
      extends nir.Traverse {
    var found = false

    override def onOp(op: nir.Op): Unit = op match {
      case nir.Op.Load(_, _: nir.Val.Local, _, _, _)         => ()
      case nir.Op.Store(_, _: nir.Val.Local, value, _, _, _) => onVal(value)
      case _                                                 => super.onOp(op)
    }

    override def onVal(value: nir.Val): Unit = value match {
      case nir.Val.Local(id, _) => if (slots.contains(id)) found = true
      case _                    => super.onVal(value)
    }
  }
}
