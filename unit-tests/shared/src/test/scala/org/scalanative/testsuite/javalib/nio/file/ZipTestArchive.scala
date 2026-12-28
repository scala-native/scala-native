package org.scalanative.testsuite.javalib.nio.file

import java.io.{
  ByteArrayInputStream, ByteArrayOutputStream, IOException, RandomAccessFile
}
import java.net.URI
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file._
import java.util.zip.{CRC32, Deflater, ZipException, ZipFile, ZipInputStream}
import java.util.{ArrayList, Collections, HashMap, List => JList}

import org.junit.Assert.fail

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform.executingInJVM

/* Writes zip archives field by field, following the record layouts of the
 * PKWARE .ZIP File Format Specification (APPNOTE.TXT, section 4.3), so that
 * the tests get archives with exactly the features under test, the same on
 * the JVM and on Scala Native. Also holds the helpers shared by the tests.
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
      // Extra fields of both the local and the central header
      extra: Array[Byte] = Array.emptyByteArray,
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
      while (!deflater.finished()) out.write(buf, 0, deflater.deflate(buf))
      out.toByteArray()
    } finally deflater.end()
  }

  /** Little-endian output. */
  final class Out extends ByteArrayOutputStream {
    def u16(v: Int): Out = {
      this.write(v & 0xff); this.write((v >>> 8) & 0xff); this
    }
    def u32(v: Long): Out =
      u16((v & 0xffff).toInt).u16(((v >>> 16) & 0xffff).toInt)
    def u64(v: Long): Out = u32(v & 0xffffffffL).u32(v >>> 32)
    def raw(b: Array[Byte]): Out = { this.write(b, 0, b.length); this }
  }

  /* The extended timestamp extra field 0x5455 (Info-ZIP): flags, then the
   * present times in seconds since the epoch.
   */
  def extendedTimestamp(mtime: Long): Array[Byte] =
    new Out().u16(0x5455).u16(5).raw(Array[Byte](1)).u32(mtime).toByteArray()

  private def zip64Extra(values: Long*): Array[Byte] = {
    val out = new Out().u16(0x0001).u16(8 * values.size)
    values.foreach(out.u64(_))
    out.toByteArray()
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
    val out = new Out()
    val offsets = new Array[Long](entries.size)
    val compressed = entries.map(_.storedData)
    def version(e: Entry) = if (e.zip64) 45 else 20
    def flags(e: Entry) =
      e.flags | (if (e.dataDescriptor) DescriptorFlag else 0)
    def size32(e: Entry, v: Long) = if (e.zip64) 0xffffffffL else v

    entries.zipWithIndex.foreach {
      case (e, i) =>
        val data = compressed(i)
        offsets(i) = recordedBase + out.size()
        val local =
          if (!e.zip64) Array.emptyByteArray
          else if (e.dataDescriptor) zip64Extra(0L, 0L)
          else zip64Extra(e.size, data.length.toLong)
        out.u32(0x04034b50L).u16(version(e)).u16(flags(e)).u16(e.method)
        out.u16(DefaultDosTime).u16(DefaultDosDate)
        if (e.dataDescriptor) out.u32(0).u32(size32(e, 0)).u32(size32(e, 0))
        else out.u32(e.crc).u32(size32(e, data.length)).u32(size32(e, e.size))
        out.u16(e.nameBytes.length).u16(local.length + e.extra.length)
        out.raw(e.nameBytes).raw(local).raw(e.extra).raw(data)
        if (e.dataDescriptor) {
          if (e.descriptorSignature) out.u32(0x08074b50L)
          out.u32(e.crc)
          if (e.zip64) out.u64(data.length.toLong).u64(e.size)
          else out.u32(data.length.toLong).u32(e.size)
        }
    }

    val cdStart = recordedBase + out.size()
    entries.zipWithIndex.foreach {
      case (e, i) =>
        val data = compressed(i)
        val name = e.nameBytes
        val central =
          if (e.zip64) zip64Extra(e.size, data.length.toLong, offsets(i))
          else Array.emptyByteArray
        val offset32 = size32(e, offsets(i))
        if (offset32 > 0xffffffffL)
          throw new IllegalArgumentException("offset needs ZIP64: " + e.name)
        val isDir = name.nonEmpty && name.last == '/'
        // made by: Unix
        out.u32(0x02014b50L).u16((3 << 8) | version(e)).u16(version(e))
        out.u16(flags(e)).u16(e.method).u16(DefaultDosTime).u16(DefaultDosDate)
        out.u32(e.crc).u32(size32(e, data.length)).u32(size32(e, e.size))
        out.u16(name.length).u16(central.length + e.extra.length)
        out.u16(e.comment.length).u16(0).u16(0) // comment, disk, internal
        out.u32(if (isDir) 0x41ed0010L else 0x81a40000L).u32(offset32)
        out.raw(name).raw(central).raw(e.extra).raw(e.comment)
    }
    val cdSize = recordedBase + out.size() - cdStart
    val count = entries.size.toLong
    val needsZip64 = zip64Records || count > 0xffff ||
      cdStart > 0xffffffffL || cdSize > 0xffffffffL

    if (needsZip64) {
      val zip64EocdOffset = recordedBase + out.size()
      out.u32(0x06064b50L).u64(44L + zip64ExtensibleData.length)
      out.u16(45).u16(45).u32(0).u32(0) // versions, disks
      out.u64(count).u64(count).u64(cdSize).u64(cdStart)
      out.raw(zip64ExtensibleData)
      out.u32(0x07064b50L).u32(0).u64(zip64EocdOffset).u32(1) // locator
    }
    val count16 = if (needsZip64) 0xffff else count.toInt
    out.u32(0x06054b50L).u16(0).u16(0).u16(count16).u16(count16)
    out.u32(if (needsZip64) 0xffffffffL else cdSize)
    out.u32(if (needsZip64) 0xffffffffL else cdStart)
    out.u16(comment.length).raw(comment)
    out.toByteArray()
  }

  /* Writes `archive` at position `at` of a new file, leaving a hole before
   * it: a cheap way to get offsets above 4 GiB with sparse files.
   */
  def writeAt(path: Path, at: Long, archive: Array[Byte]): Path = {
    val raf = new RandomAccessFile(path.toFile(), "rw")
    try {
      raf.seek(at)
      raf.write(archive)
    } finally raf.close()
    path
  }

  // Archives and file systems ------------------------------------------------

  /* An entry in a directory which exists only implicitly, an explicit
   * directory entry and a file.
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

  def withArchiveBytes[T](archive: Array[Byte])(body: Path => T): T =
    withTempDir(dir => body(Files.write(dir.resolve("test.zip"), archive)))

  def withArchive[T](entries: Seq[Entry])(body: Path => T): T =
    withArchiveBytes(bytes(entries))(body)

  /** Opens `archive`, runs `body`, closes the file system. */
  def withFs[T](archive: Path)(body: FileSystem => T): T = {
    val fs = open(archive)
    try body(fs)
    finally fs.close()
  }

  def withZipFs[T](entries: Seq[Entry])(body: FileSystem => T): T =
    withArchive(entries)(withFs(_)(body))

  def open(archive: Path): FileSystem =
    FileSystems.newFileSystem(archive, null: ClassLoader)

  def jarUri(archive: Path): URI = URI.create("jar:" + archive.toUri())

  def env(pairs: (String, Any)*): java.util.Map[String, Any] = {
    val m = new HashMap[String, Any]()
    pairs.foreach { case (k, v) => m.put(k, v) }
    m
  }

  /** A new archive, created by the zip file system. */
  def create(archive: Path, more: (String, Any)*): FileSystem =
    FileSystems.newFileSystem(
      jarUri(archive),
      env(("create" -> "true") +: more: _*)
    )

  def withNewArchive[T](body: (Path, FileSystem) => T): T =
    withTempDir { dir =>
      val archive = dir.resolve("new.zip")
      val fs = create(archive)
      try body(archive, fs)
      finally fs.close()
    }

  // Contents ----------------------------------------------------------------

  def readString(path: Path): String =
    new String(Files.readAllBytes(path), UTF_8)

  def writeString(path: Path, s: String): Path =
    Files.write(path, s.getBytes(UTF_8))

  def stream(s: String) = new ByteArrayInputStream(s.getBytes(UTF_8))

  def javaList(elems: String*): JList[String] = {
    val list = new ArrayList[String]()
    elems.foreach(list.add(_))
    list
  }

  /** The words of `s`, separated by spaces. */
  def words(s: String): JList[String] = javaList(s.split(" ").toIndexedSeq: _*)

  private def sortedList(add: (String => Unit) => Unit): JList[String] = {
    val list = new ArrayList[String]()
    add(list.add(_))
    Collections.sort(list)
    list
  }

  def sorted(paths: java.util.stream.Stream[Path]): JList[String] =
    try sortedList(add => paths.forEach(p => add(p.toString)))
    finally paths.close()

  def list(dir: Path): JList[String] = sorted(Files.list(dir))

  def walk(dir: Path): JList[String] = sorted(Files.walk(dir))

  def sorted(paths: DirectoryStream[Path]): JList[String] =
    try sortedList(add => paths.forEach(p => add(p.toString)))
    finally paths.close()

  /** "name=content" of the entries, as `java.util.zip.ZipFile` reads them. */
  def zipFileContents(archive: Path): JList[String] = {
    val zf = new ZipFile(archive.toFile())
    try
      sortedList { add =>
        val entries = zf.entries()
        while (entries.hasMoreElements()) {
          val e = entries.nextElement()
          val in = zf.getInputStream(e)
          try add(e.getName() + "=" + new String(in.readAllBytes(), UTF_8))
          finally in.close()
        }
      }
    finally zf.close()
  }

  /** "name=content" of the entries, as `ZipInputStream` reads them. */
  def zipInputStreamContents(archive: Path): JList[String] = {
    val in = new ZipInputStream(Files.newInputStream(archive))
    try
      sortedList { add =>
        var e = in.getNextEntry()
        while (e != null) {
          add(e.getName() + "=" + new String(in.readAllBytes(), UTF_8))
          e = in.getNextEntry()
        }
      }
    finally in.close()
  }

  def zipFileMethod(archive: Path, name: String): Int = {
    val zf = new ZipFile(archive.toFile())
    try zf.getEntry(name).getMethod()
    finally zf.close()
  }

  /* An entry as it is stored: fields of its central directory header and
   * its compressed data. Reads archives without ZIP64 records whose offsets
   * count from the start of the file.
   */
  case class RawEntry(
      name: List[Byte],
      flags: Int,
      method: Int,
      dosTime: Long,
      crc: Long,
      size: Long,
      extra: List[Byte],
      comment: List[Byte],
      data: List[Byte]
  )

  def rawEntries(archive: Path): Map[String, RawEntry] = {
    val b = Files.readAllBytes(archive)
    def u16(at: Int) = (b(at) & 0xff) | ((b(at + 1) & 0xff) << 8)
    def u32(at: Int) = u16(at).toLong | (u16(at + 2).toLong << 16)
    def slice(at: Int, len: Int) = b.slice(at, at + len).toList
    var end = b.length - 22
    while (end >= 0 && u32(end) != 0x06054b50L) end -= 1
    var at = u32(end + 16).toInt
    (0 until u16(end + 10)).map { _ =>
      assert(u32(at) == 0x02014b50L, "central header")
      val (nameLen, extraLen) = (u16(at + 28), u16(at + 30))
      val local = u32(at + 42).toInt
      val dataStart = local + 30 + u16(local + 26) + u16(local + 28)
      val name = slice(at + 46, nameLen)
      val e = RawEntry(
        name,
        flags = u16(at + 8),
        method = u16(at + 10),
        dosTime = u32(at + 12),
        crc = u32(at + 16),
        size = u32(at + 24),
        extra = slice(at + 46 + nameLen, extraLen),
        comment = slice(at + 46 + nameLen + extraLen, u16(at + 32)),
        data = slice(dataStart, u32(at + 20).toInt)
      )
      at += 46 + nameLen + extraLen + u16(at + 32)
      new String(name.toArray, UTF_8) -> e
    }.toMap
  }

  def deleteRecursively(path: Path): Unit = {
    val paths = Files.walk(path)
    try
      paths.sorted(Collections.reverseOrder[Path]()).forEach { p =>
        p.toFile().setWritable(true)
        Files.delete(p)
      }
    finally paths.close()
  }

  // Expected exceptions -----------------------------------------------------

  private def throws(c: Class[_ <: Throwable], op: => Any) = assertThrows(c, op)
  def noSuchFile(op: => Any) = throws(classOf[NoSuchFileException], op)
  def alreadyExists(op: => Any) =
    throws(classOf[FileAlreadyExistsException], op)
  def unsupported(op: => Any) =
    throws(classOf[UnsupportedOperationException], op)
  def illegalArgument(op: => Any) =
    throws(classOf[IllegalArgumentException], op)
  def ioException(op: => Any) = throws(classOf[IOException], op)
  def zipException(op: => Any) = throws(classOf[ZipException], op)
  def providerNotFound(op: => Any) =
    throws(classOf[ProviderNotFoundException], op)
  def fsNotFound(op: => Any) = throws(classOf[FileSystemNotFoundException], op)
  def closedFs(op: => Any) = throws(classOf[ClosedFileSystemException], op)

  /** `op` throws one of `classes`: JDK 21 throws another one than we do. */
  def throwsOneOf(classes: Class[_ <: Throwable]*)(op: => Any): Unit =
    try {
      op
      fail("expected one of " + classes.mkString(", "))
    } catch { case e: Throwable if classes.exists(_.isInstance(e)) => () }

  /** `op` throws `cls`, or completes on the JVM: JDK 21 does not throw. */
  def throwsUnlessJdk(cls: Class[_ <: Throwable])(op: => Any): Unit =
    try {
      op
      if (!executingInJVM) fail("expected " + cls.getName())
    } catch { case e: Throwable if cls.isInstance(e) => () }
}
