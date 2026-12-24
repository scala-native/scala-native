package scala.scalanative.nio.fs.zip

import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.{
  CharacterCodingException, CodingErrorAction, StandardCharsets
}
import java.util.zip.ZipException

/* Record layouts of the .ZIP File Format Specification (PKWARE APPNOTE.TXT,
 * sections 4.3 to 4.5). All numbers are little endian and unsigned.
 */
private[zip] object ZipFormat {
  final val LocalHeaderSignature = 0x04034b50L
  final val CentralHeaderSignature = 0x02014b50L
  final val EndSignature = 0x06054b50L
  final val Zip64EndSignature = 0x06064b50L
  final val Zip64LocatorSignature = 0x07064b50L
  final val DigitalSignatureSignature = 0x05054b50L
  final val DataDescriptorSignature = 0x08074b50L

  final val LocalHeaderSize = 30
  final val CentralHeaderSize = 46
  final val EndSize = 22
  final val Zip64EndSize = 56
  final val Zip64LocatorSize = 20
  // How far before its locator a ZIP64 end record is looked for
  final val ScanChunk = 1 << 16
  final val MaxCommentLength = 0xffff

  final val Stored = 0
  final val Deflated = 8

  final val FlagEncrypted = 0x1
  final val FlagDataDescriptor = 0x8
  final val FlagUtf8 = 0x800

  final val Zip64ExtraId = 0x0001
  final val NtfsExtraId = 0x000a
  final val ExtendedTimestampId = 0x5455

  // 100 ns intervals from 1601-01-01 to 1970-01-01 (Windows FILETIME)
  final val FileTimeEpoch = 116444736000000000L

  final val Max16 = 0xffff
  final val Max32 = 0xffffffffL

  def u16(b: Array[Byte], at: Int): Int =
    (b(at) & 0xff) | ((b(at + 1) & 0xff) << 8)

  def u32(b: Array[Byte], at: Int): Long =
    (u16(b, at) | (u16(b, at + 2).toLong << 16)) & Max32

  def s32(b: Array[Byte], at: Int): Int =
    u16(b, at) | (u16(b, at + 2) << 16)

  def u64(b: Array[Byte], at: Int): Long =
    u32(b, at) | (u32(b, at + 4) << 32)

  /* Calls `f(id, offset, length)` for each well formed block of an extra
   * field; a truncated last block is ignored.
   */
  def foreachExtra(extra: Array[Byte])(f: (Int, Int, Int) => Unit): Unit = {
    var at = 0
    while (at + 4 <= extra.length) {
      val id = u16(extra, at)
      val len = u16(extra, at + 2)
      if (at + 4 + len > extra.length) return
      f(id, at + 4, len)
      at += 4 + len
    }
  }

  def decodeName(bytes: Array[Byte]): String =
    if (bytes.forall(_ >= 0)) new String(bytes, StandardCharsets.US_ASCII)
    else
      try
        StandardCharsets.UTF_8
          .newDecoder()
          .onMalformedInput(CodingErrorAction.REPORT)
          .onUnmappableCharacter(CodingErrorAction.REPORT)
          .decode(ByteBuffer.wrap(bytes))
          .toString
      catch {
        case _: CharacterCodingException =>
          throw new ZipException("invalid entry name: not valid UTF-8")
      }

  def putU16(out: java.io.ByteArrayOutputStream, v: Int): Unit = {
    out.write(v & 0xff)
    out.write((v >>> 8) & 0xff)
  }

  def putU32(out: java.io.ByteArrayOutputStream, v: Long): Unit = {
    putU16(out, (v & 0xffff).toInt)
    putU16(out, ((v >>> 16) & 0xffff).toInt)
  }

  def putU64(out: java.io.ByteArrayOutputStream, v: Long): Unit = {
    putU32(out, v & Max32)
    putU32(out, v >>> 32)
  }

  /** `extra` without the blocks with one of the `ids`. */
  def withoutExtra(extra: Array[Byte], ids: Array[Int]): Array[Byte] = {
    var found = false
    foreachExtra(extra)((id, _, _) => if (ids.contains(id)) found = true)
    if (!found) return extra
    val out = new java.io.ByteArrayOutputStream(extra.length)
    var end = 0
    foreachExtra(extra) { (id, at, len) =>
      if (!ids.contains(id)) out.write(extra, at - 4, len + 4)
      end = at + len
    }
    // A truncated last block stays as it is
    out.write(extra, end, extra.length - end)
    out.toByteArray()
  }

  def readFully(ch: FileChannel, position: Long, length: Int): Array[Byte] = {
    val bytes = new Array[Byte](length)
    val buf = ByteBuffer.wrap(bytes)
    while (buf.hasRemaining()) {
      val n = ch.read(buf, position + buf.position())
      if (n <= 0) throw new ZipException("unexpected end of archive")
    }
    bytes
  }
}

/** An entry as described by its central directory header. */
private[zip] final class ZipEntryRecord(
    val name: String,
    val rawName: Array[Byte],
    val versionMadeBy: Int,
    val versionNeeded: Int,
    val flags: Int,
    val method: Int,
    val dosTime: Long, // date in the upper 16 bits, time in the lower
    val crc: Long,
    val compressedSize: Long,
    val size: Long,
    val internalAttributes: Int,
    val externalAttributes: Long,
    val localHeaderOffset: Long, // position in the archive file
    val extra: Array[Byte],
    val comment: Array[Byte],
    // Times set through the file system (NoTime where not set), or null
    val explicitTimes: Array[Long] = null,
    // The compressed data, when it is not in the archive
    val data: SpillBuffer = null
) {
  def isDirectoryEntry: Boolean = name.endsWith("/")

  /** This entry with other metadata; the data stays the same. */
  def copy(
      name: String = name,
      rawName: Array[Byte] = rawName,
      versionMadeBy: Int = versionMadeBy,
      flags: Int = flags,
      dosTime: Long = dosTime,
      externalAttributes: Long = externalAttributes,
      explicitTimes: Array[Long] = explicitTimes
  ): ZipEntryRecord = {
    val e = new ZipEntryRecord(
      name,
      rawName,
      versionMadeBy,
      versionNeeded,
      flags,
      method,
      dosTime,
      crc,
      compressedSize,
      this.size,
      internalAttributes,
      externalAttributes,
      localHeaderOffset,
      extra,
      comment,
      explicitTimes,
      data
    )
    e.dataOffset = dataOffset
    e.localExtra = localExtra
    e
  }

  /* Times in milliseconds, NoTime if absent: the ones set through the file
   * system, else those of the extra field.
   */
  private lazy val times: Array[Long] =
    if (explicitTimes != null) explicitTimes
    else ZipEntryRecord.timesOf(extra)
  def mtime: Long = times(0)
  def atime: Long = times(1)
  def ctime: Long = times(2)

  def lastModifiedMillis: Long =
    if (mtime != ZipEntryRecord.NoTime) mtime
    else DosTime.toEpochMillis(dosTime)

  // Position of the data, read from the local header on first use
  private[zip] var dataOffset: Long = if (data != null) 0L else -1L
  // The extra field of the local header, read with the data position
  private[zip] var localExtra: Array[Byte] = null
}

private[zip] object ZipEntryRecord {
  import ZipFormat._

  final val NoTime = Long.MinValue

  /* The times of an extra field: those of the extended timestamp field
   * (Info-ZIP 0x5455, whose central header version usually holds only the
   * modification time), else those of the NTFS field (APPNOTE 4.5.5).
   */
  def timesOf(extra: Array[Byte]): Array[Long] = {
    val t = Array(NoTime, NoTime, NoTime)
    foreachExtra(extra) { (id, at, len) =>
      if (id == ExtendedTimestampId && len >= 1) {
        val present = extra(at)
        var pos = at + 1
        var i = 0
        while (i < 3) {
          if ((present & (1 << i)) != 0 && pos + 4 <= at + len) {
            t(i) = s32(extra, pos).toLong * 1000L
            pos += 4
          }
          i += 1
        }
      }
    }
    foreachExtra(extra) { (id, at, len) =>
      if (id == NtfsExtraId && len >= 4) {
        var pos = at + 4 // after the reserved bytes
        while (pos + 4 <= at + len) {
          val tag = u16(extra, pos)
          val size = u16(extra, pos + 2)
          if (tag == 1 && size >= 24 && pos + 4 + 24 <= at + len) {
            var i = 0
            while (i < 3) {
              val ticks = u64(extra, pos + 4 + 8 * i)
              if (t(i) == NoTime && ticks != 0)
                t(i) = Math.floorDiv(ticks - FileTimeEpoch, 10000L)
              i += 1
            }
          }
          pos += 4 + size
        }
      }
    }
    t
  }
}

/** What the central directory of an archive holds. */
private[zip] final class ZipDirectory(
    val entries: Array[ZipEntryRecord],
    val comment: Array[Byte],
    // Where the central directory starts in the file
    val directoryStart: Long
)

private[zip] object ZipDirectory {
  import ZipFormat._

  def read(ch: FileChannel): ZipDirectory = {
    val fileSize = ch.size()
    if (fileSize < EndSize)
      throw new ZipException("zip END header not found")
    val tailLength = Math.min(fileSize, (EndSize + MaxCommentLength).toLong)
    val tailStart = fileSize - tailLength
    val tail = readFully(ch, tailStart, tailLength.toInt)

    /* The end record is the last one whose comment reaches the end of the
     * file; when there is none (bytes appended after the comment), one whose
     * comment fits. A candidate whose central directory does not check out
     * may be part of a comment, the next one is tried.
     */
    val exact = new java.util.ArrayList[Integer]()
    val loose = new java.util.ArrayList[Integer]()
    var i = tail.length - EndSize
    while (i >= 0) {
      if (u32(tail, i) == EndSignature) {
        val end = i + EndSize + u16(tail, i + 20)
        if (end == tail.length) exact.add(i)
        else if (end < tail.length) loose.add(i)
      }
      i -= 1
    }
    exact.addAll(loose)
    if (exact.isEmpty()) throw new ZipException("zip END header not found")

    var firstError: ZipException = null
    // What each candidate with a locator right before it needs of a record
    val wanted = new java.util.HashMap[java.lang.Long, Zip64Wanted]()
    exact.forEach { at =>
      val w = Zip64Wanted(ch, tailStart + at.intValue(), tail, at.intValue())
      if (w != null) wanted.put(w.locatorPosition, w)
    }
    val search = new Zip64EndSearch(ch, fileSize, wanted)
    val it = exact.iterator()
    while (it.hasNext()) {
      val at = it.next().intValue()
      try
        return readFrom(ch, fileSize, tailStart + at, tail, at, wanted, search)
      catch {
        case e: ZipException => if (firstError == null) firstError = e
      }
    }
    throw firstError
  }

  /* Whether a ZIP64 end record starts at `pos`: its signature, and a size
   * which ends it where the locator starts (after any extensible data).
   */
  private def isZip64EndAt(
      ch: FileChannel,
      pos: Long,
      locatorPosition: Long
  ): Boolean = {
    val head = readFully(ch, pos, 12)
    u32(head, 0) == Zip64EndSignature &&
      u64(head, 4) == locatorPosition - pos - 12
  }

  /* What the end record at `endPosition` needs of a ZIP64 end record,
   * when a locator is right before it.
   */
  private final class Zip64Wanted(
      val locatorPosition: Long,
      // Its offset recorded in the locator, which may not count a prefix
      val recorded: Long,
      disk: Int,
      cdDisk: Int,
      countOnDisk: Long,
      count: Long,
      cdSize: Long,
      cdOffset: Long
  ) {
    // Fields of the end record which are not 0xFFFF... agree
    def agrees(r: Array[Byte], at: Int): Boolean =
      (disk == Max16 || disk == u32(r, at + 16)) &&
        (cdDisk == Max16 || cdDisk == u32(r, at + 20)) &&
        (countOnDisk == Max16 || countOnDisk == u64(r, at + 24)) &&
        (count == Max16 || count == u64(r, at + 32)) &&
        (cdSize == Max32 || cdSize == u64(r, at + 40)) &&
        (cdOffset == Max32 || cdOffset == u64(r, at + 48))
    /* How well a record at `pos` fits, 0 when it does not agree; then 1,
     * 2 when its directory ends where the locator says the record starts,
     * 3 when moreover it has entries and the first is right there. A
     * record in the extensible data of another, or in entry data, can only
     * claim an empty directory or one recorded elsewhere, unless crafted
     * whole.
     */
    def rank(ch: FileChannel, r: Array[Byte], at: Int, pos: Long): Int =
      if (!agrees(r, at)) 0
      else if (u64(r, at + 48) + u64(r, at + 40) != recorded) 1
      else {
        val size = u64(r, at + 40)
        val start = pos - size
        if (u64(r, at + 32) > 0 && size > 0 && start >= 0 &&
            u32(readFully(ch, start, 4), 0) == CentralHeaderSignature) 3
        else 2
      }

    // Its rank times 2, plus 1 when it lists entries
    def classOf(ch: FileChannel, r: Array[Byte], at: Int, pos: Long): Int =
      rank(ch, r, at, pos) * 2 + (if (u64(r, at + 32) != 0) 1 else 0)
  }

  private object Zip64Wanted {
    def apply(
        ch: FileChannel,
        endPosition: Long,
        tail: Array[Byte],
        at: Int
    ): Zip64Wanted = {
      val locatorPosition = endPosition - Zip64LocatorSize
      if (locatorPosition < 0) return null
      val locator = readFully(ch, locatorPosition, Zip64LocatorSize)
      if (u32(locator, 0) != Zip64LocatorSignature) return null
      new Zip64Wanted(
        locatorPosition,
        u64(locator, 8),
        u16(tail, at + 4),
        u16(tail, at + 6),
        u16(tail, at + 8).toLong,
        u16(tail, at + 10).toLong,
        u32(tail, at + 12),
        u32(tail, at + 16)
      )
    }
  }

  /* Finds ZIP64 end records by their signature and by where their size
   * ends them, reading the file backwards from its end. What was read is
   * kept for the next end record candidate, so the file is read once at
   * most, whatever the size of the extensible data of a record. Of the
   * records ending at a locator, at or after its recorded offset, only the
   * first which is exact and the first which agrees are kept: one record
   * may be in the extensible data of another.
   */
  private final class Zip64EndSearch(
      ch: FileChannel,
      fileSize: Long,
      wanted: java.util.Map[java.lang.Long, Zip64Wanted]
  ) {
    // The last record start, before a locator and an end record
    private var scannedFrom =
      fileSize - EndSize - Zip64LocatorSize - Zip64EndSize + 1
    /* By locator position, the first record of each class: its rank
     * times 2, plus 1 when it lists entries.
     */
    private val byClass = Array.fill(8)(
      new java.util.HashMap[java.lang.Long, java.lang.Long]()
    )
    private final val Best = 7

    /* The records found for the locator at `w`, by class, best first. The
     * search ends at a record of the best class, unless it is `exhaustive`:
     * that record's directory may still not read.
     */
    def find(w: Zip64Wanted, exhaustive: Boolean = false): Seq[(Long, Int)] = {
      val key = java.lang.Long.valueOf(w.locatorPosition)
      while (w.recorded >= 0 && scannedFrom > w.recorded &&
          (exhaustive || !byClass(Best).containsKey(key)))
        scanChunk()
      (Best to 2 by -1).collect {
        case c if byClass(c).containsKey(key) =>
          (byClass(c).get(key).longValue(), c)
      }
    }

    private def scanChunk(): Unit = {
      val hi = scannedFrom - 1
      val lo = Math.max(0L, hi - ScanChunk + 1)
      // A record at `hi` is read whole
      val bytes = readFully(ch, lo, (hi - lo + Zip64EndSize).toInt)
      var at = (hi - lo).toInt
      while (at >= 0) {
        if (u32(bytes, at) == Zip64EndSignature) {
          val size = u64(bytes, at + 4)
          val end = java.lang.Long.valueOf(lo + at + 12 + size)
          val w = if (size >= Zip64EndSize - 12) wanted.get(end) else null
          if (w != null && lo + at >= w.recorded) {
            val c = w.classOf(ch, bytes, at, lo + at)
            if (c >= 2) byClass(c).putIfAbsent(end, lo + at)
          }
        }
        at -= 1
      }
      scannedFrom = lo
    }
  }

  private def readFrom(
      ch: FileChannel,
      fileSize: Long,
      endPosition: Long,
      tail: Array[Byte],
      at: Int,
      wanted: java.util.Map[java.lang.Long, Zip64Wanted],
      search: Zip64EndSearch
  ): ZipDirectory = {
    val disk = u16(tail, at + 4)
    val cdDisk = u16(tail, at + 6)
    val count = u16(tail, at + 10).toLong
    val cdSize = u32(tail, at + 12)
    val cdOffset = u32(tail, at + 16)
    val comment =
      java.util.Arrays.copyOfRange(
        tail,
        at + EndSize,
        at + EndSize + u16(tail, at + 20)
      )

    // A ZIP64 end record, found through its locator right before
    val locatorPosition = endPosition - Zip64LocatorSize
    val needsZip64 = count == Max16 || cdSize == Max32 || cdOffset == Max32
    val w = wanted.get(locatorPosition)
    if (w != null) {
      val recorded = w.recorded
      // Recorded relative to the file, else to the archive after a prefix
      val direct =
        if (recorded >= 0 && recorded <= locatorPosition - Zip64EndSize &&
            isZip64EndAt(ch, recorded, locatorPosition))
          List(
            (
              recorded,
              w.classOf(ch, readFully(ch, recorded, Zip64EndSize), 0, recorded)
            )
          ).filter(_._2 >= 2)
        else Nil
      /* The records which agree, those listing entries first, then by how
       * well their directory fits, the one at the recorded offset first:
       * the first whose directory reads is the one. One in the extensible
       * data of another, or in entry data, can claim an empty directory.
       */
      def ordered(found: Seq[(Long, Int)]): Seq[Long] =
        found.sortBy { case (_, c) => (-(c & 1), -c) }.map(_._1).distinct
      var firstError: ZipException = null
      // The directory of the first of `positions` whose directory reads
      def firstReadable(positions: Seq[Long]): ZipDirectory = {
        val it = positions.iterator
        while (it.hasNext) {
          val pos = it.next()
          val r = readFully(ch, pos, Zip64EndSize)
          try {
            if (u32(r, 16) != 0 || u32(r, 20) != 0)
              throw new ZipException("spanned archives are not supported")
            // Values above Long.MaxValue are read as negative numbers
            if (u64(r, 32) < 0 || u64(r, 40) < 0 || u64(r, 48) < 0)
              throw new ZipException("invalid ZIP64 end of central directory")
            val read = readDirectory(
              ch,
              fileSize,
              pos,
              u64(r, 32),
              u64(r, 40),
              u64(r, 48),
              comment
            )
            // A record claiming entries in an empty directory is a lookalike
            if (u64(r, 32) != 0 && read.entries.isEmpty)
              throw new ZipException("invalid ZIP64 end of central directory")
            return read
          } catch {
            case e: ZipException => if (firstError == null) firstError = e
          }
        }
        null
      }
      val bestIsDirect = direct.exists(_._2 == 7)
      val candidates =
        ordered(direct ++ (if (bestIsDirect) Nil else search.find(w)))
      var read = firstReadable(candidates)
      // The search stopped at a record of the best class, which did not read
      if (read == null)
        read = firstReadable(
          ordered(search.find(w, exhaustive = true))
            .filterNot(candidates.contains)
        )
      if (read != null) return read
      // Bytes which only look like ZIP64 records, in a comment or data
      if (needsZip64)
        throw (if (firstError != null) firstError
               else new ZipException("invalid ZIP64 end of central directory"))
    } else if ((disk != 0 && disk != Max16) || (cdDisk != 0 && cdDisk != Max16))
      throw new ZipException("spanned archives are not supported")
    else if (needsZip64 && count != Max16)
      throw new ZipException("invalid END header (missing ZIP64 records)")
    readDirectory(ch, fileSize, endPosition, count, cdSize, cdOffset, comment)
  }

  // The directory which ends where the record at `recordAfterDirectory`
  // starts
  private def readDirectory(
      ch: FileChannel,
      fileSize: Long,
      recordAfterDirectory: Long,
      count: Long,
      cdSize: Long,
      cdOffset: Long,
      comment: Array[Byte]
  ): ZipDirectory = {
    /* The central directory ends where the record after it starts. Its
     * recorded offset may not count bytes before the archive (self
     * extracting archives): the difference shifts every recorded offset.
     */
    var cdStart = recordAfterDirectory - cdSize
    if (cdStart < 0 || cdSize < 0)
      throw new ZipException("invalid END header (bad central directory size)")
    var shift = cdStart - cdOffset
    def startsDirectory(pos: Long): Boolean =
      pos >= 0 && pos + 4 <= fileSize &&
        u32(readFully(ch, pos, 4), 0) == CentralHeaderSignature
    if (cdSize > 0 && !startsDirectory(cdStart)) {
      if (cdOffset + cdSize <= recordAfterDirectory && startsDirectory(
            cdOffset
          )) {
        cdStart = cdOffset
        shift = 0
      } else
        throw new ZipException(
          "invalid END header (bad central directory offset)"
        )
    }
    if (cdSize > Int.MaxValue - 8)
      throw new ZipException("central directory too large")

    val cd = readFully(ch, cdStart, cdSize.toInt)
    val entries = new java.util.ArrayList[ZipEntryRecord](
      Math.min(count, 1 << 20).toInt
    )
    var pos = 0
    while (pos < cd.length) {
      if (pos + 4 <= cd.length && u32(cd, pos) == DigitalSignatureSignature)
        pos = cd.length
      else {
        val entry = readCentralHeader(cd, pos, shift, cdStart)
        entries.add(entry)
        pos += CentralHeaderSize + entry.rawName.length + entry.extra.length +
          entry.comment.length
      }
    }
    new ZipDirectory(
      entries.toArray(new Array[ZipEntryRecord](entries.size())),
      comment,
      cdStart
    )
  }

  private def readCentralHeader(
      cd: Array[Byte],
      at: Int,
      shift: Long,
      cdStart: Long
  ): ZipEntryRecord = {
    if (at + CentralHeaderSize > cd.length ||
        u32(cd, at) != CentralHeaderSignature)
      throw new ZipException("invalid CEN header (bad signature)")
    val nameLength = u16(cd, at + 28)
    val extraLength = u16(cd, at + 30)
    val commentLength = u16(cd, at + 32)
    val next = at + CentralHeaderSize + nameLength + extraLength + commentLength
    if (next > cd.length)
      throw new ZipException("invalid CEN header (bad header size)")

    val flags = u16(cd, at + 8)
    var compressedSize = u32(cd, at + 20)
    var size = u32(cd, at + 24)
    val diskStart = u16(cd, at + 34)
    var offset = u32(cd, at + 42)

    val nameStart = at + CentralHeaderSize
    val rawName =
      java.util.Arrays.copyOfRange(cd, nameStart, nameStart + nameLength)
    val extraStart = nameStart + nameLength
    val extra =
      java.util.Arrays.copyOfRange(cd, extraStart, extraStart + extraLength)
    val comment =
      java.util.Arrays.copyOfRange(cd, extraStart + extraLength, next)

    // Values too large for their field are in the ZIP64 extra field
    if (size == Max32 || compressedSize == Max32 || offset == Max32 ||
        diskStart == Max16) {
      var found = false
      foreachExtra(extra) { (id, start, len) =>
        if (id == Zip64ExtraId && !found) {
          found = true
          var pos = start
          def next64(): Long = {
            if (pos + 8 > start + len)
              throw new ZipException("invalid ZIP64 extra field")
            val v = u64(extra, pos)
            pos += 8
            v
          }
          if (size == Max32) size = next64()
          if (compressedSize == Max32) compressedSize = next64()
          if (offset == Max32) offset = next64()
        }
      }
      if (!found && (size == Max32 || compressedSize == Max32 || offset == Max32))
        throw new ZipException("invalid CEN header (missing ZIP64 extra field)")
    }
    if (size < 0 || compressedSize < 0 || offset < 0)
      throw new ZipException("invalid CEN header (bad size or offset)")

    val localHeaderOffset = offset + shift
    if (localHeaderOffset < 0 || localHeaderOffset >= cdStart)
      throw new ZipException("invalid CEN header (bad local header offset)")

    new ZipEntryRecord(
      name = decodeName(rawName),
      rawName = rawName,
      versionMadeBy = u16(cd, at + 4),
      versionNeeded = u16(cd, at + 6),
      flags = flags,
      method = u16(cd, at + 10),
      dosTime = (u16(cd, at + 14).toLong << 16) | u16(cd, at + 12),
      crc = u32(cd, at + 16),
      compressedSize = compressedSize,
      size = size,
      internalAttributes = u16(cd, at + 36),
      externalAttributes = u32(cd, at + 38),
      localHeaderOffset = localHeaderOffset,
      extra = extra,
      comment = comment
    )
  }

  /* Where the data of an entry starts: after its local header, whose name
   * and extra field may differ in length from the central header's.
   */
  def dataOffset(ch: FileChannel, entry: ZipEntryRecord): Long = {
    if (entry.dataOffset < 0) {
      val header = readFully(ch, entry.localHeaderOffset, LocalHeaderSize)
      if (u32(header, 0) != LocalHeaderSignature)
        throw new ZipException("invalid LOC header (bad signature)")
      val start = entry.localHeaderOffset + LocalHeaderSize +
        u16(header, 26) + u16(header, 28)
      // Not by a sum, which a size near Long.MaxValue would wrap
      if (entry.compressedSize > ch.size() - start)
        throw new ZipException("invalid LOC header (data beyond the end)")
      entry.localExtra = readFully(
        ch,
        entry.localHeaderOffset + LocalHeaderSize + u16(header, 26),
        u16(header, 28)
      )
      entry.dataOffset = start
    }
    entry.dataOffset
  }
}
