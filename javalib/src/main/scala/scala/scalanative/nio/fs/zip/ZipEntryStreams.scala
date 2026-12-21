package scala.scalanative.nio.fs.zip

import java.io.{IOException, InputStream}
import java.nio.ByteBuffer
import java.nio.channels.{
  ClosedChannelException, NonWritableChannelException, SeekableByteChannel
}
import java.util.zip.{CRC32, DataFormatException, Inflater, ZipException}

private[zip] object ZipEntryStreams {
  import ZipFormat._

  def checkReadable(entry: ZipEntryRecord): Unit = {
    if ((entry.flags & FlagEncrypted) != 0)
      throw new ZipException("encrypted entries are not supported")
    if (entry.method != Stored && entry.method != Deflated)
      throw new ZipException(
        "unsupported compression method " + entry.method
      )
  }

  /** The uncompressed data of `entry`, whose data starts at `start`. */
  def open(fs: ZipFileSystem, entry: ZipEntryRecord, start: Long): InputStream =
    if (entry.method == Stored) new StoredStream(fs, entry, start)
    else new InflatingStream(fs, entry, start)

  /* The compressed bytes of an entry, read from the archive in chunks. */
  private final class Window(
      fs: ZipFileSystem,
      entry: ZipEntryRecord,
      start: Long,
      val length: Long
  ) {
    var consumed = 0L

    def remaining: Long = length - consumed

    def read(buf: Array[Byte], off: Int, len: Int): Int = {
      val n = Math.min(len.toLong, remaining).toInt
      if (n == 0) return if (len == 0) 0 else -1
      var total = 0
      while (total < n) {
        val r =
          fs.readData(entry, buf, off + total, n - total, start + consumed)
        if (r <= 0) throw new ZipException("unexpected end of archive")
        consumed += r
        total += r
      }
      total
    }
  }

  /* Common to both kinds of streams: counts what was produced and checks
   * size and CRC at the end of the data.
   */
  private abstract class EntryStream(entry: ZipEntryRecord)
      extends InputStream {
    private val crc = new CRC32()
    private val one = new Array[Byte](1)
    protected var produced = 0L
    protected var closed = false
    private var verified = false
    // Skipped data is not read: its CRC is unknown
    protected var crcKnown = true

    protected def checkNotClosed(): Unit =
      if (closed) throw new IOException("Stream closed")

    protected def account(buf: Array[Byte], off: Int, n: Int): Unit =
      if (n > 0) {
        if (crcKnown) crc.update(buf, off, n)
        produced += n
        if (produced > entry.size)
          throw new ZipException("invalid entry size (longer than recorded)")
      }

    protected def atEnd(): Unit =
      if (!verified) {
        verified = true
        if (produced != entry.size)
          throw new ZipException(
            s"invalid entry size (expected ${entry.size} but got $produced bytes)"
          )
        if (crcKnown && crc.getValue() != entry.crc)
          throw new ZipException(
            "invalid entry CRC (expected 0x" + java.lang.Long.toHexString(
              entry.crc
            ) + " but got 0x" + java.lang.Long.toHexString(crc.getValue()) + ")"
          )
      }

    override def read(): Int = {
      var n = read(one, 0, 1)
      while (n == 0) n = read(one, 0, 1)
      if (n < 0) -1 else one(0) & 0xff
    }

    override def available(): Int = {
      checkNotClosed()
      Math.min(Int.MaxValue.toLong, Math.max(0L, entry.size - produced)).toInt
    }
  }

  private final class StoredStream(
      fs: ZipFileSystem,
      entry: ZipEntryRecord,
      start: Long
  ) extends EntryStream(entry) {
    private val window = new Window(fs, entry, start, entry.compressedSize)

    override def read(buf: Array[Byte], off: Int, len: Int): Int = {
      checkNotClosed()
      if (off < 0 || len < 0 || len > buf.length - off)
        throw new IndexOutOfBoundsException()
      if (len == 0) return 0
      val n = window.read(buf, off, len)
      if (n < 0) { atEnd(); -1 }
      else { account(buf, off, n); n }
    }

    override def skip(n: Long): Long = {
      checkNotClosed()
      val skipped = Math.max(0L, Math.min(n, window.remaining))
      if (skipped > 0) {
        window.consumed += skipped
        produced += skipped
        crcKnown = false
      }
      skipped
    }

    override def close(): Unit = closed = true
  }

  private final class InflatingStream(
      fs: ZipFileSystem,
      entry: ZipEntryRecord,
      start: Long
  ) extends EntryStream(entry) {
    private val window = new Window(fs, entry, start, entry.compressedSize)
    private val inflater = new Inflater(true)
    private val input = new Array[Byte](
      Math.max(64L, Math.min(8192L, entry.compressedSize)).toInt
    )
    private var dummyGiven = false

    override def read(buf: Array[Byte], off: Int, len: Int): Int = {
      checkNotClosed()
      if (off < 0 || len < 0 || len > buf.length - off)
        throw new IndexOutOfBoundsException()
      if (len == 0) return 0
      var n = 0
      while (n == 0) {
        if (inflater.finished() || inflater.needsDictionary()) {
          if (inflater.needsDictionary())
            throw new ZipException("invalid deflated data (needs dictionary)")
          atEnd()
          return -1
        }
        if (inflater.needsInput()) {
          val r = window.read(input, 0, input.length)
          if (r > 0) inflater.setInput(input, 0, r)
          else if (!dummyGiven) {
            /* zlib may want one byte more than the raw deflate data to
             * report its end
             */
            dummyGiven = true
            input(0) = 0
            inflater.setInput(input, 0, 1)
          } else
            throw new ZipException("unexpected end of deflated data")
        }
        n =
          try inflater.inflate(buf, off, len)
          catch {
            case e: DataFormatException =>
              throw new ZipException(
                "invalid deflated data: " + e.getMessage()
              )
          }
      }
      account(buf, off, n)
      n
    }

    override def close(): Unit =
      if (!closed) {
        closed = true
        inflater.end()
      }
  }
}

/* A read-only channel over the uncompressed data of an entry. Stored data
 * is read at any position; deflated data is inflated from the start again
 * when the position moves backwards.
 */
private[zip] final class ZipEntryChannel(
    fs: ZipFileSystem,
    entry: ZipEntryRecord
) extends SeekableByteChannel {
  private var open = true
  private var pos = 0L
  private var stream: InputStream = null
  private var streamPos = 0L
  private val skipBuffer = new Array[Byte](8192)
  private var dataStart = -1L

  private def checkOpen(): Unit =
    if (!open) throw new ClosedChannelException()

  override def isOpen(): Boolean = open

  override def close(): Unit = if (open) {
    open = false
    if (stream != null) stream.close()
  }

  override def size(): Long = {
    checkOpen()
    entry.size
  }

  override def position(): Long = {
    checkOpen()
    pos
  }

  override def position(newPosition: Long): SeekableByteChannel = {
    if (newPosition < 0) throw new IllegalArgumentException()
    checkOpen()
    pos = newPosition
    this
  }

  override def read(dst: ByteBuffer): Int = {
    checkOpen()
    if (!dst.hasRemaining()) return 0
    if (pos >= entry.size) return -1
    if (entry.method == ZipFormat.Stored) return readStored(dst)
    if (stream == null || streamPos > pos) {
      if (stream != null) stream.close()
      stream = fs.newEntryStream(entry)
      streamPos = 0L
    }
    while (streamPos < pos) {
      val want = Math.min(skipBuffer.length.toLong, pos - streamPos).toInt
      val n = stream.read(skipBuffer, 0, want)
      if (n < 0) throw new ZipException("unexpected end of entry data")
      streamPos += n
    }
    val len = Math.min(dst.remaining().toLong, entry.size - pos).toInt
    val bytes = new Array[Byte](len)
    val n = stream.read(bytes, 0, len)
    if (n > 0) {
      dst.put(bytes, 0, n)
      pos += n
      streamPos += n
    }
    n
  }

  private def readStored(dst: ByteBuffer): Int = {
    if (dataStart < 0) dataStart = fs.dataOffset(entry)
    val len = Math.min(dst.remaining().toLong, entry.size - pos).toInt
    val bytes = new Array[Byte](len)
    var total = 0
    while (total < len) {
      val n =
        fs.readData(entry, bytes, total, len - total, dataStart + pos + total)
      if (n <= 0) throw new ZipException("unexpected end of archive")
      total += n
    }
    dst.put(bytes, 0, total)
    pos += total
    total
  }

  override def write(src: ByteBuffer): Int = {
    checkOpen()
    throw new NonWritableChannelException()
  }

  override def truncate(size: Long): SeekableByteChannel = {
    checkOpen()
    throw new NonWritableChannelException()
  }
}
