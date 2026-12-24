package java.util.stream

import java.util.Arrays
import java.util.function.{DoubleConsumer, IntConsumer, LongConsumer}

/* Growable arrays of primitives, used to collect streams of unknown size.
 * An ArrayList would box every element.
 */

private[stream] final class IntArrayBuffer extends IntConsumer {
  private var elems = new Array[scala.Int](16)
  private var size = 0

  def accept(e: scala.Int): Unit = {
    if (size == elems.length)
      elems = Arrays.copyOf(elems, PrimitiveArrayBuffers.grownLength(size))
    elems(size) = e
    size += 1
  }

  def toArray(): Array[scala.Int] = Arrays.copyOf(elems, size)
}

private[stream] final class LongArrayBuffer extends LongConsumer {
  private var elems = new Array[scala.Long](16)
  private var size = 0

  def accept(e: scala.Long): Unit = {
    if (size == elems.length)
      elems = Arrays.copyOf(elems, PrimitiveArrayBuffers.grownLength(size))
    elems(size) = e
    size += 1
  }

  def toArray(): Array[scala.Long] = Arrays.copyOf(elems, size)
}

private[stream] final class DoubleArrayBuffer extends DoubleConsumer {
  private var elems = new Array[scala.Double](16)
  private var size = 0

  def accept(e: scala.Double): Unit = {
    if (size == elems.length)
      elems = Arrays.copyOf(elems, PrimitiveArrayBuffers.grownLength(size))
    elems(size) = e
    size += 1
  }

  def toArray(): Array[scala.Double] = Arrays.copyOf(elems, size)
}

private[stream] object PrimitiveArrayBuffers {
  // Leaves headroom for the array header, like the JDK's soft limit.
  private final val MaxLength = Int.MaxValue - 8

  def grownLength(len: scala.Int): scala.Int = {
    if (len >= MaxLength)
      throw new OutOfMemoryError("Required array size too large")
    val doubled = len.toLong * 2
    if (doubled > MaxLength) MaxLength else doubled.toInt
  }
}
