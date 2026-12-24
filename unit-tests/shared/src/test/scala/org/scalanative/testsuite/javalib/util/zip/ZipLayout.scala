package org.scalanative.testsuite.javalib.util.zip

import java.io.{ByteArrayInputStream, ByteArrayOutputStream}
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.{ByteBuffer, ByteOrder}
import java.util.zip.ZipEntry.STORED
import java.util.zip._

import org.junit.Assert.assertNotNull

// Builds archives byte by byte, following the layouts of PKWARE's APPNOTE.TXT
object ZipLayout {
  final val Max16 = 0xffff
  final val Max32 = 0xffffffffL
  final val Zip64LocatorSig = 0x07064b50L

  class LEWriter {
    private val out = new ByteArrayOutputStream()

    private def le(width: Int, vs: Seq[Long]): LEWriter = {
      for (v <- vs; i <- 0 until width) out.write((v >>> (8 * i)).toInt)
      this
    }
    def u16(vs: Int*): LEWriter = le(2, vs.map(_.toLong))
    def u32(vs: Long*): LEWriter = le(4, vs)
    def u64(vs: Long*): LEWriter = le(8, vs)
    def bytes(b: Array[Byte]): LEWriter = { out.write(b, 0, b.length); this }

    def position: Long = out.size().toLong
    def toByteArray(): Array[Byte] = out.toByteArray()
  }

  def u32At(bytes: Array[Byte], i: Int): Long =
    ByteBuffer.wrap(bytes, i, 4).order(ByteOrder.LITTLE_ENDIAN).getInt() & Max32

  def ascii(s: String): Array[Byte] = s.getBytes(StandardCharsets.US_ASCII)

  def crcOf(data: Array[Byte]): Long = {
    val crc = new CRC32()
    crc.update(data, 0, data.length)
    crc.getValue()
  }

  def deflate(data: Array[Byte]): Array[Byte] = {
    val out = new ByteArrayOutputStream()
    val deflater = new Deflater(Deflater.DEFAULT_COMPRESSION, true)
    val dos = new DeflaterOutputStream(out, deflater)
    dos.write(data)
    dos.close()
    deflater.end()
    out.toByteArray()
  }

  def extraField(tag: Int)(body: LEWriter => Unit): Array[Byte] = {
    val data = new LEWriter
    body(data)
    val bytes = data.toByteArray()
    new LEWriter().u16(tag, bytes.length).bytes(bytes).toByteArray()
  }

  // ZIP64 extended information extra field (APPNOTE 4.5.3)
  def zip64Extra(values: Long*): Array[Byte] =
    extraField(0x0001)(_.u64(values: _*))

  // The fields shared by the local and the central directory file headers
  case class Header(
      name: String,
      version: Int = 10,
      flags: Int = 0,
      method: Int = STORED,
      crc: Long = 0L,
      compressedSize: Long = 0L,
      size: Long = 0L,
      extra: Array[Byte] = Array.emptyByteArray
  )

  def header(name: String, data: Array[Byte], method: Int = STORED): Header =
    Header(
      name,
      version = if (method == STORED) 10 else 20,
      method = method,
      crc = crcOf(data),
      compressedSize = (if (method == STORED) data else deflate(data)).length,
      size = data.length
    )

  // Both sizes 0xFFFFFFFF, the real ones being in `extra`
  def maxed(h: Header, extra: Array[Byte]): Header =
    h.copy(version = 45, compressedSize = Max32, size = Max32, extra = extra)

  private def headerFields(w: LEWriter, h: Header): LEWriter =
    w.u16(h.version, h.flags, h.method, 0, 0x21) // time, date: 1980-01-01
      .u32(h.crc, h.compressedSize, h.size)
      .u16(ascii(h.name).length, h.extra.length)

  // Local file header (APPNOTE 4.3.7)
  def localHeader(w: LEWriter, h: Header): LEWriter =
    headerFields(w.u32(0x04034b50L), h).bytes(ascii(h.name)).bytes(h.extra)

  // Central directory file header (APPNOTE 4.3.12)
  def centralHeader(w: LEWriter, h: Header, localOffset: Long): LEWriter =
    headerFields(w.u32(0x02014b50L).u16(h.version), h)
      .u16(0, 0, 0) // comment length, disk, internal attributes
      .u32(0, localOffset) // external attributes
      .bytes(ascii(h.name))
      .bytes(h.extra)

  // End of central directory record (APPNOTE 4.3.16)
  def endRecord(
      entries: Int,
      cdSize: Long,
      cdOffset: Long,
      comment: String = ""
  ): Array[Byte] = {
    val c = ascii(comment)
    val w = new LEWriter().u32(0x06054b50L).u16(0, 0, entries, entries)
    w.u32(cdSize, cdOffset).u16(c.length).bytes(c).toByteArray()
  }

  // ZIP64 end of central directory record (APPNOTE 4.3.14)
  def zip64EndRecord(
      size: Long,
      onDisk: Long,
      total: Long,
      cdSize: Long = 0L,
      cdOffset: Long = 0L,
      version: Int = 0
  ): Array[Byte] = {
    val w = new LEWriter().u32(0x06064b50L).u64(size).u16(version, version)
    w.u32(0, 0).u64(onDisk, total, cdSize, cdOffset).toByteArray()
  }

  // A local header and its body, without a central directory
  def localEntry(h: Header, body: Array[Byte]): Array[Byte] =
    localHeader(new LEWriter, h).bytes(body).toByteArray()

  class ArchiveBuilder {
    private val w = new LEWriter
    private val cen = new LEWriter
    private var entries = 0

    // Returns the offset of the local header
    def local(h: Header, body: Array[Byte]): Long = {
      val at = w.position
      localHeader(w, h).bytes(body)
      at
    }

    def central(h: Header, localOffset: Long): Unit = {
      centralHeader(cen, h, localOffset)
      entries += 1
    }

    def add(h: Header, body: Array[Byte]): Unit = central(h, local(h, body))

    /* With `zip64` the entry count is in a ZIP64 end record and its locator
     * (APPNOTE 4.3.15); `maxedEnd` maxes the end record's size and offset.
     */
    def finish(
        comment: String = "",
        zip64: Boolean = false,
        maxedEnd: Boolean = false
    ): Array[Byte] = {
      val cdOffset = w.position
      val cd = cen.toByteArray()
      w.bytes(cd)
      if (zip64) {
        val at = w.position
        w.bytes(zip64EndRecord(44L, entries, entries, cd.length, cdOffset, 45))
        w.u32(Zip64LocatorSig, 0).u64(at).u32(1)
      }
      val (size, offset) =
        if (maxedEnd) (Max32, Max32) else (cd.length.toLong, cdOffset)
      val count = if (zip64) Max16 else entries
      w.bytes(endRecord(count, size, offset, comment)).toByteArray()
    }
  }

  def withZipFile[T](bytes: Array[Byte])(body: ZipFile => T): T = {
    val path = Files.createTempFile("scala-native-testsuite_zip-layout", ".zip")
    try {
      Files.write(path, bytes)
      val zip = new ZipFile(path.toFile())
      try body(zip)
      finally zip.close()
    } finally Files.deleteIfExists(path)
  }

  def withZipStream[T](bytes: Array[Byte])(body: ZipInputStream => T): T = {
    val zis = new ZipInputStream(new ByteArrayInputStream(bytes))
    try body(zis)
    finally zis.close()
  }

  def readEntry(zip: ZipFile, name: String): Array[Byte] = {
    val entry = zip.getEntry(name)
    assertNotNull(s"entry $name", entry)
    val in = zip.getInputStream(entry)
    try in.readAllBytes()
    finally in.close()
  }
}
