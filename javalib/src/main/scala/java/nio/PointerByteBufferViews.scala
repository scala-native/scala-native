// format: off

package java.nio

import scala.scalanative.annotation.alwaysinline
import scala.scalanative.runtime.Intrinsics

import scala.scalanative.unsafe._

private[nio] final class PointerByteBufferCharView private (
    _capacity: Int,
    override private[nio] val _rawDataPointer: Ptr[Byte],
    override private[nio] val _offset: Int,
    _initialPosition: Int,
    _initialLimit: Int,
    _readOnly: Boolean,
    override private[nio] val isBigEndian: Boolean
) extends CharBuffer(_capacity, _rawDataPointer + _offset) {

  position(_initialPosition)
  limit(_initialLimit)

  private implicit def newPointerCharBufferView
      : GenPointerBufferView.NewPointerBufferView[CharBuffer] =
    PointerByteBufferCharView.NewPointerByteBufferCharView

  def isReadOnly(): Boolean = _readOnly

  def isDirect(): Boolean = true

  @noinline
  def slice(): CharBuffer =
    GenPointerBufferView[CharBuffer](this).generic_slice()

  @noinline
  def slice(index: Int, length: Int): CharBuffer =
    GenPointerBufferView[CharBuffer](this).generic_slice(index, length)

  @noinline
  def duplicate(): CharBuffer =
    GenPointerBufferView[CharBuffer](this).generic_duplicate()

  @noinline
  def asReadOnlyBuffer(): CharBuffer =
    GenPointerBufferView[CharBuffer](this).generic_asReadOnlyBuffer()

  def subSequence(start: Int, end: Int): CharBuffer = {
    if (start < 0 || end < start || end > remaining())
      throw new IndexOutOfBoundsException
    new PointerByteBufferCharView(
      capacity(),
      _rawDataPointer,
      _offset,
      position() + start,
      position() + end,
      isReadOnly(),
      isBigEndian
    )
  }

  @noinline
  override def get(dst: Array[Char], offset: Int, length: Int): CharBuffer =
    GenBuffer[CharBuffer](this).generic_get(dst, offset, length)

  @noinline
  override def put(src: Array[Char], offset: Int, length: Int): CharBuffer =
    GenBuffer[CharBuffer](this).generic_put(src, offset, length)

  @noinline
  def compact(): CharBuffer =
    GenPointerBufferView[CharBuffer](this).generic_compact()

  @noinline
  def order(): ByteOrder =
    GenPointerBufferView[CharBuffer](this).generic_order()

  // Private API

  /* Loads and stores go straight through `_rawAddress`, which points at
   * element 0 of this view.
   */
  @alwaysinline
  private[nio] override def load(index: Int): Char = {
    val raw = Intrinsics.loadChar(Intrinsics.elemRawPtr(_rawAddress, index * 2))
    if (isBigEndian) java.lang.Character.reverseBytes(raw) else raw
  }

  @alwaysinline
  private[nio] override def store(index: Int, elem: Char): Unit = {
    Intrinsics.storeChar(Intrinsics.elemRawPtr(_rawAddress, index * 2), if (isBigEndian) java.lang.Character.reverseBytes(elem) else elem)
  }

  private[nio] override def load(
      startIndex: Int,
      dst: Array[Char],
      offset: Int,
      length: Int
  ): Unit = {
    var i = 0
    while (i < length) {
      dst(offset + i) = load(startIndex + i)
      i += 1
    }
  }

  private[nio] override def store(
      startIndex: Int,
      src: Array[Char],
      offset: Int,
      length: Int
  ): Unit = {
    var i = 0
    while (i < length) {
      store(startIndex + i, src(offset + i))
      i += 1
    }
  }
}

private[nio] object PointerByteBufferCharView {
  private[nio] implicit object NewPointerByteBufferCharView
      extends GenPointerBufferView.NewPointerBufferView[CharBuffer] {
    def bytesPerElem: Int = 2

    def apply(
        capacity: Int,
        arrayPtr: Ptr[Byte],
        byteArrayOffset: Int,
        initialPosition: Int,
        initialLimit: Int,
        readOnly: Boolean,
        isBigEndian: Boolean
    ): CharBuffer = {
      new PointerByteBufferCharView(
        capacity,
        arrayPtr,
        byteArrayOffset,
        initialPosition,
        initialLimit,
        readOnly,
        isBigEndian
      )
    }
  }

  @inline
  private[nio] def fromPointerByteBuffer(
      byteBuffer: PointerByteBuffer
  ): CharBuffer =
    GenPointerBufferView.generic_fromPointerByteBuffer(byteBuffer)
}
private[nio] final class PointerByteBufferShortView private (
    _capacity: Int,
    override private[nio] val _rawDataPointer: Ptr[Byte],
    override private[nio] val _offset: Int,
    _initialPosition: Int,
    _initialLimit: Int,
    _readOnly: Boolean,
    override private[nio] val isBigEndian: Boolean
) extends ShortBuffer(_capacity, _rawDataPointer + _offset) {

  position(_initialPosition)
  limit(_initialLimit)

  private implicit def newPointerShortBufferView
      : GenPointerBufferView.NewPointerBufferView[ShortBuffer] =
    PointerByteBufferShortView.NewPointerByteBufferShortView

  def isReadOnly(): Boolean = _readOnly

  def isDirect(): Boolean = true

  @noinline
  def slice(): ShortBuffer =
    GenPointerBufferView[ShortBuffer](this).generic_slice()

  @noinline
  def slice(index: Int, length: Int): ShortBuffer =
    GenPointerBufferView[ShortBuffer](this).generic_slice(index, length)

  @noinline
  def duplicate(): ShortBuffer =
    GenPointerBufferView[ShortBuffer](this).generic_duplicate()

  @noinline
  def asReadOnlyBuffer(): ShortBuffer =
    GenPointerBufferView[ShortBuffer](this).generic_asReadOnlyBuffer()


  @noinline
  override def get(dst: Array[Short], offset: Int, length: Int): ShortBuffer =
    GenBuffer[ShortBuffer](this).generic_get(dst, offset, length)

  @noinline
  override def put(src: Array[Short], offset: Int, length: Int): ShortBuffer =
    GenBuffer[ShortBuffer](this).generic_put(src, offset, length)

  @noinline
  def compact(): ShortBuffer =
    GenPointerBufferView[ShortBuffer](this).generic_compact()

  @noinline
  def order(): ByteOrder =
    GenPointerBufferView[ShortBuffer](this).generic_order()

  // Private API

  /* Loads and stores go straight through `_rawAddress`, which points at
   * element 0 of this view.
   */
  @alwaysinline
  private[nio] override def load(index: Int): Short = {
    val raw = Intrinsics.loadShort(Intrinsics.elemRawPtr(_rawAddress, index * 2))
    if (isBigEndian) java.lang.Short.reverseBytes(raw) else raw
  }

  @alwaysinline
  private[nio] override def store(index: Int, elem: Short): Unit = {
    Intrinsics.storeShort(Intrinsics.elemRawPtr(_rawAddress, index * 2), if (isBigEndian) java.lang.Short.reverseBytes(elem) else elem)
  }

  private[nio] override def load(
      startIndex: Int,
      dst: Array[Short],
      offset: Int,
      length: Int
  ): Unit = {
    var i = 0
    while (i < length) {
      dst(offset + i) = load(startIndex + i)
      i += 1
    }
  }

  private[nio] override def store(
      startIndex: Int,
      src: Array[Short],
      offset: Int,
      length: Int
  ): Unit = {
    var i = 0
    while (i < length) {
      store(startIndex + i, src(offset + i))
      i += 1
    }
  }
}

private[nio] object PointerByteBufferShortView {
  private[nio] implicit object NewPointerByteBufferShortView
      extends GenPointerBufferView.NewPointerBufferView[ShortBuffer] {
    def bytesPerElem: Int = 2

    def apply(
        capacity: Int,
        arrayPtr: Ptr[Byte],
        byteArrayOffset: Int,
        initialPosition: Int,
        initialLimit: Int,
        readOnly: Boolean,
        isBigEndian: Boolean
    ): ShortBuffer = {
      new PointerByteBufferShortView(
        capacity,
        arrayPtr,
        byteArrayOffset,
        initialPosition,
        initialLimit,
        readOnly,
        isBigEndian
      )
    }
  }

  @inline
  private[nio] def fromPointerByteBuffer(
      byteBuffer: PointerByteBuffer
  ): ShortBuffer =
    GenPointerBufferView.generic_fromPointerByteBuffer(byteBuffer)
}
private[nio] final class PointerByteBufferIntView private (
    _capacity: Int,
    override private[nio] val _rawDataPointer: Ptr[Byte],
    override private[nio] val _offset: Int,
    _initialPosition: Int,
    _initialLimit: Int,
    _readOnly: Boolean,
    override private[nio] val isBigEndian: Boolean
) extends IntBuffer(_capacity, _rawDataPointer + _offset) {

  position(_initialPosition)
  limit(_initialLimit)

  private implicit def newPointerIntBufferView
      : GenPointerBufferView.NewPointerBufferView[IntBuffer] =
    PointerByteBufferIntView.NewPointerByteBufferIntView

  def isReadOnly(): Boolean = _readOnly

  def isDirect(): Boolean = true

  @noinline
  def slice(): IntBuffer =
    GenPointerBufferView[IntBuffer](this).generic_slice()

  @noinline
  def slice(index: Int, length: Int): IntBuffer =
    GenPointerBufferView[IntBuffer](this).generic_slice(index, length)

  @noinline
  def duplicate(): IntBuffer =
    GenPointerBufferView[IntBuffer](this).generic_duplicate()

  @noinline
  def asReadOnlyBuffer(): IntBuffer =
    GenPointerBufferView[IntBuffer](this).generic_asReadOnlyBuffer()


  @noinline
  override def get(dst: Array[Int], offset: Int, length: Int): IntBuffer =
    GenBuffer[IntBuffer](this).generic_get(dst, offset, length)

  @noinline
  override def put(src: Array[Int], offset: Int, length: Int): IntBuffer =
    GenBuffer[IntBuffer](this).generic_put(src, offset, length)

  @noinline
  def compact(): IntBuffer =
    GenPointerBufferView[IntBuffer](this).generic_compact()

  @noinline
  def order(): ByteOrder =
    GenPointerBufferView[IntBuffer](this).generic_order()

  // Private API

  /* Loads and stores go straight through `_rawAddress`, which points at
   * element 0 of this view.
   */
  @alwaysinline
  private[nio] override def load(index: Int): Int = {
    val raw = Intrinsics.loadInt(Intrinsics.elemRawPtr(_rawAddress, index * 4))
    if (isBigEndian) java.lang.Integer.reverseBytes(raw) else raw
  }

  @alwaysinline
  private[nio] override def store(index: Int, elem: Int): Unit = {
    Intrinsics.storeInt(Intrinsics.elemRawPtr(_rawAddress, index * 4), if (isBigEndian) java.lang.Integer.reverseBytes(elem) else elem)
  }

  private[nio] override def load(
      startIndex: Int,
      dst: Array[Int],
      offset: Int,
      length: Int
  ): Unit = {
    var i = 0
    while (i < length) {
      dst(offset + i) = load(startIndex + i)
      i += 1
    }
  }

  private[nio] override def store(
      startIndex: Int,
      src: Array[Int],
      offset: Int,
      length: Int
  ): Unit = {
    var i = 0
    while (i < length) {
      store(startIndex + i, src(offset + i))
      i += 1
    }
  }
}

private[nio] object PointerByteBufferIntView {
  private[nio] implicit object NewPointerByteBufferIntView
      extends GenPointerBufferView.NewPointerBufferView[IntBuffer] {
    def bytesPerElem: Int = 4

    def apply(
        capacity: Int,
        arrayPtr: Ptr[Byte],
        byteArrayOffset: Int,
        initialPosition: Int,
        initialLimit: Int,
        readOnly: Boolean,
        isBigEndian: Boolean
    ): IntBuffer = {
      new PointerByteBufferIntView(
        capacity,
        arrayPtr,
        byteArrayOffset,
        initialPosition,
        initialLimit,
        readOnly,
        isBigEndian
      )
    }
  }

  @inline
  private[nio] def fromPointerByteBuffer(
      byteBuffer: PointerByteBuffer
  ): IntBuffer =
    GenPointerBufferView.generic_fromPointerByteBuffer(byteBuffer)
}
private[nio] final class PointerByteBufferLongView private (
    _capacity: Int,
    override private[nio] val _rawDataPointer: Ptr[Byte],
    override private[nio] val _offset: Int,
    _initialPosition: Int,
    _initialLimit: Int,
    _readOnly: Boolean,
    override private[nio] val isBigEndian: Boolean
) extends LongBuffer(_capacity, _rawDataPointer + _offset) {

  position(_initialPosition)
  limit(_initialLimit)

  private implicit def newPointerLongBufferView
      : GenPointerBufferView.NewPointerBufferView[LongBuffer] =
    PointerByteBufferLongView.NewPointerByteBufferLongView

  def isReadOnly(): Boolean = _readOnly

  def isDirect(): Boolean = true

  @noinline
  def slice(): LongBuffer =
    GenPointerBufferView[LongBuffer](this).generic_slice()

  @noinline
  def slice(index: Int, length: Int): LongBuffer =
    GenPointerBufferView[LongBuffer](this).generic_slice(index, length)

  @noinline
  def duplicate(): LongBuffer =
    GenPointerBufferView[LongBuffer](this).generic_duplicate()

  @noinline
  def asReadOnlyBuffer(): LongBuffer =
    GenPointerBufferView[LongBuffer](this).generic_asReadOnlyBuffer()


  @noinline
  override def get(dst: Array[Long], offset: Int, length: Int): LongBuffer =
    GenBuffer[LongBuffer](this).generic_get(dst, offset, length)

  @noinline
  override def put(src: Array[Long], offset: Int, length: Int): LongBuffer =
    GenBuffer[LongBuffer](this).generic_put(src, offset, length)

  @noinline
  def compact(): LongBuffer =
    GenPointerBufferView[LongBuffer](this).generic_compact()

  @noinline
  def order(): ByteOrder =
    GenPointerBufferView[LongBuffer](this).generic_order()

  // Private API

  /* Loads and stores go straight through `_rawAddress`, which points at
   * element 0 of this view.
   */
  @alwaysinline
  private[nio] override def load(index: Int): Long = {
    val raw = Intrinsics.loadLong(Intrinsics.elemRawPtr(_rawAddress, index * 8))
    if (isBigEndian) java.lang.Long.reverseBytes(raw) else raw
  }

  @alwaysinline
  private[nio] override def store(index: Int, elem: Long): Unit = {
    Intrinsics.storeLong(Intrinsics.elemRawPtr(_rawAddress, index * 8), if (isBigEndian) java.lang.Long.reverseBytes(elem) else elem)
  }

  private[nio] override def load(
      startIndex: Int,
      dst: Array[Long],
      offset: Int,
      length: Int
  ): Unit = {
    var i = 0
    while (i < length) {
      dst(offset + i) = load(startIndex + i)
      i += 1
    }
  }

  private[nio] override def store(
      startIndex: Int,
      src: Array[Long],
      offset: Int,
      length: Int
  ): Unit = {
    var i = 0
    while (i < length) {
      store(startIndex + i, src(offset + i))
      i += 1
    }
  }
}

private[nio] object PointerByteBufferLongView {
  private[nio] implicit object NewPointerByteBufferLongView
      extends GenPointerBufferView.NewPointerBufferView[LongBuffer] {
    def bytesPerElem: Int = 8

    def apply(
        capacity: Int,
        arrayPtr: Ptr[Byte],
        byteArrayOffset: Int,
        initialPosition: Int,
        initialLimit: Int,
        readOnly: Boolean,
        isBigEndian: Boolean
    ): LongBuffer = {
      new PointerByteBufferLongView(
        capacity,
        arrayPtr,
        byteArrayOffset,
        initialPosition,
        initialLimit,
        readOnly,
        isBigEndian
      )
    }
  }

  @inline
  private[nio] def fromPointerByteBuffer(
      byteBuffer: PointerByteBuffer
  ): LongBuffer =
    GenPointerBufferView.generic_fromPointerByteBuffer(byteBuffer)
}
private[nio] final class PointerByteBufferFloatView private (
    _capacity: Int,
    override private[nio] val _rawDataPointer: Ptr[Byte],
    override private[nio] val _offset: Int,
    _initialPosition: Int,
    _initialLimit: Int,
    _readOnly: Boolean,
    override private[nio] val isBigEndian: Boolean
) extends FloatBuffer(_capacity, _rawDataPointer + _offset) {

  position(_initialPosition)
  limit(_initialLimit)

  private implicit def newPointerFloatBufferView
      : GenPointerBufferView.NewPointerBufferView[FloatBuffer] =
    PointerByteBufferFloatView.NewPointerByteBufferFloatView

  def isReadOnly(): Boolean = _readOnly

  def isDirect(): Boolean = true

  @noinline
  def slice(): FloatBuffer =
    GenPointerBufferView[FloatBuffer](this).generic_slice()

  @noinline
  def slice(index: Int, length: Int): FloatBuffer =
    GenPointerBufferView[FloatBuffer](this).generic_slice(index, length)

  @noinline
  def duplicate(): FloatBuffer =
    GenPointerBufferView[FloatBuffer](this).generic_duplicate()

  @noinline
  def asReadOnlyBuffer(): FloatBuffer =
    GenPointerBufferView[FloatBuffer](this).generic_asReadOnlyBuffer()


  @noinline
  override def get(dst: Array[Float], offset: Int, length: Int): FloatBuffer =
    GenBuffer[FloatBuffer](this).generic_get(dst, offset, length)

  @noinline
  override def put(src: Array[Float], offset: Int, length: Int): FloatBuffer =
    GenBuffer[FloatBuffer](this).generic_put(src, offset, length)

  @noinline
  def compact(): FloatBuffer =
    GenPointerBufferView[FloatBuffer](this).generic_compact()

  @noinline
  def order(): ByteOrder =
    GenPointerBufferView[FloatBuffer](this).generic_order()

  // Private API

  /* Loads and stores go straight through `_rawAddress`, which points at
   * element 0 of this view.
   */
  @alwaysinline
  private[nio] override def load(index: Int): Float = {
    val raw = Intrinsics.loadInt(Intrinsics.elemRawPtr(_rawAddress, index * 4))
    java.lang.Float.intBitsToFloat(if (isBigEndian) java.lang.Integer.reverseBytes(raw) else raw)
  }

  @alwaysinline
  private[nio] override def store(index: Int, elem: Float): Unit = {
    val raw = java.lang.Float.floatToRawIntBits(elem)
    Intrinsics.storeInt(Intrinsics.elemRawPtr(_rawAddress, index * 4), if (isBigEndian) java.lang.Integer.reverseBytes(raw) else raw)
  }

  private[nio] override def load(
      startIndex: Int,
      dst: Array[Float],
      offset: Int,
      length: Int
  ): Unit = {
    var i = 0
    while (i < length) {
      dst(offset + i) = load(startIndex + i)
      i += 1
    }
  }

  private[nio] override def store(
      startIndex: Int,
      src: Array[Float],
      offset: Int,
      length: Int
  ): Unit = {
    var i = 0
    while (i < length) {
      store(startIndex + i, src(offset + i))
      i += 1
    }
  }
}

private[nio] object PointerByteBufferFloatView {
  private[nio] implicit object NewPointerByteBufferFloatView
      extends GenPointerBufferView.NewPointerBufferView[FloatBuffer] {
    def bytesPerElem: Int = 4

    def apply(
        capacity: Int,
        arrayPtr: Ptr[Byte],
        byteArrayOffset: Int,
        initialPosition: Int,
        initialLimit: Int,
        readOnly: Boolean,
        isBigEndian: Boolean
    ): FloatBuffer = {
      new PointerByteBufferFloatView(
        capacity,
        arrayPtr,
        byteArrayOffset,
        initialPosition,
        initialLimit,
        readOnly,
        isBigEndian
      )
    }
  }

  @inline
  private[nio] def fromPointerByteBuffer(
      byteBuffer: PointerByteBuffer
  ): FloatBuffer =
    GenPointerBufferView.generic_fromPointerByteBuffer(byteBuffer)
}
private[nio] final class PointerByteBufferDoubleView private (
    _capacity: Int,
    override private[nio] val _rawDataPointer: Ptr[Byte],
    override private[nio] val _offset: Int,
    _initialPosition: Int,
    _initialLimit: Int,
    _readOnly: Boolean,
    override private[nio] val isBigEndian: Boolean
) extends DoubleBuffer(_capacity, _rawDataPointer + _offset) {

  position(_initialPosition)
  limit(_initialLimit)

  private implicit def newPointerDoubleBufferView
      : GenPointerBufferView.NewPointerBufferView[DoubleBuffer] =
    PointerByteBufferDoubleView.NewPointerByteBufferDoubleView

  def isReadOnly(): Boolean = _readOnly

  def isDirect(): Boolean = true

  @noinline
  def slice(): DoubleBuffer =
    GenPointerBufferView[DoubleBuffer](this).generic_slice()

  @noinline
  def slice(index: Int, length: Int): DoubleBuffer =
    GenPointerBufferView[DoubleBuffer](this).generic_slice(index, length)

  @noinline
  def duplicate(): DoubleBuffer =
    GenPointerBufferView[DoubleBuffer](this).generic_duplicate()

  @noinline
  def asReadOnlyBuffer(): DoubleBuffer =
    GenPointerBufferView[DoubleBuffer](this).generic_asReadOnlyBuffer()


  @noinline
  override def get(dst: Array[Double], offset: Int, length: Int): DoubleBuffer =
    GenBuffer[DoubleBuffer](this).generic_get(dst, offset, length)

  @noinline
  override def put(src: Array[Double], offset: Int, length: Int): DoubleBuffer =
    GenBuffer[DoubleBuffer](this).generic_put(src, offset, length)

  @noinline
  def compact(): DoubleBuffer =
    GenPointerBufferView[DoubleBuffer](this).generic_compact()

  @noinline
  def order(): ByteOrder =
    GenPointerBufferView[DoubleBuffer](this).generic_order()

  // Private API

  /* Loads and stores go straight through `_rawAddress`, which points at
   * element 0 of this view.
   */
  @alwaysinline
  private[nio] override def load(index: Int): Double = {
    val raw = Intrinsics.loadLong(Intrinsics.elemRawPtr(_rawAddress, index * 8))
    java.lang.Double.longBitsToDouble(if (isBigEndian) java.lang.Long.reverseBytes(raw) else raw)
  }

  @alwaysinline
  private[nio] override def store(index: Int, elem: Double): Unit = {
    val raw = java.lang.Double.doubleToRawLongBits(elem)
    Intrinsics.storeLong(Intrinsics.elemRawPtr(_rawAddress, index * 8), if (isBigEndian) java.lang.Long.reverseBytes(raw) else raw)
  }

  private[nio] override def load(
      startIndex: Int,
      dst: Array[Double],
      offset: Int,
      length: Int
  ): Unit = {
    var i = 0
    while (i < length) {
      dst(offset + i) = load(startIndex + i)
      i += 1
    }
  }

  private[nio] override def store(
      startIndex: Int,
      src: Array[Double],
      offset: Int,
      length: Int
  ): Unit = {
    var i = 0
    while (i < length) {
      store(startIndex + i, src(offset + i))
      i += 1
    }
  }
}

private[nio] object PointerByteBufferDoubleView {
  private[nio] implicit object NewPointerByteBufferDoubleView
      extends GenPointerBufferView.NewPointerBufferView[DoubleBuffer] {
    def bytesPerElem: Int = 8

    def apply(
        capacity: Int,
        arrayPtr: Ptr[Byte],
        byteArrayOffset: Int,
        initialPosition: Int,
        initialLimit: Int,
        readOnly: Boolean,
        isBigEndian: Boolean
    ): DoubleBuffer = {
      new PointerByteBufferDoubleView(
        capacity,
        arrayPtr,
        byteArrayOffset,
        initialPosition,
        initialLimit,
        readOnly,
        isBigEndian
      )
    }
  }

  @inline
  private[nio] def fromPointerByteBuffer(
      byteBuffer: PointerByteBuffer
  ): DoubleBuffer =
    GenPointerBufferView.generic_fromPointerByteBuffer(byteBuffer)
}
