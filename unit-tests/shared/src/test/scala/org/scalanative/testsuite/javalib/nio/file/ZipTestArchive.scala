package org.scalanative.testsuite.javalib.nio.file

import java.io.{ByteArrayOutputStream, IOException, RandomAccessFile}
import java.net.URI
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file._
import java.nio.file.attribute.BasicFileAttributes
import java.util.zip.{CRC32, Deflater}
import java.util.{ArrayList, Collections, List => JList}

/* Writes zip archives field by field, following the record layouts of the
 * PKWARE .ZIP File Format Specification (APPNOTE.TXT, section 4.3). The tests
 * of the zip file system use it to get archives with exactly the features
 * under test (prefixes, ZIP64 records, data descriptors, odd names), the same
 * on the JVM and on Scala Native.
 */
object ZipTestArchive {
  final val Stored = 0
  final val Deflated = 8

  final val Utf8Flag = 0x800
  final val DescriptorFlag = 0x8

  // 2024-01-02 12:34:56 in MS-DOS format
  final val DefaultDosDate = ((2024 - 1980) << 9) | (1 << 5) | 2
  final val DefaultDosTime = (12 << 11) | (34 << 5) | (56 / 2)

  case class Entry(
      name: String,
      data: Array[Byte] = Array.emptyByteArray,
      method: Int = Deflated,
      flags: Int = 0,
      dosTime: Int = DefaultDosTime,
      dosDate: Int = DefaultDosDate,
      centralExtra: Array[Byte] = Array.emptyByteArray,
      localExtra: Array[Byte] = Array.emptyByteArray,
      // Sizes and CRC only after the data (general purpose flag bit 3)
      dataDescriptor: Boolean = false,
      descriptorSignature: Boolean = true,
      // Sizes and offset in the ZIP64 extended information extra field
      zip64: Boolean = false,
      // Name bytes as stored, instead of the UTF-8 encoding of `name`
      rawName: Array[Byte] = null,
      // Data bytes as stored, instead of `data` compressed with `method`
      rawData: Array[Byte] = null,
      // Uncompressed size and CRC to record, instead of the ones of `data`
      recordedSize: Long = -1L,
      recordedCrc: Long = -1L,
      comment: Array[Byte] = Array.emptyByteArray
  ) {
    def nameBytes: Array[Byte] =
      if (rawName != null) rawName else name.getBytes(UTF_8)
    def storedData: Array[Byte] =
      if (rawData != null) rawData
      else if (method == Deflated) deflate(data)
      else data
    def size: Long = if (recordedSize >= 0) recordedSize else data.length
    def crc: Long = if (recordedCrc >= 0) recordedCrc else crc32(data)
  }

  def file(name: String, content: String, method: Int = Deflated): Entry =
    Entry(name, content.getBytes(UTF_8), method = method)

  def dir(name: String): Entry =
    Entry(if (name.endsWith("/")) name else name + "/", method = Stored)

  def crc32(data: Array[Byte]): Long = {
    val crc = new CRC32()
    crc.update(data, 0, data.length)
    crc.getValue()
  }

  def deflate(data: Array[Byte]): Array[Byte] = {
    val deflater = new Deflater(Deflater.DEFAULT_COMPRESSION, true)
    try {
      deflater.setInput(data)
      deflater.finish()
      val out = new ByteArrayOutputStream()
      val buf = new Array[Byte](8192)
      while (!deflater.finished()) {
        val n = deflater.deflate(buf)
        out.write(buf, 0, n)
      }
      out.toByteArray()
    } finally deflater.end()
  }

  /* The extended timestamp extra field 0x5455 (Info-ZIP): flags, then the
   * present times in seconds since the epoch.
   */
  def extendedTimestamp(
      mtime: Long,
      atime: Long = -1L,
      ctime: Long = -1L
  ): Array[Byte] = {
    val out = new ByteArrayOutputStream()
    val times = Seq(mtime, atime, ctime)
    var flags = 0
    times.zipWithIndex.foreach {
      case (t, i) => if (t >= 0) flags |= 1 << i
    }
    le16(out, 0x5455)
    le16(out, 1 + 4 * times.count(_ >= 0))
    out.write(flags)
    times.foreach(t => if (t >= 0) le32(out, t))
    out.toByteArray()
  }

  def le16(out: ByteArrayOutputStream, v: Int): Unit = {
    out.write(v & 0xff)
    out.write((v >>> 8) & 0xff)
  }

  def le32(out: ByteArrayOutputStream, v: Long): Unit = {
    le16(out, (v & 0xffff).toInt)
    le16(out, ((v >>> 16) & 0xffff).toInt)
  }

  def le64(out: ByteArrayOutputStream, v: Long): Unit = {
    le32(out, v & 0xffffffffL)
    le32(out, v >>> 32)
  }

  /** The bytes of an archive.
   *
   *  @param recordedBase
   *    added to every offset recorded in the archive: the position at which the
   *    returned bytes are placed in the file if offsets are relative to the
   *    start of the file, 0 if they are relative to the start of the archive.
   */
  def bytes(
      entries: Seq[Entry],
      comment: Array[Byte] = Array.emptyByteArray,
      zip64Records: Boolean = false,
      recordedBase: Long = 0L,
      // The extensible data sector of the ZIP64 end record
      zip64ExtensibleData: Array[Byte] = Array.emptyByteArray
  ): Array[Byte] = {
    val out = new ByteArrayOutputStream()
    val offsets = new Array[Long](entries.size)
    val compressed = entries.map(_.storedData)
    entries.zipWithIndex.foreach {
      case (e, i) =>
        val data = compressed(i)
        offsets(i) = recordedBase + out.size()
        val name = e.nameBytes
        val flags = e.flags | (if (e.dataDescriptor) DescriptorFlag else 0)
        val localZip64 =
          if (e.zip64) {
            val x = new ByteArrayOutputStream()
            le16(x, 0x0001)
            le16(x, 16)
            le64(x, if (e.dataDescriptor) 0L else e.size)
            le64(x, if (e.dataDescriptor) 0L else data.length.toLong)
            x.toByteArray()
          } else Array.emptyByteArray
        le32(out, 0x04034b50L)
        le16(out, if (e.zip64) 45 else 20)
        le16(out, flags)
        le16(out, e.method)
        le16(out, e.dosTime)
        le16(out, e.dosDate)
        if (e.dataDescriptor) {
          le32(out, 0)
          le32(out, if (e.zip64) 0xffffffffL else 0)
          le32(out, if (e.zip64) 0xffffffffL else 0)
        } else {
          le32(out, e.crc)
          le32(out, if (e.zip64) 0xffffffffL else data.length.toLong)
          le32(out, if (e.zip64) 0xffffffffL else e.size)
        }
        le16(out, name.length)
        le16(out, localZip64.length + e.localExtra.length)
        out.write(name)
        out.write(localZip64)
        out.write(e.localExtra)
        out.write(data)
        if (e.dataDescriptor) {
          if (e.descriptorSignature) le32(out, 0x08074b50L)
          le32(out, e.crc)
          if (e.zip64) {
            le64(out, data.length.toLong)
            le64(out, e.size)
          } else {
            le32(out, data.length.toLong)
            le32(out, e.size)
          }
        }
    }

    val cdStart = recordedBase + out.size()
    entries.zipWithIndex.foreach {
      case (e, i) =>
        val data = compressed(i)
        val name = e.nameBytes
        val flags = e.flags | (if (e.dataDescriptor) DescriptorFlag else 0)
        val centralZip64 =
          if (e.zip64) {
            val x = new ByteArrayOutputStream()
            le16(x, 0x0001)
            le16(x, 24)
            le64(x, e.size)
            le64(x, data.length.toLong)
            le64(x, offsets(i))
            x.toByteArray()
          } else Array.emptyByteArray
        val offset32 = if (e.zip64) 0xffffffffL else offsets(i)
        if (offset32 > 0xffffffffL)
          throw new IllegalArgumentException("offset needs ZIP64: " + e.name)
        le32(out, 0x02014b50L)
        le16(out, (3 << 8) | (if (e.zip64) 45 else 20)) // made by: Unix
        le16(out, if (e.zip64) 45 else 20)
        le16(out, flags)
        le16(out, e.method)
        le16(out, e.dosTime)
        le16(out, e.dosDate)
        le32(out, e.crc)
        le32(out, if (e.zip64) 0xffffffffL else data.length.toLong)
        le32(out, if (e.zip64) 0xffffffffL else e.size)
        le16(out, name.length)
        le16(out, centralZip64.length + e.centralExtra.length)
        le16(out, e.comment.length)
        le16(out, 0) // disk number start
        le16(out, 0) // internal attributes
        le32(
          out,
          if (name.nonEmpty && name.last == '/') 0x41ed0010L else 0x81a40000L
        )
        le32(out, offset32)
        out.write(name)
        out.write(centralZip64)
        out.write(e.centralExtra)
        out.write(e.comment)
    }
    val cdSize = recordedBase + out.size() - cdStart
    val count = entries.size.toLong
    val needsZip64 = zip64Records || count > 0xffff ||
      cdStart > 0xffffffffL || cdSize > 0xffffffffL

    if (needsZip64) {
      val zip64EocdOffset = recordedBase + out.size()
      le32(out, 0x06064b50L)
      // size of the remaining record
      le64(out, 44L + zip64ExtensibleData.length)
      le16(out, 45)
      le16(out, 45)
      le32(out, 0) // this disk
      le32(out, 0) // disk with the central directory
      le64(out, count)
      le64(out, count)
      le64(out, cdSize)
      le64(out, cdStart)
      out.write(zip64ExtensibleData)
      le32(out, 0x07064b50L) // locator
      le32(out, 0)
      le64(out, zip64EocdOffset)
      le32(out, 1)
    }
    le32(out, 0x06054b50L)
    le16(out, 0)
    le16(out, 0)
    le16(out, if (needsZip64) 0xffff else count.toInt)
    le16(out, if (needsZip64) 0xffff else count.toInt)
    le32(out, if (needsZip64) 0xffffffffL else cdSize)
    le32(out, if (needsZip64) 0xffffffffL else cdStart)
    le16(out, comment.length)
    out.write(comment)
    out.toByteArray()
  }

  // Helpers shared by the tests ----------------------------------------------

  /* The archive the JDK probes of the task use: an entry in a directory
   * which exists only implicitly, an explicit directory entry and a file.
   */
  def standardEntries: Seq[Entry] = Seq(
    file("a/b/c.txt", "hello"),
    dir("dir/"),
    file("top.txt", "top", method = Stored)
  )

  def write(path: Path, entries: Seq[Entry]): Path =
    Files.write(path, bytes(entries))

  def withTempDir[T](body: Path => T): T = {
    val dir = Files.createTempDirectory("zipfs-test")
    try body(dir)
    finally deleteRecursively(dir)
  }

  def withArchive[T](entries: Seq[Entry])(body: Path => T): T =
    withTempDir { dir => body(write(dir.resolve("test.zip"), entries)) }

  def withZipFs[T](entries: Seq[Entry])(body: FileSystem => T): T =
    withArchive(entries) { archive =>
      val fs = open(archive)
      try body(fs)
      finally fs.close()
    }

  def open(archive: Path): FileSystem =
    FileSystems.newFileSystem(archive, null: ClassLoader)

  def jarUri(archive: Path): URI = URI.create("jar:" + archive.toUri())

  def readString(path: Path): String =
    new String(Files.readAllBytes(path), UTF_8)

  def sorted(paths: java.util.stream.Stream[Path]): JList[String] =
    try {
      val list = new ArrayList[String]()
      paths.forEach(p => list.add(p.toString))
      Collections.sort(list)
      list
    } finally paths.close()

  def list(dir: Path): JList[String] = sorted(Files.list(dir))

  def walk(dir: Path): JList[String] = sorted(Files.walk(dir))

  def javaList(elems: String*): JList[String] = {
    val list = new ArrayList[String]()
    elems.foreach(list.add(_))
    list
  }

  def deleteRecursively(path: Path): Unit = {
    if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return
    Files.walkFileTree(
      path,
      new SimpleFileVisitor[Path] {
        override def visitFile(
            file: Path,
            attrs: BasicFileAttributes
        ): FileVisitResult = {
          file.toFile().setWritable(true)
          Files.delete(file)
          FileVisitResult.CONTINUE
        }
        override def postVisitDirectory(
            dir: Path,
            exc: IOException
        ): FileVisitResult = {
          Files.delete(dir)
          FileVisitResult.CONTINUE
        }
      }
    )
  }

  /* Writes `archive` at position `at` of a new file, leaving a hole before
   * it: a cheap way to get offsets above 4 GiB on file systems with sparse
   * files.
   */
  def writeAt(path: Path, at: Long, archive: Array[Byte]): Path = {
    val raf = new RandomAccessFile(path.toFile(), "rw")
    try {
      raf.seek(at)
      raf.write(archive)
    } finally raf.close()
    path
  }
}
