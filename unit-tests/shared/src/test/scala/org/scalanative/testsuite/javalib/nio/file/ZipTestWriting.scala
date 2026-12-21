package org.scalanative.testsuite.javalib.nio.file

import java.io.{ByteArrayInputStream, RandomAccessFile}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file._
import java.util.zip.{ZipEntry, ZipFile, ZipInputStream}
import java.util.{ArrayList, HashMap, List => JList}

import ZipTestArchive._

/* Helpers of the tests of writing archives. */
object ZipTestWriting {

  def env(pairs: (String, Any)*): java.util.Map[String, Any] = {
    val m = new HashMap[String, Any]()
    pairs.foreach { case (k, v) => m.put(k, v) }
    m
  }

  /** A new archive `name` in `dir`, created by the zip file system. */
  def create(archive: Path, more: (String, Any)*): FileSystem = {
    val m = env("create" -> "true")
    more.foreach { case (k, v) => m.put(k, v) }
    FileSystems.newFileSystem(jarUri(archive), m)
  }

  def withNewArchive[T](body: (Path, FileSystem) => T): T =
    withTempDir { dir =>
      val archive = dir.resolve("new.zip")
      val fs = create(archive)
      try body(archive, fs)
      finally fs.close()
    }

  /** Opens `archive`, runs `body`, closes the file system. */
  def update[T](archive: Path)(body: FileSystem => T): T = {
    val fs = open(archive)
    try body(fs)
    finally fs.close()
  }

  def writeString(path: Path, s: String): Path =
    Files.write(path, s.getBytes(UTF_8))

  /** Entry names and their content, as `java.util.zip.ZipFile` reads them. The
   *  ZipFile of javalib does not open archives without entries: those are read
   *  with ZipInputStream there.
   */
  def zipFileContents(archive: Path): JList[String] =
    if (!org.scalanative.testsuite.utils.Platform.executingInJVM &&
        Files.size(archive) == 22L)
      zipInputStreamContents(archive)
    else zipFileContentsOf(archive)

  private def zipFileContentsOf(archive: Path): JList[String] = {
    val zf = new ZipFile(archive.toFile())
    try {
      val list = new ArrayList[String]()
      val entries = zf.entries()
      while (entries.hasMoreElements()) {
        val e = entries.nextElement()
        val in = zf.getInputStream(e)
        val data =
          try new String(in.readAllBytes(), UTF_8)
          finally in.close()
        list.add(e.getName() + "=" + data)
      }
      java.util.Collections.sort(list)
      list
    } finally zf.close()
  }

  /** Entry names and their content, as `ZipInputStream` reads them. */
  def zipInputStreamContents(archive: Path): JList[String] = {
    val in = new ZipInputStream(Files.newInputStream(archive))
    try {
      val list = new ArrayList[String]()
      var e = in.getNextEntry()
      while (e != null) {
        list.add(e.getName() + "=" + new String(in.readAllBytes(), UTF_8))
        e = in.getNextEntry()
      }
      java.util.Collections.sort(list)
      list
    } finally in.close()
  }

  def zipFileMethod(archive: Path, name: String): Int = {
    val zf = new ZipFile(archive.toFile())
    try zf.getEntry(name).getMethod()
    finally zf.close()
  }

  /* An entry as it is stored: the fields of its central directory header
   * and its compressed data. Reads archives without ZIP64 records whose
   * offsets count from the start of the file.
   */
  case class RawEntry(
      name: List[Byte],
      flags: Int,
      method: Int,
      dosTime: Long,
      crc: Long,
      compressedSize: Long,
      size: Long,
      externalAttributes: Long,
      extra: List[Byte],
      comment: List[Byte],
      data: List[Byte]
  )

  def rawEntries(archive: Path): Map[String, RawEntry] = {
    val b = Files.readAllBytes(archive)
    def u16(at: Int) = (b(at) & 0xff) | ((b(at + 1) & 0xff) << 8)
    def u32(at: Int) = (u16(at).toLong | (u16(at + 2).toLong << 16))
    var end = b.length - 22
    while (end >= 0 && u32(end) != 0x06054b50L) end -= 1
    if (end < 0) throw new AssertionError("no end record")
    val count = u16(end + 10)
    var at = u32(end + 16).toInt
    (0 until count).map { _ =>
      assert(u32(at) == 0x02014b50L, "central header")
      val nameLen = u16(at + 28)
      val extraLen = u16(at + 30)
      val commentLen = u16(at + 32)
      val name = b.slice(at + 46, at + 46 + nameLen)
      val local = u32(at + 42).toInt
      assert(u32(local) == 0x04034b50L, "local header")
      val dataStart = local + 30 + u16(local + 26) + u16(local + 28)
      val csize = u32(at + 20)
      val e = RawEntry(
        name.toList,
        u16(at + 8),
        u16(at + 10),
        u32(at + 12),
        u32(at + 16),
        csize,
        u32(at + 24),
        u32(at + 38),
        b.slice(at + 46 + nameLen, at + 46 + nameLen + extraLen).toList,
        b.slice(
          at + 46 + nameLen + extraLen,
          at + 46 + nameLen + extraLen + commentLen
        ).toList,
        b.slice(dataStart, dataStart + csize.toInt).toList
      )
      at += 46 + nameLen + extraLen + commentLen
      new String(name, UTF_8) -> e
    }.toMap
  }

  def stream(s: String) = new ByteArrayInputStream(s.getBytes(UTF_8))
}
