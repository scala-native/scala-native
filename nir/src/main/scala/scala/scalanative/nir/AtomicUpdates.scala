package scala.scalanative
package nir

/** How [[Op.AtomicUpdate]] derives the new value from the old one and its
 *  operand.
 */
sealed abstract class AtomicUpdate(private[nir] val tag: Int) {
  final def show: String = nir.Show(this)
}

object AtomicUpdate {
  case object Exchange extends AtomicUpdate(0)
  case object Add extends AtomicUpdate(1)
  case object Sub extends AtomicUpdate(2)
  case object And extends AtomicUpdate(3)
  case object Or extends AtomicUpdate(4)
  case object Xor extends AtomicUpdate(5)

  private[nir] val byTag: Array[AtomicUpdate] =
    Array(Exchange, Add, Sub, And, Or, Xor)
}
