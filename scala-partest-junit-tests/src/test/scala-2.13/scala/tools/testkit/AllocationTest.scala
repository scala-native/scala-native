package scala.tools.testkit

import _root_.tools.{AllocationTest => Replacement}

object AllocationTest {
  def sizeOf[T <: AnyRef](fn: => T, msg: String): Long =
    Replacement.sizeOf(fn, msg)
}

trait AllocationTest extends Replacement {
  def allocationInfo[T](fn: => T): AllocationInfo[T] =
    AllocationInfo(fn, min = 0L)
}

case class AllocationInfo[T](result: T, min: Long)
