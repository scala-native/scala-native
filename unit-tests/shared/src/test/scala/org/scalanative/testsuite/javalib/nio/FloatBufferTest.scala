package org.scalanative.testsuite.javalib.nio

import java.nio._

import org.junit.Assert._
import org.junit.Test

import ByteBufferFactories._

abstract class FloatBufferTest extends BaseBufferTest {
  type Factory = BufferFactory.FloatBufferFactory

  // As specified by FloatBuffer.compareTo/equals: -0.0 == 0.0 and NaN == NaN
  @Test def compareToAndEqualsOnSignedZerosAndNaNs(): Unit = {
    val buf = factory.withContent(
      5,
      Float.NaN,
      -0.0f,
      1.5f,
      Float.PositiveInfinity,
      0.0f
    )
    val same = FloatBuffer.wrap(
      Array(Float.NaN, 0.0f, 1.5f, Float.PositiveInfinity, -0.0f)
    )
    assertEquals(0, buf.compareTo(same))
    assertEquals(0, same.compareTo(buf))
    assertTrue(buf.equals(same))
    assertTrue(same.equals(buf))
    assertEquals(same.hashCode(), buf.hashCode())

    val nan = FloatBuffer.wrap(Array(Float.NaN))
    val inf = FloatBuffer.wrap(Array(Float.PositiveInfinity))
    assertTrue(nan.compareTo(inf) > 0)
    assertTrue(inf.compareTo(nan) < 0)
    assertFalse(nan.equals(inf))

    val negOne = factory.withContent(1, -1.0f)
    val negZero = FloatBuffer.wrap(Array(-0.0f))
    assertTrue(negOne.compareTo(negZero) < 0)
    assertTrue(negZero.compareTo(negOne) > 0)
  }

  class AllocFloatBufferFactory extends Factory {
    def allocBuffer(capacity: Int): FloatBuffer =
      FloatBuffer.allocate(capacity)
  }

  class WrappedFloatBufferFactory
      extends Factory
      with BufferFactory.WrappedBufferFactory {
    def baseWrap(array: Array[Float]): FloatBuffer =
      FloatBuffer.wrap(array)

    def baseWrap(array: Array[Float], offset: Int, length: Int): FloatBuffer =
      FloatBuffer.wrap(array, offset, length)
  }

  class ByteBufferFloatViewFactory(
      byteBufferFactory: BufferFactory.ByteBufferFactory,
      order: ByteOrder
  ) extends Factory
      with BufferFactory.ByteBufferViewFactory {
    require(!byteBufferFactory.createsReadOnly)

    def baseAllocBuffer(capacity: Int): FloatBuffer =
      byteBufferFactory.allocBuffer(capacity * 4).order(order).asFloatBuffer()
  }

}

class AllocFloatBufferTest extends FloatBufferTest {
  val factory: Factory = new AllocFloatBufferFactory
}

class WrappedFloatBufferTest extends FloatBufferTest {
  val factory: Factory = new WrappedFloatBufferFactory
}

class WrappedFloatReadOnlyBufferTest extends FloatBufferTest {
  val factory: Factory =
    new WrappedFloatBufferFactory with BufferFactory.ReadOnlyBufferFactory
}

class AllocFloatSlicedBufferTest extends FloatBufferTest {
  val factory: Factory =
    new AllocFloatBufferFactory with BufferFactory.SlicedBufferFactory
}

// Float views of byte buffers

abstract class FloatViewOfByteBufferTest(
    byteBufferFactory: BufferFactory.ByteBufferFactory,
    order: ByteOrder
) extends FloatBufferTest {

  val factory: BufferFactory.FloatBufferFactory =
    new ByteBufferFloatViewFactory(byteBufferFactory, order)
}

class FloatViewOfAllocByteBufferBigEndianTest
    extends FloatViewOfByteBufferTest(
      new AllocByteBufferFactory,
      ByteOrder.BIG_ENDIAN
    )

class FloatViewOfWrappedByteBufferBigEndianTest
    extends FloatViewOfByteBufferTest(
      new WrappedByteBufferFactory,
      ByteOrder.BIG_ENDIAN
    )

class FloatViewOfSlicedAllocByteBufferBigEndianTest
    extends FloatViewOfByteBufferTest(
      new SlicedAllocByteBufferFactory,
      ByteOrder.BIG_ENDIAN
    )

class FloatViewOfAllocByteBufferLittleEndianTest
    extends FloatViewOfByteBufferTest(
      new AllocByteBufferFactory,
      ByteOrder.LITTLE_ENDIAN
    )

class FloatViewOfWrappedByteBufferLittleEndianTest
    extends FloatViewOfByteBufferTest(
      new WrappedByteBufferFactory,
      ByteOrder.LITTLE_ENDIAN
    )

class FloatViewOfSlicedAllocByteBufferLittleEndianTest
    extends FloatViewOfByteBufferTest(
      new SlicedAllocByteBufferFactory,
      ByteOrder.LITTLE_ENDIAN
    )

// Read only Float views of byte buffers

abstract class ReadOnlyFloatViewOfByteBufferTest(
    byteBufferFactory: BufferFactory.ByteBufferFactory,
    order: ByteOrder
) extends FloatBufferTest {

  val factory: BufferFactory.FloatBufferFactory = {
    new ByteBufferFloatViewFactory(byteBufferFactory, order)
      with BufferFactory.ReadOnlyBufferFactory
  }
}

class ReadOnlyFloatViewOfAllocByteBufferBigEndianTest
    extends ReadOnlyFloatViewOfByteBufferTest(
      new AllocByteBufferFactory,
      ByteOrder.BIG_ENDIAN
    )

class ReadOnlyFloatViewOfWrappedByteBufferBigEndianTest
    extends ReadOnlyFloatViewOfByteBufferTest(
      new WrappedByteBufferFactory,
      ByteOrder.BIG_ENDIAN
    )

class ReadOnlyFloatViewOfSlicedAllocByteBufferBigEndianTest
    extends ReadOnlyFloatViewOfByteBufferTest(
      new SlicedAllocByteBufferFactory,
      ByteOrder.BIG_ENDIAN
    )

class ReadOnlyFloatViewOfAllocByteBufferLittleEndianTest
    extends ReadOnlyFloatViewOfByteBufferTest(
      new AllocByteBufferFactory,
      ByteOrder.LITTLE_ENDIAN
    )

class ReadOnlyFloatViewOfWrappedByteBufferLittleEndianTest
    extends ReadOnlyFloatViewOfByteBufferTest(
      new WrappedByteBufferFactory,
      ByteOrder.LITTLE_ENDIAN
    )

class ReadOnlyFloatViewOfSlicedAllocByteBufferLittleEndianTest
    extends ReadOnlyFloatViewOfByteBufferTest(
      new SlicedAllocByteBufferFactory,
      ByteOrder.LITTLE_ENDIAN
    )
