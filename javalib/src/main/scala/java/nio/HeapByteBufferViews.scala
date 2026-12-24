// format: off

package java.nio

import scala.scalanative.annotation.alwaysinline
import scala.scalanative.runtime.Intrinsics

import scala.scalanative.unsafe._

private[nio] final class HeapByteBufferCharView private (
    _capacity: Int,
    override private[nio] val _byteArray: Array[Byte],
    override private[nio] val _offset: Int,
    _initialPosition: Int,
    _initialLimit: Int,
    _readOnly: Boolean,
    override private[nio] val isBigEndian: Boolean
) extends CharBuffer(_capacity, _byteArray.atUnsafe(_offset)) {

  position(_initialPosition)
  limit(_initialLimit)

  private implicit def newHeapBufferView
      : GenHeapBufferView.NewHeapBufferView[CharBuffer] =
    HeapByteBufferCharView.NewHeapByteBufferCharView

  def isReadOnly(): Boolean = _readOnly

  def isDirect(): Boolean = true

  @noinline
  def slice(): CharBuffer =
    GenHeapBufferView[CharBuffer](this).generic_slice()

  @noinline
  def slice(index: Int, length: Int): CharBuffer =
    GenHeapBufferView[CharBuffer](this).generic_slice(index, length)

  @noinline
  def duplicate(): CharBuffer =
    GenHeapBufferView[CharBuffer](this).generic_duplicate()

  @noinline
  def asReadOnlyBuffer(): CharBuffer =
    GenHeapBufferView[CharBuffer](this).generic_asReadOnlyBuffer()

  def subSequence(start: Int, end: Int): CharBuffer = {
    if (start < 0 || end < start || end > remaining())
      throw new IndexOutOfBoundsException
    new HeapByteBufferCharView(
      capacity(),
      _byteArray,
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
    GenHeapBufferView[CharBuffer](this).generic_compact()

  @noinline
  def order(): ByteOrder =
    GenHeapBufferView[CharBuffer](this).generic_order()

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

private[nio] object HeapByteBufferCharView {
  private[nio] implicit object NewHeapByteBufferCharView
      extends GenHeapBufferView.NewHeapBufferView[CharBuffer] {
    def bytesPerElem: Int = 2

    def apply(
        capacity: Int,
        byteArray: Array[Byte],
        byteArrayOffset: Int,
        initialPosition: Int,
        initialLimit: Int,
        readOnly: Boolean,
        isBigEndian: Boolean
    ): CharBuffer = {
      new HeapByteBufferCharView(
        capacity,
        byteArray,
        byteArrayOffset,
        initialPosition,
        initialLimit,
        readOnly,
        isBigEndian
      )
    }
  }

  @inline
  private[nio] def fromHeapByteBuffer(byteBuffer: HeapByteBuffer): CharBuffer =
    GenHeapBufferView.generic_fromHeapByteBuffer(byteBuffer)
}
private[nio] final class HeapByteBufferShortView private (
    _capacity: Int,
    override private[nio] val _byteArray: Array[Byte],
    override private[nio] val _offset: Int,
    _initialPosition: Int,
    _initialLimit: Int,
    _readOnly: Boolean,
    override private[nio] val isBigEndian: Boolean
) extends ShortBuffer(_capacity, _byteArray.atUnsafe(_offset)) {

  position(_initialPosition)
  limit(_initialLimit)

  private implicit def newHeapBufferView
      : GenHeapBufferView.NewHeapBufferView[ShortBuffer] =
    HeapByteBufferShortView.NewHeapByteBufferShortView

  def isReadOnly(): Boolean = _readOnly

  def isDirect(): Boolean = true

  @noinline
  def slice(): ShortBuffer =
    GenHeapBufferView[ShortBuffer](this).generic_slice()

  @noinline
  def slice(index: Int, length: Int): ShortBuffer =
    GenHeapBufferView[ShortBuffer](this).generic_slice(index, length)

  @noinline
  def duplicate(): ShortBuffer =
    GenHeapBufferView[ShortBuffer](this).generic_duplicate()

  @noinline
  def asReadOnlyBuffer(): ShortBuffer =
    GenHeapBufferView[ShortBuffer](this).generic_asReadOnlyBuffer()


  @noinline
  override def get(dst: Array[Short], offset: Int, length: Int): ShortBuffer =
    GenBuffer[ShortBuffer](this).generic_get(dst, offset, length)

  @noinline
  override def put(src: Array[Short], offset: Int, length: Int): ShortBuffer =
    GenBuffer[ShortBuffer](this).generic_put(src, offset, length)

  @noinline
  def compact(): ShortBuffer =
    GenHeapBufferView[ShortBuffer](this).generic_compact()

  @noinline
  def order(): ByteOrder =
    GenHeapBufferView[ShortBuffer](this).generic_order()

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

private[nio] object HeapByteBufferShortView {
  private[nio] implicit object NewHeapByteBufferShortView
      extends GenHeapBufferView.NewHeapBufferView[ShortBuffer] {
    def bytesPerElem: Int = 2

    def apply(
        capacity: Int,
        byteArray: Array[Byte],
        byteArrayOffset: Int,
        initialPosition: Int,
        initialLimit: Int,
        readOnly: Boolean,
        isBigEndian: Boolean
    ): ShortBuffer = {
      new HeapByteBufferShortView(
        capacity,
        byteArray,
        byteArrayOffset,
        initialPosition,
        initialLimit,
        readOnly,
        isBigEndian
      )
    }
  }

  @inline
  private[nio] def fromHeapByteBuffer(byteBuffer: HeapByteBuffer): ShortBuffer =
    GenHeapBufferView.generic_fromHeapByteBuffer(byteBuffer)
}
private[nio] final class HeapByteBufferIntView private (
    _capacity: Int,
    override private[nio] val _byteArray: Array[Byte],
    override private[nio] val _offset: Int,
    _initialPosition: Int,
    _initialLimit: Int,
    _readOnly: Boolean,
    override private[nio] val isBigEndian: Boolean
) extends IntBuffer(_capacity, _byteArray.atUnsafe(_offset)) {

  position(_initialPosition)
  limit(_initialLimit)

  private implicit def newHeapBufferView
      : GenHeapBufferView.NewHeapBufferView[IntBuffer] =
    HeapByteBufferIntView.NewHeapByteBufferIntView

  def isReadOnly(): Boolean = _readOnly

  def isDirect(): Boolean = true

  @noinline
  def slice(): IntBuffer =
    GenHeapBufferView[IntBuffer](this).generic_slice()

  @noinline
  def slice(index: Int, length: Int): IntBuffer =
    GenHeapBufferView[IntBuffer](this).generic_slice(index, length)

  @noinline
  def duplicate(): IntBuffer =
    GenHeapBufferView[IntBuffer](this).generic_duplicate()

  @noinline
  def asReadOnlyBuffer(): IntBuffer =
    GenHeapBufferView[IntBuffer](this).generic_asReadOnlyBuffer()


  @noinline
  override def get(dst: Array[Int], offset: Int, length: Int): IntBuffer =
    GenBuffer[IntBuffer](this).generic_get(dst, offset, length)

  @noinline
  override def put(src: Array[Int], offset: Int, length: Int): IntBuffer =
    GenBuffer[IntBuffer](this).generic_put(src, offset, length)

  @noinline
  def compact(): IntBuffer =
    GenHeapBufferView[IntBuffer](this).generic_compact()

  @noinline
  def order(): ByteOrder =
    GenHeapBufferView[IntBuffer](this).generic_order()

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

private[nio] object HeapByteBufferIntView {
  private[nio] implicit object NewHeapByteBufferIntView
      extends GenHeapBufferView.NewHeapBufferView[IntBuffer] {
    def bytesPerElem: Int = 4

    def apply(
        capacity: Int,
        byteArray: Array[Byte],
        byteArrayOffset: Int,
        initialPosition: Int,
        initialLimit: Int,
        readOnly: Boolean,
        isBigEndian: Boolean
    ): IntBuffer = {
      new HeapByteBufferIntView(
        capacity,
        byteArray,
        byteArrayOffset,
        initialPosition,
        initialLimit,
        readOnly,
        isBigEndian
      )
    }
  }

  @inline
  private[nio] def fromHeapByteBuffer(byteBuffer: HeapByteBuffer): IntBuffer =
    GenHeapBufferView.generic_fromHeapByteBuffer(byteBuffer)
}
private[nio] final class HeapByteBufferLongView private (
    _capacity: Int,
    override private[nio] val _byteArray: Array[Byte],
    override private[nio] val _offset: Int,
    _initialPosition: Int,
    _initialLimit: Int,
    _readOnly: Boolean,
    override private[nio] val isBigEndian: Boolean
) extends LongBuffer(_capacity, _byteArray.atUnsafe(_offset)) {

  position(_initialPosition)
  limit(_initialLimit)

  private implicit def newHeapBufferView
      : GenHeapBufferView.NewHeapBufferView[LongBuffer] =
    HeapByteBufferLongView.NewHeapByteBufferLongView

  def isReadOnly(): Boolean = _readOnly

  def isDirect(): Boolean = true

  @noinline
  def slice(): LongBuffer =
    GenHeapBufferView[LongBuffer](this).generic_slice()

  @noinline
  def slice(index: Int, length: Int): LongBuffer =
    GenHeapBufferView[LongBuffer](this).generic_slice(index, length)

  @noinline
  def duplicate(): LongBuffer =
    GenHeapBufferView[LongBuffer](this).generic_duplicate()

  @noinline
  def asReadOnlyBuffer(): LongBuffer =
    GenHeapBufferView[LongBuffer](this).generic_asReadOnlyBuffer()


  @noinline
  override def get(dst: Array[Long], offset: Int, length: Int): LongBuffer =
    GenBuffer[LongBuffer](this).generic_get(dst, offset, length)

  @noinline
  override def put(src: Array[Long], offset: Int, length: Int): LongBuffer =
    GenBuffer[LongBuffer](this).generic_put(src, offset, length)

  @noinline
  def compact(): LongBuffer =
    GenHeapBufferView[LongBuffer](this).generic_compact()

  @noinline
  def order(): ByteOrder =
    GenHeapBufferView[LongBuffer](this).generic_order()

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

private[nio] object HeapByteBufferLongView {
  private[nio] implicit object NewHeapByteBufferLongView
      extends GenHeapBufferView.NewHeapBufferView[LongBuffer] {
    def bytesPerElem: Int = 8

    def apply(
        capacity: Int,
        byteArray: Array[Byte],
        byteArrayOffset: Int,
        initialPosition: Int,
        initialLimit: Int,
        readOnly: Boolean,
        isBigEndian: Boolean
    ): LongBuffer = {
      new HeapByteBufferLongView(
        capacity,
        byteArray,
        byteArrayOffset,
        initialPosition,
        initialLimit,
        readOnly,
        isBigEndian
      )
    }
  }

  @inline
  private[nio] def fromHeapByteBuffer(byteBuffer: HeapByteBuffer): LongBuffer =
    GenHeapBufferView.generic_fromHeapByteBuffer(byteBuffer)
}
private[nio] final class HeapByteBufferFloatView private (
    _capacity: Int,
    override private[nio] val _byteArray: Array[Byte],
    override private[nio] val _offset: Int,
    _initialPosition: Int,
    _initialLimit: Int,
    _readOnly: Boolean,
    override private[nio] val isBigEndian: Boolean
) extends FloatBuffer(_capacity, _byteArray.atUnsafe(_offset)) {

  position(_initialPosition)
  limit(_initialLimit)

  private implicit def newHeapBufferView
      : GenHeapBufferView.NewHeapBufferView[FloatBuffer] =
    HeapByteBufferFloatView.NewHeapByteBufferFloatView

  def isReadOnly(): Boolean = _readOnly

  def isDirect(): Boolean = true

  @noinline
  def slice(): FloatBuffer =
    GenHeapBufferView[FloatBuffer](this).generic_slice()

  @noinline
  def slice(index: Int, length: Int): FloatBuffer =
    GenHeapBufferView[FloatBuffer](this).generic_slice(index, length)

  @noinline
  def duplicate(): FloatBuffer =
    GenHeapBufferView[FloatBuffer](this).generic_duplicate()

  @noinline
  def asReadOnlyBuffer(): FloatBuffer =
    GenHeapBufferView[FloatBuffer](this).generic_asReadOnlyBuffer()


  @noinline
  override def get(dst: Array[Float], offset: Int, length: Int): FloatBuffer =
    GenBuffer[FloatBuffer](this).generic_get(dst, offset, length)

  @noinline
  override def put(src: Array[Float], offset: Int, length: Int): FloatBuffer =
    GenBuffer[FloatBuffer](this).generic_put(src, offset, length)

  @noinline
  def compact(): FloatBuffer =
    GenHeapBufferView[FloatBuffer](this).generic_compact()

  @noinline
  def order(): ByteOrder =
    GenHeapBufferView[FloatBuffer](this).generic_order()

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

private[nio] object HeapByteBufferFloatView {
  private[nio] implicit object NewHeapByteBufferFloatView
      extends GenHeapBufferView.NewHeapBufferView[FloatBuffer] {
    def bytesPerElem: Int = 4

    def apply(
        capacity: Int,
        byteArray: Array[Byte],
        byteArrayOffset: Int,
        initialPosition: Int,
        initialLimit: Int,
        readOnly: Boolean,
        isBigEndian: Boolean
    ): FloatBuffer = {
      new HeapByteBufferFloatView(
        capacity,
        byteArray,
        byteArrayOffset,
        initialPosition,
        initialLimit,
        readOnly,
        isBigEndian
      )
    }
  }

  @inline
  private[nio] def fromHeapByteBuffer(byteBuffer: HeapByteBuffer): FloatBuffer =
    GenHeapBufferView.generic_fromHeapByteBuffer(byteBuffer)
}
private[nio] final class HeapByteBufferDoubleView private (
    _capacity: Int,
    override private[nio] val _byteArray: Array[Byte],
    override private[nio] val _offset: Int,
    _initialPosition: Int,
    _initialLimit: Int,
    _readOnly: Boolean,
    override private[nio] val isBigEndian: Boolean
) extends DoubleBuffer(_capacity, _byteArray.atUnsafe(_offset)) {

  position(_initialPosition)
  limit(_initialLimit)

  private implicit def newHeapBufferView
      : GenHeapBufferView.NewHeapBufferView[DoubleBuffer] =
    HeapByteBufferDoubleView.NewHeapByteBufferDoubleView

  def isReadOnly(): Boolean = _readOnly

  def isDirect(): Boolean = true

  @noinline
  def slice(): DoubleBuffer =
    GenHeapBufferView[DoubleBuffer](this).generic_slice()

  @noinline
  def slice(index: Int, length: Int): DoubleBuffer =
    GenHeapBufferView[DoubleBuffer](this).generic_slice(index, length)

  @noinline
  def duplicate(): DoubleBuffer =
    GenHeapBufferView[DoubleBuffer](this).generic_duplicate()

  @noinline
  def asReadOnlyBuffer(): DoubleBuffer =
    GenHeapBufferView[DoubleBuffer](this).generic_asReadOnlyBuffer()


  @noinline
  override def get(dst: Array[Double], offset: Int, length: Int): DoubleBuffer =
    GenBuffer[DoubleBuffer](this).generic_get(dst, offset, length)

  @noinline
  override def put(src: Array[Double], offset: Int, length: Int): DoubleBuffer =
    GenBuffer[DoubleBuffer](this).generic_put(src, offset, length)

  @noinline
  def compact(): DoubleBuffer =
    GenHeapBufferView[DoubleBuffer](this).generic_compact()

  @noinline
  def order(): ByteOrder =
    GenHeapBufferView[DoubleBuffer](this).generic_order()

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

private[nio] object HeapByteBufferDoubleView {
  private[nio] implicit object NewHeapByteBufferDoubleView
      extends GenHeapBufferView.NewHeapBufferView[DoubleBuffer] {
    def bytesPerElem: Int = 8

    def apply(
        capacity: Int,
        byteArray: Array[Byte],
        byteArrayOffset: Int,
        initialPosition: Int,
        initialLimit: Int,
        readOnly: Boolean,
        isBigEndian: Boolean
    ): DoubleBuffer = {
      new HeapByteBufferDoubleView(
        capacity,
        byteArray,
        byteArrayOffset,
        initialPosition,
        initialLimit,
        readOnly,
        isBigEndian
      )
    }
  }

  @inline
  private[nio] def fromHeapByteBuffer(byteBuffer: HeapByteBuffer): DoubleBuffer =
    GenHeapBufferView.generic_fromHeapByteBuffer(byteBuffer)
}
