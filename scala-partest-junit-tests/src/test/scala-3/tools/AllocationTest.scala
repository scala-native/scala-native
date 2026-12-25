package tools

import org.junit.Assert.assertEquals

/** Replacement of the helper used by the tests of the Scala 3 standard library.
 *
 *  The original one measures allocated memory using JVM management beans. Scala
 *  Native has no equivalent of it, so only the results are checked here. It
 *  allows to execute all of the remaining assertions of the tests using it.
 */
object AllocationTest {
  def sizeOf[T <: AnyRef](
      fn: => T,
      msg: String,
      ignoreEqualCheck: Boolean = false
  ): Long = 0L
}

trait AllocationTest {
  def nonAllocatingEqual(expected: Boolean, a: AnyRef, b: AnyRef): Unit =
    assertEquals(expected, a == b)

  def nonAllocating[T](
      fn: => T,
      text: String = "",
      ignoreEqualCheck: Boolean = false
  ): T =
    checkResult(fn, text, ignoreEqualCheck)

  def onlyAllocates[T](
      size: Long,
      text: String = "",
      ignoreEqualCheck: Boolean = false
  )(fn: => T): T = checkResult(fn, text, ignoreEqualCheck)

  def exactAllocates[T](
      size: Long,
      text: String = "",
      ignoreEqualCheck: Boolean = false
  )(fn: => T): T = checkResult(fn, text, ignoreEqualCheck)

  // Results are expected to be equal in every execution
  private def checkResult[T](
      fn: => T,
      text: String,
      ignoreEqualCheck: Boolean
  ): T = {
    val expected = fn
    val actual = fn
    if (!ignoreEqualCheck && actual != expected)
      assertEquals(text, expected, actual)
    expected
  }
}
