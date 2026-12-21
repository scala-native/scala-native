package org.scalanative.testsuite.javalib.nio.file

import java.io.{ByteArrayOutputStream, FileOutputStream, InputStream}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file._
import java.util.zip.{ZipEntry, ZipFile, ZipOutputStream}

import org.junit.Assert._
import org.junit.Test

import ZipTestArchive._

/* R3, R5: archives written by java.util.zip.ZipOutputStream (deflated
 * entries with data descriptors) read the same through the zip file system
 * as through java.util.zip.ZipFile.
 */
class ZipFileSystemZipFileTest {

  private def readAll(in: InputStream): Array[Byte] = {
    val out = new ByteArrayOutputStream()
    val buf = new Array[Byte](8192)
    var n = in.read(buf)
    while (n >= 0) {
      out.write(buf, 0, n)
      n = in.read(buf)
    }
    out.toByteArray()
  }

  @Test def sameEntriesAsZipFile(): Unit = withTempDir { dir =>
    val archive = dir.resolve("written.jar")
    val out = new ZipOutputStream(new FileOutputStream(archive.toFile()))
    try {
      out.putNextEntry(new ZipEntry("META-INF/"))
      out.closeEntry()
      out.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"))
      out.write("Manifest-Version: 1.0\r\n\r\n".getBytes(UTF_8))
      out.closeEntry()
      (0 until 50).foreach { i =>
        out.putNextEntry(new ZipEntry(s"pkg/sub$i/Class$i.class"))
        out.write(Array.tabulate[Byte](i * 997)(j => (j * i).toByte))
        out.closeEntry()
      }
      val stored = new ZipEntry("stored.bin")
      val data = "stored bytes".getBytes(UTF_8)
      stored.setMethod(ZipEntry.STORED)
      stored.setSize(data.length)
      stored.setCompressedSize(data.length)
      stored.setCrc(crc32(data))
      out.putNextEntry(stored)
      out.write(data)
      out.closeEntry()
    } finally out.close()

    val zf = new ZipFile(archive.toFile())
    val fs = open(archive)
    try {
      var files = 0
      val names = zf.entries()
      while (names.hasMoreElements()) {
        val e = names.nextElement()
        val p = fs.getPath("/" + e.getName())
        assertTrue(e.getName(), Files.exists(p))
        assertEquals(e.getName(), e.isDirectory(), Files.isDirectory(p))
        if (!e.isDirectory()) {
          files += 1
          val in = zf.getInputStream(e)
          val expected =
            try readAll(in)
            finally in.close()
          assertArrayEquals(e.getName(), expected, Files.readAllBytes(p))
          assertEquals(e.getName(), e.getSize(), Files.size(p))
          assertEquals(
            e.getName(),
            e.getCrc(),
            Files.getAttribute(p, "zip:crc")
          )
        }
      }
      assertEquals(52, files)
      // Every regular file of the file system is an entry of the archive
      val walked =
        sorted(Files.walk(fs.getPath("/")).filter(p => Files.isRegularFile(p)))
      assertEquals(52, walked.size())
      walked.forEach(name =>
        assertNotNull(name, zf.getEntry(name.substring(1)))
      )
    } finally {
      fs.close()
      zf.close()
    }
  }
}
