package java.util.zip

import java.io.{
  EOFException, IOException, InputStream, PushbackInputStream,
  UTFDataFormatException
}
import java.nio.charset.{Charset, StandardCharsets}
import java.util.jar.JarEntry

// Ported from Apache Harmony. Updated, especially Charset, for Scala Native.

class ZipInputStream(_in: InputStream, charset: Charset)
    extends InflaterInputStream(
      new PushbackInputStream(_in, 4096),
      new Inflater(true)
    )
    with ZipConstants {
  import ZipInputStream._

  def this(in: InputStream) = this(in, StandardCharsets.UTF_8)

  private var entriesEnd: Boolean = false
  private var hasDD: Boolean = false // DD == DataDescriptor
  // ZIP64 entries have 8-byte sizes in their data descriptor
  private var hasZip64DD: Boolean = false
  private var entryIn: Long = 0L
  private var inRead: Long = 0L
  // Bytes inflated from the current entry; the native totals of the
  // Inflater are 32 bits wide on Windows
  private var inflated: Long = 0L
  private var lastRead: Int = 0
  private[zip] var currentEntry: ZipEntry = null
  // Set once a read reports the end of the current entry, or by closeEntry()
  private var entryEOF: Boolean = false
  private final var hdrBuf: Array[Byte] = new Array[Byte](LOCHDR - LOCVER)
  private final var crc: CRC32 = new CRC32

  override def close(): Unit =
    if (!closed) {
      try closeEntry() // Close the current entry
      finally super.close()
    }

  def closeEntry(): Unit = {
    if (closed) {
      throw new IOException("Stream closed")
    }
    entryEOF = true
    if (currentEntry == null) {
      return
    }
    if (currentEntry.isInstanceOf[JarEntry]) {
      val temp = currentEntry.asInstanceOf[JarEntry].getAttributes()
      if (temp != null && temp.containsKey("hidden")) {
        return
      }
    }

    /*
     * The following code is careful to leave the ZipInputStream in a
     * consistent state, even when close() results in an exception. It does
     * so by:
     *  - pushing bytes back into the source stream
     *  - reading a data descriptor footer from the source stream
     *  - resetting fields that manage the entry being closed
     */

    // Ensure all entry bytes are read
    var failure: Exception = null
    try {
      skip(Long.MaxValue)
    } catch {
      case e: Exception =>
        failure = e
    }

    var inB, out: Long = 0L
    if (currentEntry.compressionMethod == DEFLATED) {
      inB = entryIn - inf.getRemaining()
      out = inflated
    } else {
      inB = inRead
      out = inRead
    }
    val diff = (entryIn - inB).toInt
    // Pushback any required bytes
    if (diff != 0) {
      in.asInstanceOf[PushbackInputStream].unread(buf, len - diff, diff)
    }

    try {
      readAndVerifyDataDescriptor(inB, out)
    } catch {
      case e: Exception =>
        if (failure == null) { // otherwise we're already going to throw
          failure = e
        }
    }

    inf.reset()
    lastRead = 0
    inRead = 0L
    entryIn = 0L
    inflated = 0L
    len = 0
    crc.reset()
    currentEntry = null

    if (failure != null) {
      failure match {
        case _: IOException | _: RuntimeException => throw failure
        case e                                    =>
          val error = new AssertionError()
          error.initCause(failure)
          throw error
      }
    }

  }

  // Reads `n` bytes of the stream into `hdrBuf` at `off`
  private def readHeaderBytes(off: Int, n: Int): Unit = {
    var count = 0
    while (count != n) {
      val read = in.read(hdrBuf, off + count, n - count)
      if (read == -1) {
        throw new EOFException()
      }
      count += read
    }
  }

  // Whether a data descriptor without signature in `hdrBuf` fits the data
  private def descriptorMatches(sizeLen: Int, inB: Long, out: Long): Boolean = {
    def sizeAt(at: Int) =
      if (sizeLen == 8) ZipFile.getU64(hdrBuf, at) else getLong(hdrBuf, at)
    getLong(hdrBuf, 0) == crc.getValue() && sizeAt(4) == inB &&
      sizeAt(4 + sizeLen) == out
  }

  private def readAndVerifyDataDescriptor(inB: Long, out: Long): Unit = {
    if (hasDD) {
      /* The signature of a data descriptor is optional (APPNOTE 4.3.9.3):
       * without it, the descriptor starts with the CRC. A CRC equal to the
       * signature is told apart by the fields matching the data read.
       */
      val sizeLen = if (hasZip64DD) 8 else 4
      val unsignedLen = 4 + 2 * sizeLen
      readHeaderBytes(0, unsignedLen)
      val crcAt =
        if (getLong(hdrBuf, 0) == EXTSIG &&
            !descriptorMatches(sizeLen, inB, out)) {
          readHeaderBytes(unsignedLen, 4)
          4
        } else 0
      currentEntry.crc = getLong(hdrBuf, crcAt)
      if (hasZip64DD) {
        currentEntry.compressedSize = ZipFile.getU64(hdrBuf, crcAt + 4)
        currentEntry.size = ZipFile.getU64(hdrBuf, crcAt + 12)
      } else {
        currentEntry.compressedSize = getLong(hdrBuf, crcAt + 4)
        currentEntry.size = getLong(hdrBuf, crcAt + 8)
      }
    }
    if (currentEntry.crc != crc.getValue()) {
      throw new ZipException("Crc mismatch")
    }
    if (currentEntry.compressedSize != inB || currentEntry.size != out) {
      throw new ZipException("Size mismatch")
    }
  }

  def getNextEntry(): ZipEntry = {
    closeEntry()
    if (entriesEnd) {
      null
    } else {
      var x, count = 0
      while (count != 4) {
        count += {
          val read = in.read(hdrBuf, count, 4 - count)
          x = read
          read
        }
        if (x == -1) {
          return null
        }
      }
      val hdr = getLong(hdrBuf, 0)
      if (hdr == CENSIG) {
        entriesEnd = true
        return null
      }
      if (hdr != LOCSIG) {
        return null
      }

      // Read the local header
      count = 0
      while (count != (LOCHDR - LOCVER)) {
        count += {
          val read = in.read(hdrBuf, count, (LOCHDR - LOCVER) - count)
          x = read
          read
        }
        if (x == -1) {
          throw new EOFException()
        }
      }

      val version = getShort(hdrBuf, 0) & 0xff
      if (version > ZIPLocalHeaderVersionNeeded)
        throw new ZipException("Cannot read version")

      val flags = getShort(hdrBuf, LOCFLG - LOCVER)
      hasDD = ((flags & ZIPDataDescriptorFlag) == ZIPDataDescriptorFlag)
      val cetime = getShort(hdrBuf, LOCTIM - LOCVER)
      val cemodDate = getShort(hdrBuf, LOCTIM - LOCVER + 2)
      val cecompressionMethod = getShort(hdrBuf, LOCHOW - LOCVER)
      val cecrc = getLong(hdrBuf, LOCCRC - LOCVER)
      var cecompressedSize = getLong(hdrBuf, LOCSIZ - LOCVER)
      var cesize = getLong(hdrBuf, LOCLEN - LOCVER)
      val sizesAreZip64 = cecompressedSize == ZipEntry.ZIP64_MAGICVAL ||
        cesize == ZipEntry.ZIP64_MAGICVAL

      val flen = getShort(hdrBuf, LOCNAM - LOCVER)
      if (flen == 0)
        throw new ZipException("Entry is not named")

      val elen = getShort(hdrBuf, LOCEXT - LOCVER)

      val nameBuf = new Array[Byte](flen)

      count = 0
      while (count != flen) {
        count += {
          val read = in.read(nameBuf, count, flen - count)
          x = read
          read
        }
        if (x == -1) {
          throw new EOFException()
        }
      }

      // Published only once the whole header is read and checked
      val entry = createZipEntry(
        ZipByteConversions.bytesToString(nameBuf, flags.toShort, charset)
      )

      entry.time = cetime
      entry.modDate = cemodDate
      entry.setMethod(cecompressionMethod)
      if (elen > 0) {
        count = 0
        val e = new Array[Byte](elen)
        while (count != elen) {
          count += {
            val read = in.read(e, count, elen - count)
            x = read
            read
          }
          if (x == -1) {
            throw new EOFException()
          }
        }
        entry.setExtra(e)
      }

      /* A ZIP64 local header has 0xFFFFFFFF sizes, with both real sizes in
       * its ZIP64 extended information extra field (APPNOTE 4.5.3). The
       * data descriptor of such an entry has 8-byte sizes (APPNOTE 4.3.9.2).
       * A data descriptor after zero sizes keeps 4-byte sizes even if
       * there is a ZIP64 extra field, as JDK 21 and 27 read it.
       */
      val zip64Extra =
        if (sizesAreZip64) ZipEntry.zip64Extra(entry.extra)
        else null
      hasZip64DD = hasDD && zip64Extra != null
      if (!hasDD) {
        if (zip64Extra != null) {
          cesize = zip64Extra.next()
          cecompressedSize = zip64Extra.next()
        } else if (sizesAreZip64)
          // Without the extra field, the end of the data is not known
          throw new ZipException("Missing ZIP64 extra field")
        // Stored data is read up to its size: it must be the compressed one
        if (cecompressionMethod == ZipEntry.STORED && (flags & 1) == 0 &&
            cesize != cecompressedSize)
          throw new ZipException("Stored entry sizes differ")
        entry.setCrc(cecrc)
        entry.size = cesize
        entry.compressedSize = cecompressedSize
      }

      currentEntry = entry
      entryEOF = false
      entry
    }
  }

  override def read(buffer: Array[Byte], start: Int, length: Int): Int = {
    val n = readEntry(buffer, start, length)
    if (n == -1 && currentEntry != null) entryEOF = true
    n
  }

  private def readEntry(buffer: Array[Byte], start: Int, length: Int): Int = {
    if (closed) {
      throw new IOException("Stream closed")
    }
    if (inf.finished() || currentEntry == null) {
      return -1
    }
    // avoid int overflow, check null buffer
    if (start > buffer.length || length < 0 || start < 0
        || buffer.length - start < length) {
      throw new ArrayIndexOutOfBoundsException()
    }

    if (currentEntry.compressionMethod == STORED) {
      val csize = currentEntry.size

      if (inRead >= csize) {
        return -1
      }

      if (lastRead >= len) {
        lastRead = 0
        if ({ len = in.read(buf); len } == -1) {
          eof = true
          return -1
        }
        entryIn += len
      }
      var toRead = if (length > (len - lastRead)) len - lastRead else length
      if ((csize - inRead) < toRead) {
        toRead = (csize - inRead).toInt
      }
      System.arraycopy(buf, lastRead, buffer, start, toRead)
      lastRead += toRead
      inRead += toRead
      crc.update(buffer, start, toRead)
      return toRead
    }
    if (inf.needsInput()) {
      fill()
      if (len > 0) {
        entryIn += len
      }
    }
    var read = 0
    try {
      read = inf.inflate(buffer, start, length)
    } catch {
      case e: DataFormatException =>
        throw new ZipException(e.getMessage())
    }
    if (read == 0 && inf.finished()) {
      -1
    } else if (read == 0 && len == -1 && length > 0) {
      // The data ends before the deflated stream does
      throw new EOFException()
    } else {
      crc.update(buffer, start, read)
      inflated += read
      read
    }
  }

  override def skip(value: Long): Long = {
    if (value < 0) {
      throw new IllegalArgumentException()
    }

    var skipped = 0L
    val b = new Array[Byte](Math.min(value, 2048L).toInt)
    while (skipped != value) {
      val rem = value - skipped
      val x =
        read(b, 0, if (b.length > rem) rem.toInt else b.length)
      if (x == -1) {
        return skipped
      }
      skipped += x
    }
    skipped
  }

  override def available(): Int = {
    if (closed) {
      throw new IOException("Stream closed")
    } else if (entryEOF) {
      0
    } else {
      // As specified, 1 until a read has reached the end of the entry
      1
    }
  }

  protected def createZipEntry(name: String): ZipEntry =
    new ZipEntry(name)

  private def getShort(buffer: Array[Byte], off: Int): Int =
    ZipFile.getU16(buffer, off)

  private def getLong(buffer: Array[Byte], off: Int): Long =
    ZipFile.getU32(buffer, off)
}

object ZipInputStream {
  final val DEFLATED = 8
  final val STORED = 0
  final val ZIPDataDescriptorFlag = 8
  final val ZIPLocalHeaderVersionNeeded = 45 // ZIP64
}
