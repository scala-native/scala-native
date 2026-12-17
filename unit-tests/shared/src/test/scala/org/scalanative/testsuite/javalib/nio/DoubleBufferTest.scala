package org.scalanative.testsuite.javalib.nio

import java.nio._

import org.junit.Assert._
import org.junit.Test

import ByteBufferFactories._

abstract class DoubleBufferTest extends BaseBufferTest {
  type Factory = BufferFactory.DoubleBufferFactory

  // As specified by DoubleBuffer.compareTo/equals: -0.0 == 0.0 and NaN == NaN
  @Test def compareToAndEqualsOnSignedZerosAndNaNs(): Unit = {
    val buf = factory.withContent(
      5,
      Double.NaN,
      -0.0,
      1.5,
      Double.PositiveInfinity,
      0.0
    )
    val same = DoubleBuffer.wrap(
      Array(Double.NaN, 0.0, 1.5, Double.PositiveInfinity, -0.0)
    )
    assertEquals(0, buf.compareTo(same))
    assertEquals(0, same.compareTo(buf))
    assertTrue(buf.equals(same))
    assertTrue(same.equals(buf))
    assertEquals(same.hashCode(), buf.hashCode())

    val nan = DoubleBuffer.wrap(Array(Double.NaN))
    val inf = DoubleBuffer.wrap(Array(Double.PositiveInfinity))
    assertTrue(nan.compareTo(inf) > 0)
    assertTrue(inf.compareTo(nan) < 0)
    assertFalse(nan.equals(inf))

    val negOne = factory.withContent(1, -1.0)
    val negZero = DoubleBuffer.wrap(Array(-0.0))
    assertTrue(negOne.compareTo(negZero) < 0)
    assertTrue(negZero.compareTo(negOne) > 0)
  }

  class AllocDoubleBufferFactory extends Factory {
    def allocBuffer(capacity: Int): DoubleBuffer =
      DoubleBuffer.allocate(capacity)
  }

  class WrappedDoubleBufferFactory
      extends Factory
      with BufferFactory.WrappedBufferFactory {
    def baseWrap(array: Array[Double]): DoubleBuffer =
      DoubleBuffer.wrap(array)

    def baseWrap(array: Array[Double], offset: Int, length: Int): DoubleBuffer =
      DoubleBuffer.wrap(array, offset, length)
  }

  class ByteBufferDoubleViewFactory(
      byteBufferFactory: BufferFactory.ByteBufferFactory,
      order: ByteOrder
  ) extends Factory
      with BufferFactory.ByteBufferViewFactory {
    require(!byteBufferFactory.createsReadOnly)

    def baseAllocBuffer(capacity: Int): DoubleBuffer =
      byteBufferFactory.allocBuffer(capacity * 8).order(order).asDoubleBuffer()
  }

}

class AllocDoubleBufferTest extends DoubleBufferTest {
  val factory: Factory = new AllocDoubleBufferFactory
}

class WrappedDoubleBufferTest extends DoubleBufferTest {
  val factory: Factory = new WrappedDoubleBufferFactory
}

class WrappedDoubleReadOnlyBufferTest extends DoubleBufferTest {
  val factory: Factory =
    new WrappedDoubleBufferFactory with BufferFactory.ReadOnlyBufferFactory
}

class AllocDoubleSlicedBufferTest extends DoubleBufferTest {
  val factory: Factory =
    new AllocDoubleBufferFactory with BufferFactory.SlicedBufferFactory
}

// Double views of byte buffers

abstract class DoubleViewOfByteBufferTest(
    byteBufferFactory: BufferFactory.ByteBufferFactory,
    order: ByteOrder
) extends DoubleBufferTest {

  val factory: BufferFactory.DoubleBufferFactory =
    new ByteBufferDoubleViewFactory(byteBufferFactory, order)
}

class DoubleViewOfAllocByteBufferBigEndianTest
    extends DoubleViewOfByteBufferTest(
      new AllocByteBufferFactory,
      ByteOrder.BIG_ENDIAN
    )

class DoubleViewOfWrappedByteBufferBigEndianTest
    extends DoubleViewOfByteBufferTest(
      new WrappedByteBufferFactory,
      ByteOrder.BIG_ENDIAN
    )

class DoubleViewOfSlicedAllocByteBufferBigEndianTest
    extends DoubleViewOfByteBufferTest(
      new SlicedAllocByteBufferFactory,
      ByteOrder.BIG_ENDIAN
    )

class DoubleViewOfAllocByteBufferLittleEndianTest
    extends DoubleViewOfByteBufferTest(
      new AllocByteBufferFactory,
      ByteOrder.LITTLE_ENDIAN
    )

class DoubleViewOfWrappedByteBufferLittleEndianTest
    extends DoubleViewOfByteBufferTest(
      new WrappedByteBufferFactory,
      ByteOrder.LITTLE_ENDIAN
    )

class DoubleViewOfSlicedAllocByteBufferLittleEndianTest
    extends DoubleViewOfByteBufferTest(
      new SlicedAllocByteBufferFactory,
      ByteOrder.LITTLE_ENDIAN
    )

// Read only Double views of byte buffers

abstract class ReadOnlyDoubleViewOfByteBufferTest(
    byteBufferFactory: BufferFactory.ByteBufferFactory,
    order: ByteOrder
) extends DoubleBufferTest {

  val factory: BufferFactory.DoubleBufferFactory = {
    new ByteBufferDoubleViewFactory(byteBufferFactory, order)
      with BufferFactory.ReadOnlyBufferFactory
  }
}

class ReadOnlyDoubleViewOfAllocByteBufferBigEndianTest
    extends ReadOnlyDoubleViewOfByteBufferTest(
      new AllocByteBufferFactory,
      ByteOrder.BIG_ENDIAN
    )

class ReadOnlyDoubleViewOfWrappedByteBufferBigEndianTest
    extends ReadOnlyDoubleViewOfByteBufferTest(
      new WrappedByteBufferFactory,
      ByteOrder.BIG_ENDIAN
    )

class ReadOnlyDoubleViewOfSlicedAllocByteBufferBigEndianTest
    extends ReadOnlyDoubleViewOfByteBufferTest(
      new SlicedAllocByteBufferFactory,
      ByteOrder.BIG_ENDIAN
    )

class ReadOnlyDoubleViewOfAllocByteBufferLittleEndianTest
    extends ReadOnlyDoubleViewOfByteBufferTest(
      new AllocByteBufferFactory,
      ByteOrder.LITTLE_ENDIAN
    )

class ReadOnlyDoubleViewOfWrappedByteBufferLittleEndianTest
    extends ReadOnlyDoubleViewOfByteBufferTest(
      new WrappedByteBufferFactory,
      ByteOrder.LITTLE_ENDIAN
    )

class ReadOnlyDoubleViewOfSlicedAllocByteBufferLittleEndianTest
    extends ReadOnlyDoubleViewOfByteBufferTest(
      new SlicedAllocByteBufferFactory,
      ByteOrder.LITTLE_ENDIAN
    )
