package scala.scalanative.runtime.dwarf

import java.io.{EOFException, File, RandomAccessFile}
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

import scalanative.unsigned._

/** Buffered big-endian reader. Reads at absolute positions of the channel, so
 *  that readers in many threads can share it.
 */
private[runtime] class BinaryFile private (channel: FileChannel) {
  def this(file: File) = this(new RandomAccessFile(file, "r").getChannel())

  private val buffer = ByteBuffer.allocate(BinaryFile.BufferSize)
  private val bytes = buffer.array()
  // Position of the buffer in the file
  private var origin = 0L
  private var count = 0
  private var idx = 0

  /** Another reader of the same file, for use by another thread. */
  def reader(): BinaryFile = new BinaryFile(channel)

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
    buffer.clear()
    val n = channel.read(buffer, origin)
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

  def readWhile(predicate: Byte => Boolean): Array[Byte] = {
    val builder = scala.Array.newBuilder[Byte]
    var byte = readByte()
    while (predicate(byte)) {
      builder += byte
      byte = readByte()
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

  def close(): Unit = channel.close()
}
private object BinaryFile {
  final val BufferSize = 8192
}
