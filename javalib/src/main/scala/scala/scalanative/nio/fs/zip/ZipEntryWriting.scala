package scala.scalanative.nio.fs.zip

import java.io.{IOException, OutputStream}
import java.nio.ByteBuffer
import java.nio.channels.{
  ClosedChannelException, FileChannel, NonReadableChannelException,
  SeekableByteChannel
}
import java.nio.file.attribute.FileAttribute
import java.nio.file.{Files, OpenOption, Path, StandardOpenOption}
import java.util.zip.{CRC32, Deflater}

/* Bytes of an entry which are not in the archive: kept in memory while
 * small, in a temporary file once they grow. Read and written at any
 * position.
 */
private[zip] final class SpillBuffer {
  import SpillBuffer._

  private var memory = new Array[Byte](64)
  private var file: Path = null
  private var channel: FileChannel = null
  private var length = 0L
  private var released = false
  // A write failed part way
  private var failed = false

  def size: Long = synchronized(length)

  def isEmpty: Boolean = synchronized {
    checkUsable()
    length == 0L
  }

  private def checkUsable(): Unit = {
    if (released) throw new IOException("data of the entry was released")
    if (failed) throw new IOException("a write to the entry failed")
  }

  def write(buf: Array[Byte], off: Int, len: Int, position: Long): Unit =
    synchronized {
      checkUsable()
      if (position < 0 || position > Long.MaxValue - len)
        throw new IOException("position is too large")
      try writeAt(buf, off, len, position)
      catch {
        // What the buffer holds is no longer known
        case e: Throwable =>
          failed = true
          throw e
      }
    }

  private def writeAt(
      buf: Array[Byte],
      off: Int,
      len: Int,
      position: Long
  ): Unit = {
    val end = position + len
    if (channel == null && end > Threshold) spill()
    if (channel == null) {
      if (end > memory.length) {
        val grown = Math.min(
          Math.max(end, memory.length.toLong * 2),
          Threshold.toLong
        )
        memory = java.util.Arrays.copyOf(memory, grown.toInt)
      }
      // Writing past the end leaves zeros in between
      if (position > length)
        java.util.Arrays.fill(memory, length.toInt, position.toInt, 0.toByte)
      System.arraycopy(buf, off, memory, position.toInt, len)
    } else {
      val bb = ByteBuffer.wrap(buf, off, len)
      var at = position
      while (bb.hasRemaining()) at += channel.write(bb, at)
    }
    if (end > length) length = end
  }

  def read(buf: Array[Byte], off: Int, len: Int, position: Long): Int =
    synchronized {
      checkUsable()
      if (position >= length) return if (len == 0) 0 else -1
      val n = Math.min(len.toLong, length - position).toInt
      if (channel == null) {
        System.arraycopy(memory, position.toInt, buf, off, n)
        n
      } else channel.read(ByteBuffer.wrap(buf, off, n), position)
    }

  def truncate(newLength: Long): Unit = synchronized {
    checkUsable()
    if (newLength < length) {
      length = newLength
      if (channel != null) channel.truncate(newLength)
    }
  }

  private def spill(): Unit = {
    file = Files.createTempFile("zipfs", ".tmp", Array.empty[FileAttribute[_]])
    channel = FileChannel.open(
      file,
      Array[OpenOption](StandardOpenOption.READ, StandardOpenOption.WRITE)
    )
    val bb = ByteBuffer.wrap(memory, 0, length.toInt)
    while (bb.hasRemaining()) channel.write(bb, bb.position().toLong)
    memory = null
  }

  /** Frees the memory or the temporary file; reading is no longer possible. */
  def release(): Unit = synchronized {
    if (!released) {
      released = true
      memory = null
      try if (channel != null) channel.close()
      finally if (file != null) Files.deleteIfExists(file)
    }
  }
}

private[zip] object SpillBuffer {
  // Larger entries go to a temporary file
  final val Threshold = 1 << 20
}

/* Collects the data of an entry being written: counts it, computes its
 * CRC and compresses it (method Deflated) into a SpillBuffer.
 */
private[zip] final class EntryEncoder(val method: Int) {
  import EntryEncoder._

  val data = new SpillBuffer
  private val crc32 = new CRC32()
  private var count = 0L
  // Made on the first write: most entries of some archives are empty
  private var deflater: Deflater = null
  private var out: Array[Byte] = null
  private var finished = false
  // A write failed: what the data holds no longer matches the counts
  private var failed = false

  def size: Long = count
  def crc: Long = crc32.getValue()

  def write(buf: Array[Byte], off: Int, len: Int): Unit =
    try {
      crc32.update(buf, off, len)
      count += len
      if (method != ZipFormat.Deflated) data.write(buf, off, len, data.size)
      else if (len > 0) {
        if (deflater == null) {
          deflater = new Deflater(Deflater.DEFAULT_COMPRESSION, true)
          out = new Array[Byte](8192)
        }
        deflater.setInput(buf, off, len)
        while (!deflater.needsInput()) drain()
      }
    } catch {
      case e: Throwable =>
        failed = true
        throw e
    }

  private def drain(): Unit = {
    val n = deflater.deflate(out, 0, out.length)
    if (n > 0) data.write(out, 0, n, data.size)
  }

  /** Ends the data; returns the buffer of the compressed data. */
  def finish(): SpillBuffer = {
    if (failed) throw new IOException("a write to the entry failed")
    if (!finished) {
      finished = true
      if (deflater != null) {
        try {
          deflater.finish()
          while (!deflater.finished()) drain()
        } finally deflater.end()
      } else if (method == ZipFormat.Deflated)
        // No data: a final, empty block with fixed Huffman codes (RFC 1951)
        data.write(EmptyDeflated, 0, EmptyDeflated.length, 0L)
    }
    data
  }

  /** Gives up the data. */
  def discard(): Unit = {
    if (!finished) {
      finished = true
      if (deflater != null) deflater.end()
    }
    data.release()
  }
}

private[zip] object EntryEncoder {
  private val EmptyDeflated = Array[Byte](3, 0)
}

/* An output stream to an entry: the entry is created or replaced when the
 * stream is closed.
 */
private[zip] final class ZipEntryOutputStream(
    fs: ZipFileSystem,
    path: ZipPath,
    encoder: EntryEncoder,
    createNew: Boolean
) extends OutputStream
    with scala.scalanative.nio.fs.DiscardableOutput {
  private var closed = false
  // Whether the entry was created: not when the file system closed first
  private var committed = false
  def isCommitted: Boolean = synchronized(committed)
  private val one = new Array[Byte](1)
  // The times the entry gets when it is created, null for the current time
  var times: Array[Long] = null

  private def checkNotClosed(): Unit =
    if (closed) throw new IOException("Stream closed")

  // The stream may be written by several threads
  override def write(b: Int): Unit = synchronized {
    one(0) = b.toByte
    write(one, 0, 1)
  }

  override def write(buf: Array[Byte], off: Int, len: Int): Unit =
    synchronized {
      checkNotClosed()
      if (off < 0 || len < 0 || len > buf.length - off)
        throw new IndexOutOfBoundsException()
      fs.checkOpen()
      encoder.write(buf, off, len)
    }

  override def close(): Unit = synchronized {
    if (!closed) {
      closed = true
      try {
        fs.commitEntry(path, encoder, createNew, times)
        committed = true
      } catch {
        case e: Throwable =>
          encoder.discard()
          throw e
      } finally fs.writeEnded(this, path, createNew)
    }
  }

  /** Closes the stream without creating or replacing the entry. */
  def discard(): Unit = synchronized {
    if (!closed) {
      closed = true
      try encoder.discard()
      finally fs.writeEnded(this, path, createNew)
    }
  }
}

/* A writable channel to an entry. Its content is kept uncompressed while it
 * is open; the entry is created or replaced when it is closed.
 */
private[zip] final class ZipEntryWriteChannel(
    fs: ZipFileSystem,
    path: ZipPath,
    content: SpillBuffer,
    readable: Boolean,
    append: Boolean,
    method: Int,
    createNew: Boolean
) extends SeekableByteChannel {
  private var open = true
  private var pos = if (append) content.size else 0L
  // Made on the first use: most entries of some archives are empty
  private var buffer: Array[Byte] = null

  private def checkOpen(): Unit = if (!open) throw new ClosedChannelException()

  private def ensureBuffer(): Unit =
    if (buffer == null) buffer = new Array[Byte](8192)

  override def isOpen(): Boolean = open

  // Operations are serialized: they share `buffer` and `pos`
  override def read(dst: ByteBuffer): Int = synchronized {
    checkOpen()
    if (!readable) throw new NonReadableChannelException()
    if (dst.isReadOnly()) throw new IllegalArgumentException("Read-only buffer")
    if (!dst.hasRemaining()) return 0
    ensureBuffer()
    val n =
      content.read(buffer, 0, Math.min(dst.remaining(), buffer.length), pos)
    if (n > 0) {
      dst.put(buffer, 0, n)
      pos += n
    }
    n
  }

  override def write(src: ByteBuffer): Int = synchronized {
    checkOpen()
    fs.checkOpen()
    if (append) pos = content.size
    val total = src.remaining()
    if (total > 0) ensureBuffer()
    while (src.hasRemaining()) {
      val n = Math.min(src.remaining(), buffer.length)
      src.get(buffer, 0, n)
      content.write(buffer, 0, n, pos)
      pos += n
    }
    total
  }

  override def position(): Long = synchronized {
    checkOpen()
    pos
  }

  override def position(newPosition: Long): SeekableByteChannel =
    synchronized {
      if (newPosition < 0) throw new IllegalArgumentException()
      checkOpen()
      pos = newPosition
      this
    }

  override def size(): Long = synchronized {
    checkOpen()
    content.size
  }

  override def truncate(size: Long): SeekableByteChannel = synchronized {
    if (size < 0) throw new IllegalArgumentException()
    checkOpen()
    content.truncate(size)
    if (pos > size) pos = size
    this
  }

  override def close(): Unit = synchronized {
    if (open) {
      open = false
      val encoder = new EntryEncoder(method)
      try {
        fs.checkOpen()
        if (!content.isEmpty) {
          ensureBuffer()
          var at = 0L
          var n = content.read(buffer, 0, buffer.length, at)
          while (n > 0) {
            encoder.write(buffer, 0, n)
            at += n
            n = content.read(buffer, 0, buffer.length, at)
          }
        }
        fs.commitEntry(path, encoder, createNew)
      } catch {
        case e: Throwable =>
          encoder.discard()
          throw e
      } finally {
        try content.release()
        finally fs.writeEnded(this, path, createNew)
      }
    }
  }
}
