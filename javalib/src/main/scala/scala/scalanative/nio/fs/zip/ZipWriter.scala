package scala.scalanative.nio.fs.zip

import java.io.{ByteArrayOutputStream, IOException, OutputStream}
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.zip.ZipException

/* Writes an archive (APPNOTE 4.3): the bytes before the old archive, a
 * local header and the data of every entry, the central directory and the
 * end records, with ZIP64 records and extra fields where values do not fit.
 * Data and names of entries are copied as they are.
 */
private[zip] final class ZipWriter(out: OutputStream, oldArchive: FileChannel) {
  import ZipFormat._
  import ZipWriter._

  private var position = 0L
  private val central = new ByteArrayOutputStream()
  private var count = 0L
  private val chunk = new Array[Byte](64 * 1024)

  private def emit(bytes: Array[Byte], off: Int, len: Int): Unit = {
    out.write(bytes, off, len)
    position += len
  }

  private def emit(bytes: ByteArrayOutputStream): Unit =
    emit(bytes.toByteArray(), 0, bytes.size())

  /** Copies `length` bytes of the old archive from its start. */
  def prefix(length: Long): Unit = copyArchive(0L, length)

  private def copyArchive(from: Long, length: Long): Unit = {
    var done = 0L
    while (done < length) {
      val n = Math.min(chunk.length.toLong, length - done).toInt
      val buf = ByteBuffer.wrap(chunk, 0, n)
      while (buf.hasRemaining()) {
        if (oldArchive.read(buf, from + done + buf.position()) < 0)
          throw new ZipException("unexpected end of archive")
      }
      emit(chunk, 0, n)
      done += n
    }
  }

  private def copyData(entry: ZipEntryRecord): Unit =
    if (entry.data == null)
      copyArchive(
        ZipDirectory.dataOffset(oldArchive, entry),
        entry.compressedSize
      )
    else {
      var done = 0L
      while (done < entry.compressedSize) {
        val want = Math.min(chunk.length.toLong, entry.compressedSize - done)
        val n = entry.data.read(chunk, 0, want.toInt, done)
        if (n <= 0) throw new ZipException("data of an entry is missing")
        emit(chunk, 0, n)
        done += n
      }
    }

  def entry(e: ZipEntryRecord): Unit = {
    val offset = position
    // The local header of an entry of the old archive has its own extra
    val oldLocalExtra =
      if (e.data != null) e.extra
      else {
        ZipDirectory.dataOffset(oldArchive, e)
        e.localExtra
      }
    val (localExtra, centralExtra) =
      if (e.explicitTimes == null) (oldLocalExtra, e.extra)
      else {
        val times = timeExtras(e.explicitTimes)
        (
          withoutExtra(oldLocalExtra, TimeIds) ++ times._1,
          withoutExtra(e.extra, TimeIds) ++ times._2
        )
      }
    /* Sizes and CRC go into the local header, no data descriptor; except
     * for encrypted entries, whose password check byte depends on flag
     * bit 3 (APPNOTE 6.1.6).
     */
    val bigSizes = e.size >= Max32 || e.compressedSize >= Max32
    val descriptor = (e.flags & FlagEncrypted) != 0 &&
      (e.flags & FlagDataDescriptor) != 0 && !bigSizes
    val flags = if (descriptor) e.flags else e.flags & ~FlagDataDescriptor

    val local = new ByteArrayOutputStream()
    putU32(local, LocalHeaderSignature)
    putU16(local, versionNeeded(e, bigSizes))
    putU16(local, flags)
    putU16(local, e.method)
    putU32(local, e.dosTime & 0xffffffffL)
    putU32(local, if (descriptor) 0L else e.crc)
    val localZip64 = new ByteArrayOutputStream()
    if (descriptor) {
      // APPNOTE 4.4.4: sizes and CRC after the data
      putU32(local, 0L)
      putU32(local, 0L)
    } else if (bigSizes) {
      // APPNOTE 4.5.3: both sizes in the local header's ZIP64 field
      putU32(local, Max32)
      putU32(local, Max32)
      putU16(localZip64, Zip64ExtraId)
      putU16(localZip64, 16)
      putU64(localZip64, e.size)
      putU64(localZip64, e.compressedSize)
    } else {
      putU32(local, e.compressedSize)
      putU32(local, e.size)
    }
    val localExtraAll =
      localZip64.toByteArray() ++ withoutExtra(localExtra, Zip64Ids)
    checkLength(e, e.rawName.length, localExtraAll.length)
    putU16(local, e.rawName.length)
    putU16(local, localExtraAll.length)
    local.write(e.rawName, 0, e.rawName.length)
    local.write(localExtraAll, 0, localExtraAll.length)
    emit(local)
    copyData(e)
    if (descriptor) {
      val d = new ByteArrayOutputStream()
      putU32(d, DataDescriptorSignature)
      putU32(d, e.crc)
      putU32(d, e.compressedSize)
      putU32(d, e.size)
      emit(d)
    }

    // The central header: ZIP64 values in the order of APPNOTE 4.5.3
    val zip64 = new ByteArrayOutputStream()
    if (e.size >= Max32) putU64(zip64, e.size)
    if (e.compressedSize >= Max32) putU64(zip64, e.compressedSize)
    if (offset >= Max32) putU64(zip64, offset)
    val centralZip64 =
      if (zip64.size() == 0) Array.emptyByteArray
      else {
        val block = new ByteArrayOutputStream()
        putU16(block, Zip64ExtraId)
        putU16(block, zip64.size())
        block.write(zip64.toByteArray(), 0, zip64.size())
        block.toByteArray()
      }
    val centralExtraAll =
      centralZip64 ++ withoutExtra(centralExtra, Zip64Ids)
    checkLength(e, e.rawName.length, centralExtraAll.length)
    putU32(central, CentralHeaderSignature)
    putU16(central, e.versionMadeBy)
    putU16(central, versionNeeded(e, zip64.size() > 0))
    putU16(central, flags)
    putU16(central, e.method)
    putU32(central, e.dosTime & 0xffffffffL)
    putU32(central, e.crc)
    putU32(central, Math.min(e.compressedSize, Max32))
    putU32(central, Math.min(e.size, Max32))
    putU16(central, e.rawName.length)
    putU16(central, centralExtraAll.length)
    putU16(central, e.comment.length)
    putU16(central, 0) // disk
    putU16(central, e.internalAttributes)
    putU32(central, e.externalAttributes)
    putU32(central, Math.min(offset, Max32))
    central.write(e.rawName, 0, e.rawName.length)
    central.write(centralExtraAll, 0, centralExtraAll.length)
    central.write(e.comment, 0, e.comment.length)
    count += 1
  }

  /** Writes the central directory and the end records. */
  def finish(comment: Array[Byte]): Unit = {
    val cdStart = position
    val cdSize = central.size().toLong
    emit(central)
    val end = new ByteArrayOutputStream()
    if (count >= Max16 || cdSize >= Max32 || cdStart >= Max32) {
      val zip64End = position
      putU32(end, Zip64EndSignature)
      putU64(end, Zip64EndSize - 12L)
      putU16(end, (3 << 8) | 45) // made by Unix, version 4.5
      putU16(end, 45)
      putU32(end, 0) // this disk
      putU32(end, 0) // disk of the central directory
      putU64(end, count)
      putU64(end, count)
      putU64(end, cdSize)
      putU64(end, cdStart)
      putU32(end, Zip64LocatorSignature)
      putU32(end, 0) // disk of the ZIP64 end record
      putU64(end, zip64End)
      putU32(end, 1) // number of disks
    }
    putU32(end, EndSignature)
    putU16(end, 0)
    putU16(end, 0)
    putU16(end, Math.min(count, Max16.toLong).toInt)
    putU16(end, Math.min(count, Max16.toLong).toInt)
    putU32(end, Math.min(cdSize, Max32))
    putU32(end, Math.min(cdStart, Max32))
    putU16(end, comment.length)
    end.write(comment, 0, comment.length)
    emit(end)
    out.flush()
  }
}

private[zip] object ZipWriter {
  import ZipFormat._

  private val TimeIds = Array(ExtendedTimestampId, NtfsExtraId)
  private val Zip64Ids = Array(Zip64ExtraId)

  /** An archive without entries. */
  def emptyArchive: Array[Byte] = {
    val end = new ByteArrayOutputStream()
    putU32(end, EndSignature)
    var i = 0
    while (i < 18) { end.write(0); i += 1 }
    end.toByteArray()
  }

  private def versionNeeded(e: ZipEntryRecord, zip64: Boolean): Int =
    if (zip64) Math.max(e.versionNeeded, 45) else e.versionNeeded

  private def checkLength(e: ZipEntryRecord, name: Int, extra: Int): Unit =
    if (name > Max16 || extra > Max16)
      throw new ZipException("name or extra field too long: " + e.name)

  private def fitsSeconds(millis: Long): Boolean =
    millis != ZipEntryRecord.NoTime && {
      val seconds = Math.floorDiv(millis, 1000L)
      seconds >= Int.MinValue && seconds <= Int.MaxValue
    }

  /* Extra fields of times set through the file system, for the local and
   * the central header: the extended timestamp field (seconds; the central
   * one has the modification time only) and, for access and creation times,
   * the NTFS field (100 ns units, in both headers).
   */
  private def timeExtras(times: Array[Long]): (Array[Byte], Array[Byte]) = {
    val local = new ByteArrayOutputStream()
    val central = new ByteArrayOutputStream()
    var present = 0
    var i = 0
    while (i < 3) {
      if (fitsSeconds(times(i))) present |= 1 << i
      i += 1
    }
    if (present != 0) {
      val count = Integer.bitCount(present)
      putU16(local, ExtendedTimestampId)
      putU16(local, 1 + 4 * count)
      local.write(present)
      i = 0
      while (i < 3) {
        if ((present & (1 << i)) != 0)
          putU32(local, Math.floorDiv(times(i), 1000L) & Max32)
        i += 1
      }
      putU16(central, ExtendedTimestampId)
      if ((present & 1) != 0) {
        putU16(central, 5)
        central.write(present)
        putU32(central, Math.floorDiv(times(0), 1000L) & Max32)
      } else {
        putU16(central, 1)
        central.write(present)
      }
    }
    if (times(1) != ZipEntryRecord.NoTime || times(
          2
        ) != ZipEntryRecord.NoTime) {
      val ntfs = new ByteArrayOutputStream()
      putU16(ntfs, NtfsExtraId)
      putU16(ntfs, 32)
      putU32(ntfs, 0) // reserved
      putU16(ntfs, 1) // attribute tag 1: the three times
      putU16(ntfs, 24)
      i = 0
      while (i < 3) {
        val t = times(i)
        putU64(
          ntfs,
          if (t == ZipEntryRecord.NoTime) 0L
          else t * 10000L + FileTimeEpoch
        )
        i += 1
      }
      val bytes = ntfs.toByteArray()
      local.write(bytes, 0, bytes.length)
      central.write(bytes, 0, bytes.length)
    }
    (local.toByteArray(), central.toByteArray())
  }
}
