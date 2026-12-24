package org.scalanative.testsuite.javalib.nio

import java.nio._

import scala.language.implicitConversions
import scala.reflect._

// Ported from Scala.js
sealed abstract class BufferFactory {
  type BufferType <: (Buffer & Comparable[BufferType])
  type ElementType

  implicit val elemClassTag: ClassTag[ElementType]

  implicit def elemFromInt(value: Int): ElementType

  implicit def elemToAnyRef(elem: ElementType): AnyRef

  implicit def bufferAdapter(
      buffer: BufferType
  ): BufferAdapter[BufferType, ElementType]

  def boxed(array: Array[ElementType]): Array[AnyRef] =
    array.map(elemToAnyRef)

  def boxedElemsFromInt(elems: Int*): Array[AnyRef] =
    boxed(elems.map(elemFromInt).toArray)

  def createsReadOnly: Boolean = false
  def createsPointerBuffer: Boolean = false

  def arrayOfElemType(capacity: Int): Array[ElementType] =
    Array.ofDim[ElementType](capacity)

  def allocBuffer(capacity: Int): BufferType

  /** A plain heap buffer of the same element type, for comparisons. */
  def heapWrap(array: Array[ElementType]): BufferType

  def allocBuffer(pos: Int, limit: Int, capacity: Int): BufferType = {
    val buf = allocBuffer(capacity)
    buf.limit(limit).position(pos)
    buf
  }

  def elemRange(start: Int, end: Int): Seq[ElementType] =
    (start until end).map(elemFromInt)

  def withContent(capacity: Int, content: ElementType*): BufferType =
    withContent(0, capacity, capacity, content: _*)

  def withContent(
      pos: Int,
      limit: Int,
      capacity: Int,
      content: ElementType*
  ): BufferType = {
    val buf = allocBuffer(pos, limit, capacity)
    buf.put(content.toArray)
    buf.position(pos)
    buf
  }
}

object BufferFactory {
  abstract class ByteBufferFactory extends BufferFactory {
    type BufferType = ByteBuffer
    type ElementType = Byte

    implicit val elemClassTag: ClassTag[ElementType] = ClassTag.Byte

    implicit def elemFromInt(value: Int): ElementType = value.toByte

    implicit def elemToAnyRef(elem: ElementType): AnyRef = elem: java.lang.Byte

    implicit def bufferAdapter(
        buffer: BufferType
    ): BufferAdapter[BufferType, ElementType] =
      new BufferAdapter.ByteBufferAdapater(buffer)

    def heapWrap(array: Array[ElementType]): BufferType =
      ByteBuffer.wrap(array)
  }

  abstract class CharBufferFactory extends BufferFactory {
    type BufferType = CharBuffer
    type ElementType = Char

    implicit val elemClassTag: ClassTag[ElementType] = ClassTag.Char

    implicit def elemFromInt(value: Int): ElementType = value.toChar

    implicit def elemToAnyRef(elem: ElementType): AnyRef =
      elem: java.lang.Character

    implicit def bufferAdapter(
        buffer: BufferType
    ): BufferAdapter[BufferType, ElementType] =
      new BufferAdapter.CharBufferAdapater(buffer)

    def heapWrap(array: Array[ElementType]): BufferType =
      CharBuffer.wrap(array)
  }

  abstract class ShortBufferFactory extends BufferFactory {
    type BufferType = ShortBuffer
    type ElementType = Short

    implicit val elemClassTag: ClassTag[ElementType] = ClassTag.Short

    implicit def elemFromInt(value: Int): ElementType = value.toShort

    implicit def elemToAnyRef(elem: ElementType): AnyRef = elem: java.lang.Short

    implicit def bufferAdapter(
        buffer: BufferType
    ): BufferAdapter[BufferType, ElementType] =
      new BufferAdapter.ShortBufferAdapater(buffer)

    def heapWrap(array: Array[ElementType]): BufferType =
      ShortBuffer.wrap(array)
  }

  abstract class IntBufferFactory extends BufferFactory {
    type BufferType = IntBuffer
    type ElementType = Int

    implicit val elemClassTag: ClassTag[ElementType] = ClassTag.Int

    implicit def elemFromInt(value: Int): ElementType = value.toInt

    implicit def elemToAnyRef(elem: ElementType): AnyRef =
      elem: java.lang.Integer

    implicit def bufferAdapter(
        buffer: BufferType
    ): BufferAdapter[BufferType, ElementType] =
      new BufferAdapter.IntBufferAdapater(buffer)

    def heapWrap(array: Array[ElementType]): BufferType =
      IntBuffer.wrap(array)
  }

  abstract class LongBufferFactory extends BufferFactory {
    type BufferType = LongBuffer
    type ElementType = Long

    implicit val elemClassTag: ClassTag[ElementType] = ClassTag.Long

    implicit def elemFromInt(value: Int): ElementType = value.toLong

    implicit def elemToAnyRef(elem: ElementType): AnyRef = elem: java.lang.Long

    implicit def bufferAdapter(
        buffer: BufferType
    ): BufferAdapter[BufferType, ElementType] =
      new BufferAdapter.LongBufferAdapater(buffer)

    def heapWrap(array: Array[ElementType]): BufferType =
      LongBuffer.wrap(array)
  }

  abstract class FloatBufferFactory extends BufferFactory {
    type BufferType = FloatBuffer
    type ElementType = Float

    implicit val elemClassTag: ClassTag[ElementType] = ClassTag.Float

    implicit def elemFromInt(value: Int): ElementType = value.toFloat

    implicit def elemToAnyRef(elem: ElementType): AnyRef = elem: java.lang.Float

    implicit def bufferAdapter(
        buffer: BufferType
    ): BufferAdapter[BufferType, ElementType] =
      new BufferAdapter.FloatBufferAdapater(buffer)

    def heapWrap(array: Array[ElementType]): BufferType =
      FloatBuffer.wrap(array)
  }

  abstract class DoubleBufferFactory extends BufferFactory {
    type BufferType = DoubleBuffer
    type ElementType = Double

    implicit val elemClassTag: ClassTag[ElementType] = ClassTag.Double

    implicit def elemFromInt(value: Int): ElementType = value.toDouble

    implicit def elemToAnyRef(elem: ElementType): AnyRef =
      elem: java.lang.Double

    implicit def bufferAdapter(
        buffer: BufferType
    ): BufferAdapter[BufferType, ElementType] =
      new BufferAdapter.DoubleBufferAdapater(buffer)

    def heapWrap(array: Array[ElementType]): BufferType =
      DoubleBuffer.wrap(array)
  }

  trait WrappedBufferFactory extends BufferFactory {
    protected def baseWrap(array: Array[ElementType]): BufferType

    protected def baseWrap(
        array: Array[ElementType],
        offset: Int,
        length: Int
    ): BufferType

    def allocBuffer(capacity: Int): BufferType =
      baseWrap(new Array[ElementType](capacity))

    override def allocBuffer(pos: Int, limit: Int, capacity: Int): BufferType =
      baseWrap(new Array[ElementType](capacity), pos, limit - pos)

    override def withContent(
        pos: Int,
        limit: Int,
        capacity: Int,
        content: ElementType*
    ): BufferType = {
      val after = capacity - (pos + content.size)
      val fullContent =
        (Seq.fill(pos)(elemFromInt(0)) ++
          content ++
          Seq.fill(after)(elemFromInt(0))).toArray
      baseWrap(fullContent, pos, limit - pos)
    }
  }

  trait WrappedPointerBufferFactory extends WrappedBufferFactory {
    override val createsPointerBuffer: Boolean = true
    override protected def baseWrap(
        array: Array[ElementType],
        offset: Int,
        length: Int
    ): BufferType = {
      val buf = baseWrap(array)
      buf.limit(offset + length).position(offset)
      buf
    }
  }

  trait ReadOnlyBufferFactory extends BufferFactory {
    override val createsReadOnly = true

    override abstract def allocBuffer(capacity: Int): BufferType =
      super.allocBuffer(capacity).asReadOnlyBuffer()

    override def allocBuffer(pos: Int, limit: Int, capacity: Int): BufferType =
      super.allocBuffer(pos, limit, capacity).asReadOnlyBuffer()

    override def withContent(
        pos: Int,
        limit: Int,
        capacity: Int,
        content: ElementType*
    ): BufferType =
      super.withContent(pos, limit, capacity, content: _*).asReadOnlyBuffer()
  }

  trait SlicedBufferFactory extends BufferFactory {
    override abstract def allocBuffer(capacity: Int): BufferType = {
      if (capacity < 0)
        throw new IllegalArgumentException
      val buf = super.allocBuffer(capacity + 25)
      buf.position(17)
      buf.limit(17 + capacity)
      buf.sliceChain()
    }

    override def withContent(
        pos: Int,
        limit: Int,
        capacity: Int,
        content: ElementType*
    ): BufferType = {
      if (!(0 <= pos && pos <= limit && limit <= capacity))
        throw new IllegalArgumentException
      val buf = super.allocBuffer(capacity + 25)
      buf.position(9 + pos)
      buf.put(content.toArray)
      buf.position(9)
      buf.limit(9 + capacity)
      val buf2 = buf.sliceChain()
      buf2.position(pos)
      buf2.limit(limit)
      buf2
    }
  }

  trait ByteBufferViewFactory extends BufferFactory {
    def baseAllocBuffer(capacity: Int): BufferType

    def allocBuffer(capacity: Int): BufferType =
      baseAllocBuffer(capacity)

    override def allocBuffer(
        pos: Int,
        limit: Int,
        capacity: Int
    ): BufferType = {
      val buf = baseAllocBuffer(capacity)
      buf.limit(limit).position(pos)
      buf
    }

    override def withContent(
        pos: Int,
        limit: Int,
        capacity: Int,
        content: ElementType*
    ): BufferType = {
      val buf = baseAllocBuffer(capacity)
      buf.limit(limit).position(pos)
      buf.put(content.toArray)
      buf.position(pos)
      buf
    }
  }
}
