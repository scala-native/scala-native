package org.scalanative.testsuite.javalib.nio.file

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file._
import java.nio.file.attribute._
import java.util.zip.ZipFile

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

import ZipTestArchive._

/* R4: attributes of the entries of a zip file system. */
class ZipFileSystemAttributesTest {

  private val content = "hello attributes"
  private val stamped = 1234567890L

  private val entries = Seq(
    file("a/b/c.txt", content),
    file("stored.txt", content, method = Stored),
    dir("dir/"),
    file("stamped.txt", "ts").copy(
      centralExtra = extendedTimestamp(stamped),
      localExtra = extendedTimestamp(stamped)
    )
  )

  @Test def basicAttributesOfFile(): Unit = withArchive(entries) { archive =>
    val expectedTime = {
      val zf = new ZipFile(archive.toFile())
      try zf.getEntry("a/b/c.txt").getTime()
      finally zf.close()
    }
    val fs = open(archive)
    try {
      val p = fs.getPath("/a/b/c.txt")
      val attrs = Files.readAttributes(p, classOf[BasicFileAttributes])
      assertEquals(content.length.toLong, attrs.size())
      assertTrue(attrs.isRegularFile())
      assertFalse(attrs.isDirectory())
      assertFalse(attrs.isSymbolicLink())
      assertFalse(attrs.isOther())
      assertNull(attrs.fileKey())
      // MS-DOS time of the entry, in the default time zone
      assertEquals(expectedTime, attrs.lastModifiedTime().toMillis())
      assertEquals(attrs.lastModifiedTime(), attrs.lastAccessTime())
      assertEquals(attrs.lastModifiedTime(), attrs.creationTime())

      assertEquals(content.length.toLong, Files.size(p))
      assertEquals(attrs.lastModifiedTime(), Files.getLastModifiedTime(p))
      assertTrue(Files.isRegularFile(p))
      assertFalse(Files.isDirectory(p))
      assertFalse(Files.isSymbolicLink(p))
    } finally fs.close()
  }

  @Test def extendedTimestampWins(): Unit = withZipFs(entries) { fs =>
    val p = fs.getPath("/stamped.txt")
    assertEquals(stamped * 1000, Files.getLastModifiedTime(p).toMillis())
    assertEquals(
      stamped * 1000,
      Files
        .readAttributes(p, classOf[BasicFileAttributes])
        .lastModifiedTime()
        .toMillis()
    )
  }

  @Test def attributesOfDirectories(): Unit = withZipFs(entries) { fs =>
    Seq("/", "/a", "/a/b", "/dir", "").foreach { d =>
      val attrs =
        Files.readAttributes(fs.getPath(d), classOf[BasicFileAttributes])
      assertTrue(d, attrs.isDirectory())
      assertFalse(d, attrs.isRegularFile())
      assertFalse(d, attrs.isSymbolicLink())
      assertFalse(d, attrs.isOther())
      assertEquals(d, 0L, attrs.size())
      assertNotNull(d, attrs.lastModifiedTime())
      assertNull(d, attrs.fileKey())
      assertEquals(d, 0L, Files.size(fs.getPath(d)))
    }
  }

  @Test def basicAttributesByName(): Unit = withZipFs(entries) { fs =>
    val p = fs.getPath("/a/b/c.txt")
    Seq("*", "basic:*").foreach { spec =>
      val map = Files.readAttributes(p, spec)
      Seq(
        "size",
        "creationTime",
        "lastAccessTime",
        "lastModifiedTime",
        "isDirectory",
        "isRegularFile",
        "isSymbolicLink",
        "isOther",
        "fileKey"
      ).foreach(key => assertTrue(spec + " " + key, map.containsKey(key)))
      assertEquals(content.length.toLong, map.get("size"))
      assertEquals(java.lang.Boolean.TRUE, map.get("isRegularFile"))
      assertEquals(java.lang.Boolean.FALSE, map.get("isDirectory"))
      assertEquals(Files.getLastModifiedTime(p), map.get("lastModifiedTime"))
      assertNull(map.get("fileKey"))
    }

    val two = Files.readAttributes(p, "size,isDirectory")
    assertEquals(2, two.size())
    assertEquals(content.length.toLong, two.get("size"))
    assertEquals(java.lang.Boolean.FALSE, two.get("isDirectory"))

    assertEquals(content.length.toLong, Files.getAttribute(p, "size"))
    assertEquals(
      java.lang.Boolean.FALSE,
      Files.getAttribute(p, "basic:isDirectory")
    )
    // JDK 21 ignores names it does not know
    assertEquals(0, Files.readAttributes(p, "basic:foo").size())
    assertNull(Files.getAttribute(p, "foo"))
  }

  @Test def zipAttributes(): Unit = withZipFs(entries) { fs =>
    val data = content.getBytes(UTF_8)
    val deflated = Files.readAttributes(fs.getPath("/a/b/c.txt"), "zip:*")
    assertEquals(crc32(data), deflated.get("crc"))
    assertEquals(8, deflated.get("method"))
    assertEquals(deflate(data).length.toLong, deflated.get("compressedSize"))
    assertEquals(data.length.toLong, deflated.get("size"))
    assertEquals(java.lang.Boolean.TRUE, deflated.get("isRegularFile"))
    assertTrue(deflated.containsKey("lastModifiedTime"))

    val stored = Files.readAttributes(fs.getPath("/stored.txt"), "zip:*")
    assertEquals(0, stored.get("method"))
    assertEquals(data.length.toLong, stored.get("compressedSize"))
    assertEquals(crc32(data), stored.get("crc"))

    val some = Files.readAttributes(fs.getPath("/stored.txt"), "zip:crc,method")
    assertEquals(2, some.size())
    assertEquals(0, some.get("method"))
    assertEquals(
      crc32(data),
      Files.getAttribute(fs.getPath("/stored.txt"), "zip:crc")
    )
  }

  @Test def unknownViewsThrow(): Unit = withZipFs(entries) { fs =>
    val p = fs.getPath("/a/b/c.txt")
    assertThrows(
      classOf[UnsupportedOperationException],
      Files.readAttributes(p, "posix:*")
    )
    assertThrows(
      classOf[UnsupportedOperationException],
      Files.readAttributes(p, "nosuchview:size")
    )
    assertThrows(
      classOf[UnsupportedOperationException],
      Files.readAttributes(p, classOf[PosixFileAttributes])
    )
    assertThrows(
      classOf[UnsupportedOperationException],
      Files.readAttributes(p, classOf[DosFileAttributes])
    )
    assertNull(Files.getFileAttributeView(p, classOf[PosixFileAttributeView]))
    assertNull(Files.getFileAttributeView(p, classOf[DosFileAttributeView]))
  }

  @Test def basicFileAttributeView(): Unit = withZipFs(entries) { fs =>
    val view = Files.getFileAttributeView(
      fs.getPath("/a/b/c.txt"),
      classOf[BasicFileAttributeView]
    )
    assertNotNull(view)
    assertEquals("basic", view.name())
    assertEquals(content.length.toLong, view.readAttributes().size())

    // A view of a missing entry fails only when it is used
    val missing = Files.getFileAttributeView(
      fs.getPath("/nope"),
      classOf[BasicFileAttributeView]
    )
    assertNotNull(missing)
    assertThrows(classOf[NoSuchFileException], missing.readAttributes())
  }

  @Test def missingEntriesThrow(): Unit = withZipFs(entries) { fs =>
    val p = fs.getPath("/nope")
    assertThrows(
      classOf[NoSuchFileException],
      Files.readAttributes(p, classOf[BasicFileAttributes])
    )
    assertThrows(classOf[NoSuchFileException], Files.readAttributes(p, "*"))
    assertThrows(classOf[NoSuchFileException], Files.size(p))
    assertThrows(classOf[NoSuchFileException], Files.getLastModifiedTime(p))
    assertThrows(classOf[NoSuchFileException], Files.getAttribute(p, "size"))
    assertFalse(Files.isRegularFile(p))
    assertFalse(Files.isDirectory(p))
    assertFalse(Files.isSymbolicLink(p))
  }
}
