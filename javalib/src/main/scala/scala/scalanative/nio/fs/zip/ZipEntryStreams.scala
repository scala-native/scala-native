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
    // A channel reads stored data where it is, by the size of the entry
    if (entry.method == Stored && entry.compressedSize != entry.size)
      throw new ZipException("invalid stored entry (sizes differ)")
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

  /* Common to both kinds of streams: reads the compressed bytes, counts
   * what was produced and checks size and CRC at the end of the data.
   */
  private abstract class EntryStream(
      fs: ZipFileSystem,
      entry: ZipEntryRecord,
      start: Long
  ) extends InputStream {
    protected val window = new Window(fs, entry, start, entry.compressedSize)
    private val crc = new CRC32()
    private val one = new Array[Byte](1)
    protected var produced = 0L
    protected var closed = false
    private var verified = false
    // Skipped data is not read: its CRC is unknown
    protected var crcKnown = true

    protected def checkNotClosed(): Unit =
      if (closed) throw new IOException("Stream closed")

    // Closed by itself, no longer by the file system
    protected def handBack(): Unit = fs.handedBack(this)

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

    /* Reads at least one byte into `buf`, -1 at the end of the data. */
    protected def readSome(buf: Array[Byte], off: Int, len: Int): Int

    // Streams are used by one thread at a time, or by several safely
    override final def read(buf: Array[Byte], off: Int, len: Int): Int =
      synchronized {
        checkNotClosed()
        if (off < 0 || len < 0 || len > buf.length - off)
          throw new IndexOutOfBoundsException()
        if (len == 0) 0 else readSome(buf, off, len)
      }

    override def read(): Int = synchronized {
      var n = read(one, 0, 1)
      while (n == 0) n = read(one, 0, 1)
      if (n < 0) -1 else one(0) & 0xff
    }

    override def available(): Int = synchronized {
      checkNotClosed()
      Math.min(Int.MaxValue.toLong, Math.max(0L, entry.size - produced)).toInt
    }
  }

  private final class StoredStream(
      fs: ZipFileSystem,
      entry: ZipEntryRecord,
      start: Long
  ) extends EntryStream(fs, entry, start) {
    protected def readSome(buf: Array[Byte], off: Int, len: Int): Int = {
      val n = window.read(buf, off, len)
      if (n < 0) { atEnd(); -1 }
      else { account(buf, off, n); n }
    }

    override def skip(n: Long): Long = synchronized {
      checkNotClosed()
      val skipped = Math.max(0L, Math.min(n, window.remaining))
      if (skipped > 0) {
        window.consumed += skipped
        produced += skipped
        crcKnown = false
      }
      skipped
    }

    override def close(): Unit = synchronized {
      closed = true
      handBack()
    }
  }

  private final class InflatingStream(
      fs: ZipFileSystem,
      entry: ZipEntryRecord,
      start: Long
  ) extends EntryStream(fs, entry, start) {
    private val inflater = new Inflater(true)
    private val input = new Array[Byte](
      Math.max(64L, Math.min(8192L, entry.compressedSize)).toInt
    )
    private var dummyGiven = false

    protected def readSome(buf: Array[Byte], off: Int, len: Int): Int = {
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

    // The inherited one reads in steps, which other reads could come between
    override def skip(n: Long): Long = synchronized(super.skip(n))

    override def close(): Unit = synchronized {
      if (!closed) {
        closed = true
        inflater.end()
        handBack()
      }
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
  private val buffer = new Array[Byte](8192)
  // The CRC of the data read so far, while it is read in order from its
  // start: checked at its end, as streams do
  private val crc = new CRC32()
  private var crcPos = 0L

  private def checkOpen(): Unit =
    if (!open) throw new ClosedChannelException()

  override def isOpen(): Boolean = open

  override def close(): Unit = synchronized {
    if (open) {
      open = false
      try if (stream != null) stream.close()
      finally fs.handedBack(this)
    }
  }

  override def size(): Long = {
    checkOpen()
    entry.size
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

  override def read(dst: ByteBuffer): Int = synchronized {
    checkOpen()
    // Before data is consumed which could then not be delivered
    if (dst.isReadOnly()) throw new IllegalArgumentException("Read-only buffer")
    if (!dst.hasRemaining()) 0
    else if (pos >= entry.size) -1
    else if (entry.method == ZipFormat.Stored) readStored(dst)
    else readInflated(dst)
  }

  private def readInflated(dst: ByteBuffer): Int = {
    if (stream == null || streamPos > pos) {
      if (stream != null) stream.close()
      stream = fs.newEntryStream(entry)
      streamPos = 0L
    }
    while (streamPos < pos) {
      val want = Math.min(buffer.length.toLong, pos - streamPos).toInt
      val n = stream.read(buffer, 0, want)
      if (n < 0) throw new ZipException("unexpected end of entry data")
      streamPos += n
    }
    val n = readInto(dst)(stream.read(_, _, _))
    if (n > 0) {
      pos += n
      streamPos += n
      // The stream checks size and CRC when it is read past its end
      if (pos == entry.size && stream.read(buffer, 0, 1) >= 0)
        throw new ZipException("invalid entry size (longer than recorded)")
    }
    n
  }

  private def readStored(dst: ByteBuffer): Int = {
    val start = fs.dataOffset(entry)
    val n = readInto(dst) { (buf, off, len) =>
      val read = fs.readData(entry, buf, off, len, start + pos)
      if (read > 0 && pos == crcPos) {
        crc.update(buf, off, read)
        crcPos += read
      }
      read
    }
    if (n <= 0) throw new ZipException("unexpected end of archive")
    pos += n
    if (pos == entry.size && crcPos == entry.size) {
      crcPos = -1 // checked once
      if (crc.getValue() != entry.crc)
        throw new ZipException(
          "invalid entry CRC (expected 0x" + java.lang.Long.toHexString(
            entry.crc
          ) + " but got 0x" + java.lang.Long.toHexString(crc.getValue()) + ")"
        )
    }
    n
  }

  /* Reads with `read(buf, off, len)` into `dst`, at most up to the end of
   * the entry; into its array if it has one.
   */
  private def readInto(
      dst: ByteBuffer
  )(read: (Array[Byte], Int, Int) => Int): Int = {
    val len = Math.min(dst.remaining().toLong, entry.size - pos).toInt
    if (dst.hasArray()) {
      val n = read(dst.array(), dst.arrayOffset() + dst.position(), len)
      if (n > 0) dst.position(dst.position() + n)
      n
    } else {
      val n = read(buffer, 0, Math.min(len, buffer.length))
      if (n > 0) dst.put(buffer, 0, n)
      n
    }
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
