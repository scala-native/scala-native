package java.nio

import java.util.Objects

// Ported from Scala.js

private[nio] object GenBuffer {
  def apply[B <: Buffer](self: B): GenBuffer[B] =
    new GenBuffer(self)
}

private[nio] final class GenBuffer[B <: Buffer](val self: B) extends AnyVal {
  import self._

  @inline
  def generic_get(
      dst: Array[ElementType],
      offset: Int,
      length: Int
  ): BufferType = {
    validateArrayIndexRange(dst, offset, length)
    load(getPosAndAdvanceRead(length), dst, offset, length)
    self
  }

  @inline
  def generic_get(
      index: Int,
      dst: Array[ElementType],
      offset: Int,
      length: Int
  ): BufferType = {
    Objects.checkFromIndexSize(index, length, limit())
    Objects.checkFromIndexSize(offset, length, dst.length)
    load(index, dst, offset, length)
    self
  }

  @inline
  def generic_put(
      src: Array[ElementType],
      offset: Int,
      length: Int
  ): BufferType = {
    ensureNotReadOnly()
    validateArrayIndexRange(src, offset, length)
    store(getPosAndAdvanceWrite(length), src, offset, length)
    self
  }

  @inline
  def generic_put(
      index: Int,
      src: Array[ElementType],
      offset: Int,
      length: Int
  ): BufferType = {
    ensureNotReadOnly()
    Objects.checkFromIndexSize(index, length, limit())
    Objects.checkFromIndexSize(offset, length, src.length)
    store(index, src, offset, length)
    self
  }

  @inline
  def generic_hasArray(): Boolean =
    _array != null && !isReadOnly()

  @inline
  def generic_array(): Array[ElementType] = {
    val a = _array
    if (a == null)
      throw new UnsupportedOperationException
    if (isReadOnly())
      throw new ReadOnlyBufferException
    a
  }

  @inline
  def generic_offset(): Int = {
    val o = _offset
    if (o == -1)
      throw new UnsupportedOperationException
    if (isReadOnly())
      throw new ReadOnlyBufferException
    o
  }
}
