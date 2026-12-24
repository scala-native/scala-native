package java.util.zip

// Ported from Apache Harmony. Extensively changed for Scala Native.

import java.io.{
  BufferedInputStream, Closeable, File, InputStream, RandomAccessFile
}
import java.nio.charset.{Charset, StandardCharsets}
import java.util.{Enumeration, stream => jus}
import java.{util => ju}

class ZipFile(file: File, mode: Int, charset: Charset) extends Closeable {
  def this(file: File, mode: Int) = this(file, mode, StandardCharsets.UTF_8)
  def this(file: File, charset: Charset) =
    this(file, ZipFile.OPEN_READ, charset)
  def this(file: File) = this(file, StandardCharsets.UTF_8)
  def this(name: String, charset: Charset) = this(new File(name), charset)
  def this(name: String) = this(name, StandardCharsets.UTF_8)

  var archiveComment: String = null

  private final val fileName: String = file.getPath()

  if (mode != ZipFile.OPEN_READ &&
      mode != (ZipFile.OPEN_READ | ZipFile.OPEN_DELETE)) {
    throw new IllegalArgumentException()
  }

  private var fileToDeleteOnClose =
    if ((mode & ZipFile.OPEN_DELETE) != 0) {
      file
    } else {
      null
    }

  private var mRaf = new RandomAccessFile(fileName, "r")
  private val ler = new ZipEntry.LittleEndianReader()

  /* A note on concurrency:
   *
   *   One might expect to see the mEntires map wrapped in the heavy weight
   *   ju.Collections.synchronizedMap().  It may come to that but it would
   *   be nice to avoid that cost, if correctness can be established/maintained.
   *
   *   Most users of this class will probably be using it in a single thread.
   *   jdk.zipfs is defined in such a way that two or more threads in the
   *   same JVM/SN might come to access the same instance of this class.
   *
   *   The central directory is read when this class is instantiated, so
   *   a second instantiation would be blocked until the first completed.
   *
   *   All other uses of mEnties are read-only, so synchronization is OK
   *   there. Reading the entries is synchronized in RAF.
   *
   *   The working presumption is that any I/O reads done by this class
   *   that might block have the @blocking annotation at actual method
   *   which could block.
   *
   *   Now, let Cold Experience show what I have missed in this analysis.
   */

  /* The magic number 64 is a guess.
   * With the defaults of 16 entries and a 0.75 load factor, the map will
   * resize at 12 entries.  Seems like most zip archives will have more than
   * that number. With specified 64 entries and the default load factor,
   * the map will resize at 48 entries & the "growth" will be larger to
   * boot. The number could probably be more like 128 or so.
   */

  private val mEntries = new ju.LinkedHashMap[String, ZipEntry](64)

  // A file which is not a valid archive is not left open
  try readCentralDir()
  catch {
    case e: Throwable =>
      try mRaf.close()
      catch { case suppressed: Throwable => e.addSuppressed(suppressed) }
      throw e
  }

  override protected def finalize(): Unit =
    close()

  def close(): Unit = {
    val raf = mRaf

    if (raf != null) {
      raf.synchronized {
        mRaf = null
        raf.close()
      }
      if (fileToDeleteOnClose != null) {
        fileToDeleteOnClose.delete()
        fileToDeleteOnClose = null
      }
    }
  }

  private def checkNotClosed(): Unit =
    if (mRaf == null) {
      throw new IllegalStateException("Zip file closed.")
    }

  def entries(): Enumeration[_ <: ZipEntry] = {
    checkNotClosed()
    val iterator = mEntries.values().iterator()

    new Enumeration[ZipEntry] {
      override def hasMoreElements(): Boolean = iterator.hasNext()

      override def nextElement(): ZipEntry = {
        checkNotClosed()
        iterator.next()
      }
    }
  }

  def getComment(): String = {
    checkNotClosed()
    archiveComment
  }

  def getEntry(entryName: String): ZipEntry = {
    checkNotClosed()
    if (entryName == null)
      throw new NullPointerException()

    val me = mEntries
      .getOrDefault(
        entryName,
        mEntries.getOrDefault(entryName + "/", null)
      )

    if (me == null) null
    else me.clone().asInstanceOf[ZipEntry] // keep original entry immutable
  }

  def getInputStream(_entry: ZipEntry): InputStream = {
    if (_entry == null) {
      throw new NullPointerException()
    }
    val entry = getEntry(_entry.getName())

    if (entry == null) {
      null
    } else {
      val raf = mRaf
      raf.synchronized {
        // We don't know the entry data's start position. All we have is the
        // position of the entry's local header. At position 26 we find the
        // byte lengths of the name and of the extra data. The extra data
        // length may differ from the one in the central header, and the
        // name's byte length differs from its char count for non-ASCII names.
        val header = new Array[Byte](ZipFile.LOCHDR)
        raf.seek(entry.mLocalHeaderRelOffset)
        raf.readFully(header)
        if (ZipFile.getU32(header, 0) != ZipFile.LOCSIG) {
          throw new ZipException("invalid LOC header (bad signature)")
        }
        val dataStart = entry.mLocalHeaderRelOffset + ZipFile.LOCHDR +
          ZipFile.getU16(header, ZipFile.LOCNAM) +
          ZipFile.getU16(header, ZipFile.LOCEXT)
        if (entry.compressedSize > raf.length() - dataStart) {
          throw new ZipException("invalid LOC header (data beyond the end)")
        }
        val rafstrm = new ZipFile.RAFStream(raf, dataStart)
        rafstrm.mLength = dataStart + entry.compressedSize
        if (entry.compressionMethod == ZipEntry.DEFLATED) {
          val bufSize = Math.max(1024, Math.min(entry.getSize(), 65535L).toInt)
          new ZipFile.ZipInflaterInputStream(
            rafstrm,
            new Inflater(true),
            bufSize,
            entry
          )
        } else {
          rafstrm
        }
      }
    }
  }

  def getName(): String =
    fileName

  def size(): Int = {
    checkNotClosed()
    mEntries.size()
  }

  def stream(): jus.Stream[ZipEntry] = {
    checkNotClosed()
    val spliter = mEntries.values().spliterator()
    jus.StreamSupport.stream(spliter, parallel = false)
  }

  private def readCentralDir(): Unit = {
    var scanOffset = mRaf.length() - ZipFile.ENDHDR
    if (scanOffset < 0) {
      throw new ZipException("too short to be Zip")
    }

    var stopOffset = scanOffset - 65536
    if (stopOffset < 0) {
      stopOffset = 0
    }

    var done: Boolean = false
    while (!done) {
      mRaf.seek(scanOffset)
      if (ZipEntry.readIntLE(mRaf) == ZipFile.ENDSIG) {
        done = true
      } else {
        scanOffset -= 1
        if (scanOffset < stopOffset) {
          throw new ZipException("EOCD not found; not a Zip archive?")
        }
      }
    }

    val endOffset = scanOffset
    val endRecord = new Array[Byte](ZipFile.ENDHDR)
    mRaf.seek(endOffset)
    mRaf.readFully(endRecord)

    var diskNumber = ZipFile.getU16(endRecord, 4).toLong
    var diskWithCentralDir = ZipFile.getU16(endRecord, 6).toLong
    var numEntriesOnDisk = ZipFile.getU16(endRecord, ZipFile.ENDSUB).toLong
    var numEntries = ZipFile.getU16(endRecord, ZipFile.ENDTOT).toLong
    var centralDirOffset = ZipFile.getU32(endRecord, ZipFile.ENDOFF)

    val archiveCommentLen = ZipFile.getU16(endRecord, ZipFile.ENDCOM)
    val archiveCommentBytes = new Array[Byte](archiveCommentLen)
    mRaf.readFully(archiveCommentBytes)
    archiveComment = new String(archiveCommentBytes, charset)

    /* A ZIP64 archive has a ZIP64 end of central directory locator right
     * before the end of central directory record. It points to the ZIP64
     * end of central directory record, whose 4- and 8-byte fields replace
     * the end record fields that may be too small (APPNOTE 4.3.14, 4.3.15).
     */
    val zip64End = ZipFile.readZip64End(mRaf, endOffset)
    // Fields of the end record which are not 0xFFFF... must agree with it,
    // else bytes in entry data or a comment only look like a ZIP64 record
    val centralDirSize = ZipFile.getU32(endRecord, ZipFile.ENDSIZ)
    def agrees(r: Array[Byte]): Boolean =
      (diskNumber == 0xffffL || diskNumber == ZipFile.getU32(r, 16)) &&
        (diskWithCentralDir == 0xffffL ||
        diskWithCentralDir == ZipFile.getU32(r, 20)) &&
        (numEntriesOnDisk == 0xffffL ||
        numEntriesOnDisk == ZipFile.getU64(r, 24)) &&
        (numEntries == 0xffffL || numEntries == ZipFile.getU64(r, 32)) &&
        (centralDirSize == ZipEntry.ZIP64_MAGICVAL ||
        centralDirSize == ZipFile.getU64(r, 40)) &&
        (centralDirOffset == ZipEntry.ZIP64_MAGICVAL ||
        centralDirOffset == ZipFile.getU64(r, 48))
    if (zip64End != null && agrees(zip64End)) {
      diskNumber = ZipFile.getU32(zip64End, 16)
      diskWithCentralDir = ZipFile.getU32(zip64End, 20)
      numEntriesOnDisk = ZipFile.getU64(zip64End, 24)
      numEntries = ZipFile.getU64(zip64End, 32)
      centralDirOffset = ZipFile.getU64(zip64End, 48)
    } else if (centralDirOffset == ZipEntry.ZIP64_MAGICVAL) {
      // 65,535 entries fit the end record; this offset needs ZIP64
      throw new ZipException("invalid ZIP64 end of central directory")
    }

    if (numEntries != numEntriesOnDisk || diskNumber != 0
        || diskWithCentralDir != 0) {
      throw new ZipException("spanned archves not supported")
    }

    if (numEntries < 0 || numEntries > Int.MaxValue ||
        centralDirOffset < 0 || centralDirOffset > endOffset) {
      throw new ZipException("invalid END header")
    }

    // An archive without entries has no central directory to read.
    if (numEntries == 0) {
      if (centralDirSize != 0 && centralDirSize != ZipEntry.ZIP64_MAGICVAL)
        throw new ZipException("invalid END header (entries without count)")
      return
    }

    /*
     * Seek to the first CDE and read all entries.
     * However, when Z_SYNC_FLUSH is used the offset may not point directly
     * to the CDE so skip over until we find it.
     * At most it will be 6 bytes away (one or two bytes for empty block,
     * 4 bytes for empty block signature).
     */
    scanOffset = centralDirOffset
    stopOffset = scanOffset + 6

    done = false
    while (!done) {
      mRaf.seek(scanOffset)
      if (ZipEntry.readIntLE(mRaf) == ZipFile.CENSIG) {
        done = true
      } else {
        scanOffset += 1
        if (scanOffset > stopOffset) {
          throw new ZipException("Central Directory Entry not found")
        }
      }
    }

    // If CDE is found then go and read all the entries
    val rafs = new ZipFile.RAFStream(mRaf, scanOffset)
    val bin = new BufferedInputStream(rafs, 4096)

    try {
      val count = numEntries.toInt
      var i = 0
      while (i < count) {
        val newEntry = ZipEntry.fromInputStream(ler, bin, charset)
        mEntries.put(newEntry.getName(), newEntry)
        i += 1
      }
    } finally {
      bin.close()
      rafs.close()
    }
  }
}

object ZipFile extends ZipConstants {
  final val OPEN_READ = 1
  final val OPEN_DELETE = 4

  // ZIP64 end of central directory record and its locator, APPNOTE 4.3.14-15
  private final val ZIP64_ENDSIG = 0x06064b50L // "PK\6\6"
  private final val ZIP64_ENDHDR = 56 // without the extensible data sector
  private final val ZIP64_LOCSIG = 0x07064b50L // "PK\6\7"
  private final val ZIP64_LOCHDR = 20

  /* The ZIP64 end of central directory record of the archive whose end
   * record starts at `endOffset`, or null if there is no valid one. The
   * locator before the end record leads to it; bytes which only look like a
   * locator, at the end of the last central directory entry, are not one if
   * they do not lead to a ZIP64 end record.
   */
  private def readZip64End(
      raf: RandomAccessFile,
      endOffset: Long
  ): Array[Byte] = {
    val locatorOffset = endOffset - ZIP64_LOCHDR
    if (locatorOffset < 0) return null
    val locator = new Array[Byte](ZIP64_LOCHDR)
    raf.seek(locatorOffset)
    raf.readFully(locator)
    val zip64EndOffset = getU64(locator, 8)
    if (getU32(locator, 0) != ZIP64_LOCSIG || getU32(locator, 4) != 0 ||
        getU32(locator, 16) > 1 ||
        zip64EndOffset < 0 || zip64EndOffset > locatorOffset - ZIP64_ENDHDR)
      return null
    val zip64End = new Array[Byte](ZIP64_ENDHDR)
    raf.seek(zip64EndOffset)
    raf.readFully(zip64End)
    // Its size ends it where the locator starts
    if (getU32(zip64End, 0) == ZIP64_ENDSIG &&
        getU64(zip64End, 4) == locatorOffset - zip64EndOffset - 12) zip64End
    else null
  }

  private[zip] def getU16(b: Array[Byte], off: Int): Int =
    (b(off) & 0xff) | ((b(off + 1) & 0xff) << 8)

  private[zip] def getU32(b: Array[Byte], off: Int): Long =
    (getU16(b, off) | (getU16(b, off + 2) << 16)).toLong & 0xffffffffL

  // Values above Long.MaxValue are returned as negative numbers.
  private[zip] def getU64(b: Array[Byte], off: Int): Long =
    getU32(b, off) | (getU32(b, off + 4) << 32)

  private class RAFStream(
      private var mSharedRaf: RandomAccessFile,
      private[zip] var mOffset: Long
  ) extends InputStream {
    private[zip] var mLength = mSharedRaf.length()

    override def available(): Int = {
      if (mLength > mOffset) {
        if (mLength - mOffset < Int.MaxValue) {
          (mLength - mOffset).toInt
        } else {
          Int.MaxValue
        }
      } else {
        0
      }
    }

    override def read(): Int = {
      val singleByteBuf = new Array[Byte](1)
      if (read(singleByteBuf, 0, 1) == 1) {
        singleByteBuf(0) & 0xff
      } else {
        -1
      }
    }

    override def read(b: Array[Byte], off: Int, _len: Int): Int =
      mSharedRaf.synchronized {
        var len = _len
        mSharedRaf.seek(mOffset)
        if (len > mLength - mOffset) {
          len = (mLength - mOffset).toInt
        }
        val count = mSharedRaf.read(b, off, len)
        if (count > 0) {
          mOffset += count
          count
        } else {
          -1
        }
      }
  }

  private class ZipInflaterInputStream(
      is: InputStream,
      inf: Inflater,
      bsize: Int,
      private var entry: ZipEntry
  ) extends InflaterInputStream(is, inf, bsize) {
    private var bytesRead: Long = 0L

    override def read(buffer: Array[Byte], off: Int, nbytes: Int): Int = {
      val i = super.read(buffer, off, nbytes)
      if (i != -1) {
        bytesRead += i
      }
      i
    }

    override def available(): Int = {
      if (super.available() == 0) {
        0
      } else {
        Math.min(Math.max(entry.getSize() - bytesRead, 0L), Int.MaxValue).toInt
      }
    }
  }

}
