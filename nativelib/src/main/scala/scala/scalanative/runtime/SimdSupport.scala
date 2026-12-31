package scala.scalanative
package runtime

import scala.scalanative.annotation.alwaysinline

/** Checks of arguments of operations on vectors. It is public only because
 *  these operations are inlined to code of users.
 */
object SimdSupport {
  @alwaysinline def checkLane(lane: Int, lanes: Int): Unit =
    if (lane < 0 || lane >= lanes) noLane(lane, lanes)

  // Address of the first of elements that a vector is read from or written to
  @alwaysinline
  def elements(array: scala.Array[Byte], offset: Int, lanes: Int): RawPtr =
    elements(array, array.length, offset, lanes, log2ElemSize = 0)

  @alwaysinline
  def elements(array: scala.Array[Short], offset: Int, lanes: Int): RawPtr =
    elements(array, array.length, offset, lanes, log2ElemSize = 1)

  @alwaysinline
  def elements(array: scala.Array[Int], offset: Int, lanes: Int): RawPtr =
    elements(array, array.length, offset, lanes, log2ElemSize = 2)

  @alwaysinline
  def elements(array: scala.Array[Long], offset: Int, lanes: Int): RawPtr =
    elements(array, array.length, offset, lanes, log2ElemSize = 3)

  @alwaysinline
  def elements(array: scala.Array[Float], offset: Int, lanes: Int): RawPtr =
    elements(array, array.length, offset, lanes, log2ElemSize = 2)

  @alwaysinline
  def elements(array: scala.Array[Double], offset: Int, lanes: Int): RawPtr =
    elements(array, array.length, offset, lanes, log2ElemSize = 3)

  @alwaysinline private def elements(
      array: AnyRef,
      length: Int,
      offset: Int,
      lanes: Int,
      log2ElemSize: Int
  ): RawPtr = {
    if (offset < 0 || offset > length - lanes)
      noElements(lanes, offset, length)
    Array.unsafeElemRawPtr(array, offset, log2ElemSize)
  }

  @noinline
  private def noElements(lanes: Int, offset: Int, length: Int): Nothing =
    throw new ArrayIndexOutOfBoundsException(
      "No " + lanes + " elements at offset " + offset + " in an array of length " + length
    )

  @noinline private def noLane(lane: Int, lanes: Int): Nothing =
    throw new IndexOutOfBoundsException(
      "No lane " + lane + " in a vector of " + lanes + " lanes"
    )

  /** Text of a vector, from its name and values of lanes. */
  private[scalanative] def show(name: String, lanes: Int)(
      lane: Int => Any
  ): String =
    scala.Array.tabulate[Any](lanes)(lane).mkString(name + "(", ", ", ")")
}
