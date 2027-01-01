package scala.scalanative.runtime.dwarf

import java.io.{EOFException, File, RandomAccessFile}

import scalanative.unsigned._

/** Buffered big-endian reader. Readers in many threads can share the file. It
 *  is not read through its channel, as an interrupt of the thread would close
 *  it.
 */
private[runtime] class BinaryFile private (file: RandomAccessFile) {
  def this(file: File) = this(new RandomAccessFile(file, "r"))

  private val bytes = new Array[Byte](BinaryFile.BufferSize)
  // Position of the buffer in the file
  private var origin = 0L
  private var count = 0
  private var idx = 0

  /** Another reader of the same file, for use by another thread. */
  def reader(): BinaryFile = new BinaryFile(file)

  def position(): Long = origin + idx

  def seek(pos: Long): Unit = {
    if (pos < 0) throw new EOFException(s"Negative position $pos")
    val inBuffer = pos - origin
    if (0 <= inBuffer && inBuffer <= count) idx = inBuffer.toInt
    else {
      origin = pos
      count = 0
      idx = 0
    }
  }

  private def fill(): Unit = {
    origin += count
    count = 0
    idx = 0
    val n = file.synchronized {
      file.seek(origin)
      file.read(bytes)
    }
    if (n <= 0) throw new EOFException()
    count = n
  }

  def readByte(): Byte = {
    if (idx == count) fill()
    val byte = bytes(idx)
    idx += 1
    byte
  }
  def readUnsignedByte(): UByte = readByte().toUByte
  def readUnsignedShort(): UShort = {
    val high = readByte() & 0xff
    ((high << 8) | (readByte() & 0xff)).toUShort
  }
  def readInt(): Int = {
    var result = 0
    var i = 0
    while (i < 4) {
      result = (result << 8) | (readByte() & 0xff)
      i += 1
    }
    result
  }
  def readLong(): Long = {
    val high = readInt().toLong
    (high << 32) | (readInt() & 0xffffffffL)
  }
  def readNBytes(bytes: Int): Array[Byte] = {
    val arr = new Array[Byte](bytes.max(0))
    readFully(arr)
    arr
  }

  def readWhile(
      predicate: Byte => Boolean,
      end: Long = Long.MaxValue
  ): Array[Byte] = {
    val builder = scala.Array.newBuilder[Byte]
    var atEnd = false
    while (!atEnd && position() < end) {
      val byte = readByte()
      if (predicate(byte)) builder += byte
      else atEnd = true
    }
    builder.result()
  }

  def readFully(ar: Array[Byte]): Unit = {
    var i = 0
    while (i < ar.length) {
      if (idx == count) fill()
      val n = (count - idx).min(ar.length - i)
      System.arraycopy(bytes, idx, ar, i, n)
      idx += n
      i += n
    }
  }

  def skipNBytes(n: Long): Unit = seek(position() + n)

  def close(): Unit = file.close()
}
private object BinaryFile {
  final val BufferSize = 8192
}
