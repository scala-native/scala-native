package java.util.zip

// Ported from Apache Harmony. Extensive changes for Scala Native.

import java.io.{
  EOFException, InputStream, RandomAccessFile, UnsupportedEncodingException
}
import java.nio.charset.Charset

import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.posix.time._
import scala.scalanative.posix.timeOps.tmOps
import scala.scalanative.unsafe._
import scala.scalanative.windows.crt.{time => winTime}

class ZipEntry private (
    private[zip] val name: String, // immutable for safety
    private[zip] var comment: String,
    private[zip] var compressedSize: Long,
    private[zip] var crc: Long,
    private[zip] var size: Long,
    private[zip] var compressionMethod: Int,
    private[zip] var time: Int,
    private[zip] var modDate: Int,
    private[zip] var extra: Array[Byte],
    private[zip] var mLocalHeaderRelOffset: Long
) extends ZipConstants
    with Cloneable {

  def this(name: String) =
    this(name, null, -1L, -1L, -1L, -1, -1, -1, null, -1L)

  def this(e: ZipEntry) =
    this(
      e.name,
      e.comment,
      e.compressedSize,
      e.crc,
      e.size,
      e.compressionMethod,
      e.time,
      e.modDate,
      e.extra,
      e.mLocalHeaderRelOffset
    )

  if (name == null) {
    throw new NullPointerException()
  }

  if (name.length() > 0xffff) {
    throw new IllegalArgumentException()
  }

  def getComment(): String =
    comment

  def getCompressedSize(): Long =
    compressedSize

  def getCrc(): Long =
    crc

  def getExtra(): Array[Byte] =
    extra

  def getMethod(): Int =
    compressionMethod

  def getName(): String =
    name

  def getSize(): Long =
    size

  def getTime(): Long = {
    if ((time == -1) || (modDate == -1)) -1L
    else {
      val tm = stackalloc[tm]()

      tm.tm_year = ((modDate >> 9) & 0x7f) + 80
      tm.tm_mon = ((modDate >> 5) & 0xf) - 1
      tm.tm_mday = modDate & 0x1f

      tm.tm_hour = (time >> 11) & 0x1f
      tm.tm_min = (time >> 5) & 0x3f
      tm.tm_sec = (time & 0x1f) << 1

      tm.tm_isdst = -1

      val unixEpochSeconds =
        if (isWindows) winTime.mktime64(tm.asInstanceOf[Ptr[winTime.tm]])
        else mktime(tm).toLong

      if (unixEpochSeconds < 0) -1L // Per JVM doc, -1 means "Unspecified"
      else unixEpochSeconds * 1000L
    }
  }

  def isDirectory(): Boolean =
    name.charAt(name.length - 1) == '/'

  def setComment(string: String): Unit = {
    /* This length is a count of Java UTF-16 characters. It is
     * accurate for Strings which contain characters < 128 but may
     * not be for greater values.
     *
     * Depending on the charset given to ZipOutputStream, its conversion
     * to bytes may generate more than lengthLimit bytes, resulting in
     * truncation that is not obvious or tested here.
     */
    val lengthLimit = 0xffff
    comment =
      if (string == null || string.length() <= lengthLimit) string
      else string.substring(0, lengthLimit)
  }

  def setCompressedSize(value: Long): Unit =
    compressedSize = value

  def setCrc(value: Long): Unit = {
    if (value >= 0 && value <= 0xffffffffL) {
      crc = value
    } else {
      throw new IllegalArgumentException()
    }
  }

  def setExtra(data: Array[Byte]): Unit = {
    if (data == null || data.length <= 0xffff) {
      extra = data
    } else {
      throw new IllegalArgumentException()
    }
  }

  def setMethod(value: Int): Unit =
    if (value != ZipEntry.STORED && value != ZipEntry.DEFLATED) {
      throw new IllegalArgumentException()
    } else {
      compressionMethod = value
    }

  def setSize(value: Long): Unit =
    if (value >= 0 && value <= 0xffffffffL) {
      size = value
    } else {
      throw new IllegalArgumentException()
    }

  def setTime(value: Long): Unit = {
    /* Convert Java time in milliseconds since the Unix epoch to
     * MS-DOS date & time, in local time, with 2 second resolution.
     *   https://learn.microsoft.com/en-us/windows/win32/api/oleauto/
     *       nf-oleauto-dosdatetimetovarianttime
     */
    val seconds = Math.floorDiv(value, 1000L)
    val tm = stackalloc[tm]()

    val failed =
      if (isWindows) {
        val timer = stackalloc[Long]()
        !timer = seconds
        winTime.localtime64_s(tm.asInstanceOf[Ptr[winTime.tm]], timer) != 0
      } else {
        val timer = stackalloc[time_t]()
        !timer = seconds.toSize
        localtime_r(timer, tm) == null
      }

    val msDosYears = tm.tm_year - 80

    if (failed || msDosYears < 0) {
      modDate = 0x21 // 01-01-1980 00:00 MS-DOS epoch
      time = 0
    } else {
      modDate = (msDosYears << 9) | ((tm.tm_mon + 1) << 5) | tm.tm_mday
      time = (tm.tm_hour << 11) | (tm.tm_min << 5) | (tm.tm_sec >> 1)
    }
  }

  override def toString(): String =
    name

  override def clone(): Object =
    new ZipEntry(this)

  override def hashCode(): Int =
    name.hashCode()

}

object ZipEntry extends ZipConstants {
  final val DEFLATED = 8
  final val STORED = 0

  // Value of a 4-byte field whose real value is in the ZIP64 extra field.
  private[zip] final val ZIP64_MAGICVAL = 0xffffffffL
  private[zip] final val ZIP64_EXTID = 0x0001

  /* The ZIP64 extended information extra field (APPNOTE 4.5.3) of `extra`,
   * null if it has none.
   */
  private[zip] def zip64Extra(extra: Array[Byte]): Zip64ExtraReader = {
    var off = 0
    while (extra != null && off + 4 <= extra.length) {
      val dataLen = ZipFile.getU16(extra, off + 2)
      if (ZipFile.getU16(extra, off) == ZIP64_EXTID)
        return new Zip64ExtraReader(
          extra,
          off + 4,
          Math.min(off + 4 + dataLen, extra.length)
        )
      off += 4 + dataLen
    }
    null
  }

  /* Reads the 8-byte values of a ZIP64 extra field, which starts at `pos`
   * and ends at `end` of `extra`, one by one.
   */
  private[zip] final class Zip64ExtraReader(
      extra: Array[Byte],
      private var pos: Int,
      end: Int
  ) {
    def next(): Long = {
      if (pos + 8 > end) {
        throw new ZipException("invalid zip64 extra data field size")
      }
      val value = ZipFile.getU64(extra, pos)
      if (value < 0) {
        throw new ZipException("invalid zip64 extra data field value")
      }
      pos += 8
      value
    }
  }

  private[zip] def myReadFully(in: InputStream, b: Array[Byte]): Array[Byte] = {
    var len = b.length
    var off = 0

    while (len > 0) {
      val count = in.read(b, off, len)
      if (count <= 0)
        throw new EOFException()

      off += count
      len -= count
    }

    b
  }

  private[zip] def readIntLE(raf: RandomAccessFile): Long = {
    val b0 = raf.read()
    val b1 = raf.read()
    val b2 = raf.read()
    val b3 = raf.read()

    if (b3 < 0) {
      throw new EOFException()
    } else {
      b0 | (b1 << 8) | (b2 << 16) | (b3 << 24) // ATTENTION: DOES SIGN EXTENSION: IS THIS WANTED?
    }
  }

  private[zip] def fromInputStream(
      ler: LittleEndianReader,
      in: InputStream,
      defaultCharset: Charset
  ): ZipEntry = {
    val hdrBuf = myReadFully(in, ler.hdrBuf)

    val sig =
      ((hdrBuf(0) & 0xff) | ((hdrBuf(1) & 0xff) << 8) |
        ((hdrBuf(2) & 0xff) << 16) | ((hdrBuf(3) & 0xff) << 24)).toLong &
        0xffffffffL
    if (sig != CENSIG) {
      throw new ZipException("Central Directory Entry not found")
    }

    val gpBitFlag = ZipFile.getU16(hdrBuf, CENFLG).toShort
    val compressionMethod = ZipFile.getU16(hdrBuf, CENHOW)
    val time = ZipFile.getU16(hdrBuf, CENTIM)
    val modDate = ZipFile.getU16(hdrBuf, CENTIM + 2)
    val crc = ZipFile.getU32(hdrBuf, CENCRC)
    var compressedSize = ZipFile.getU32(hdrBuf, CENSIZ)
    var size = ZipFile.getU32(hdrBuf, CENLEN)

    val nameLen = ZipFile.getU16(hdrBuf, CENNAM)
    val extraLen = ZipFile.getU16(hdrBuf, CENEXT)
    val commentLen = ZipFile.getU16(hdrBuf, CENCOM)

    var mLocalHeaderRelOffset = ZipFile.getU32(hdrBuf, CENOFF)

    val nameBytes = myReadFully(in, new Array[Byte](nameLen))

    val extra =
      if (extraLen <= 0) null
      else myReadFully(in, new Array[Byte](extraLen))

    val commentBytes =
      if (commentLen <= 0) null
      else myReadFully(in, new Array[Byte](commentLen))

    /* Fields too small for their value are set to 0xFFFFFFFF (0xFFFF for
     * the disk number, which is not needed here) and the real values are in
     * the ZIP64 extended information extra field. Only the maxed fields are
     * present there, in this fixed order (APPNOTE 4.5.3).
     */
    if (size == ZIP64_MAGICVAL || compressedSize == ZIP64_MAGICVAL ||
        mLocalHeaderRelOffset == ZIP64_MAGICVAL) {
      val reader = zip64Extra(extra)
      if (reader != null) {
        if (size == ZIP64_MAGICVAL) size = reader.next()
        if (compressedSize == ZIP64_MAGICVAL) compressedSize = reader.next()
        if (mLocalHeaderRelOffset == ZIP64_MAGICVAL)
          mLocalHeaderRelOffset = reader.next()
      }
    }

    try {
      val name =
        ZipByteConversions.bytesToString(nameBytes, gpBitFlag, defaultCharset)

      val comment =
        ZipByteConversions.bytesToString(
          commentBytes,
          gpBitFlag,
          defaultCharset
        )

      new ZipEntry(
        name,
        comment,
        compressedSize,
        crc,
        size,
        compressionMethod,
        time,
        modDate,
        extra,
        mLocalHeaderRelOffset
      )
    } catch {
      case uee: UnsupportedEncodingException =>
        throw new InternalError(uee.getMessage())
    }
  }

  private[zip] class LittleEndianReader extends ZipConstants {
    private val b: Array[Byte] = new Array[Byte](4)
    val hdrBuf = new Array[Byte](CENHDR)

    def readShortLE(in: InputStream): Int =
      if (in.read(b, 0, 2) == 2) {
        (b(0) & 0xff) | ((b(1) & 0xff) << 8)
      } else {
        throw new EOFException()
      }

    def readIntLE(in: InputStream): Int =
      if (in.read(b, 0, 4) == 4) {
        ((((b(0) & 0xff) | ((b(1) & 0xff) << 8) | ((b(2) & 0xff) << 16) |
          ((b(3) & 0xff) << 24))).toLong & 0xffffffffL).toInt
      } else {
        throw new EOFException()
      }
  }
}
