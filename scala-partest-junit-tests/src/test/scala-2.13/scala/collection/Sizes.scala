package scala.collection

/** The original one measures objects of the JVM, sizes are ignored by the
 *  replacement of `AllocationTest`
 */
object Sizes {
  def list: Int = 0
  def wrappedRefArrayIterator: Int = 0
  def wrappedRefArray(length: Int): Int = 0
}
