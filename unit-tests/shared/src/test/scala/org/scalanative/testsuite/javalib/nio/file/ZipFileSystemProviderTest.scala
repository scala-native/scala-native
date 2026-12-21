package org.scalanative.testsuite.javalib.nio.file

import java.net.URI
import java.nio.file._
import java.nio.file.spi.FileSystemProvider
import java.util.HashMap
import java.util.zip.ZipException

import org.junit.Assert._
import org.junit.Assume.assumeFalse
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform.{executingInJVM, isWindows}

import ZipTestArchive._

/* R1: the provider of the "jar" scheme and the life cycle of its file
 * systems.
 */
class ZipFileSystemProviderTest {

  private def emptyEnv = new HashMap[String, Object]()

  private def jarProvider: FileSystemProvider = {
    val it = FileSystemProvider.installedProviders().iterator()
    while (it.hasNext()) {
      val p = it.next()
      if (p.getScheme().equalsIgnoreCase("jar")) return p
    }
    null
  }

  @Test def providerOfJarSchemeIsInstalled(): Unit = {
    val provider = jarProvider
    assertNotNull("no provider for the jar scheme", provider)
    assertEquals("jar", provider.getScheme())
  }

  @Test def newFileSystemOfPath(): Unit = withArchive(standardEntries) {
    archive =>
      val fs = open(archive)
      try {
        assertTrue(fs.isOpen())
        assertSame(jarProvider, fs.provider())
        assertEquals("hello", readString(fs.getPath("/a/b/c.txt")))
        assertEquals("top", readString(fs.getPath("top.txt")))
      } finally fs.close()
  }

  @Test def newFileSystemOfPathByProvider(): Unit =
    withArchive(standardEntries) { archive =>
      val fs = jarProvider.newFileSystem(archive, emptyEnv)
      try assertEquals("hello", readString(fs.getPath("/a/b/c.txt")))
      finally fs.close()
    }

  @Test def newFileSystemOfUri(): Unit = withArchive(standardEntries) {
    archive =>
      val uri = jarUri(archive)
      val fs = FileSystems.newFileSystem(uri, emptyEnv)
      try {
        assertSame(fs, FileSystems.getFileSystem(uri))
        assertSame(
          fs,
          FileSystems.getFileSystem(URI.create(uri.toString + "!/"))
        )
        assertSame(
          fs,
          FileSystems.getFileSystem(URI.create(uri.toString + "!/a"))
        )

        val path = Paths.get(URI.create(uri.toString + "!/a/b/c.txt"))
        assertSame(fs, path.getFileSystem())
        assertEquals("/a/b/c.txt", path.toString)
        assertEquals("hello", readString(path))
        assertSame(
          fs,
          jarProvider.getPath(URI.create(uri.toString + "!/x")).getFileSystem()
        )

        // The archive as found by its real path is the same file system
        val realUri = jarUri(archive.toRealPath())
        assertSame(fs, FileSystems.getFileSystem(realUri))
      } finally fs.close()
  }

  @Test def newFileSystemOfUriTwiceThrows(): Unit =
    withArchive(standardEntries) { archive =>
      val uri = jarUri(archive)
      val fs = FileSystems.newFileSystem(uri, emptyEnv)
      try {
        assertThrows(
          classOf[FileSystemAlreadyExistsException],
          FileSystems.newFileSystem(uri, emptyEnv)
        )
        // Opened by path: an independent file system
        val other = open(archive)
        try {
          assertNotSame(fs, other)
          assertSame(fs, FileSystems.getFileSystem(uri))
        } finally other.close()
        assertTrue(fs.isOpen())
        assertEquals("hello", readString(fs.getPath("/a/b/c.txt")))
      } finally fs.close()
    }

  @Test def fileSystemOpenedByPathIsNotRegistered(): Unit =
    withArchive(standardEntries) { archive =>
      val fs = open(archive)
      try
        assertThrows(
          classOf[FileSystemNotFoundException],
          FileSystems.getFileSystem(jarUri(archive))
        )
      finally fs.close()
    }

  @Test def getPathOfArchiveWhichIsNotOpenThrows(): Unit =
    withArchive(standardEntries) { archive =>
      assertThrows(
        classOf[FileSystemNotFoundException],
        Paths.get(URI.create(jarUri(archive).toString + "!/a"))
      )
    }

  @Test def getPathOfUriWithoutEntryThrows(): Unit =
    withArchive(standardEntries) { archive =>
      val uri = jarUri(archive)
      val fs = FileSystems.newFileSystem(uri, emptyEnv)
      try {
        assertThrows(classOf[IllegalArgumentException], Paths.get(uri))
        assertThrows(
          classOf[IllegalArgumentException],
          Paths.get(URI.create(uri.toString + "!"))
        )
      } finally fs.close()
    }

  @Test def missingArchiveThrows(): Unit = withTempDir { dir =>
    val missing = dir.resolve("missing.zip")
    assertThrows(classOf[NoSuchFileException], open(missing))
    assertThrows(
      classOf[NoSuchFileException],
      FileSystems.newFileSystem(jarUri(missing), emptyEnv)
    )
    assertThrows(
      classOf[NoSuchFileException],
      open(dir.resolve("missing.txt"))
    )
    assertFalse(Files.exists(missing))
  }

  @Test def fileWhichIsNotAnArchiveThrows(): Unit = withTempDir { dir =>
    val notZip = Files.write(dir.resolve("bad.jar"), "not a zip".getBytes())
    val empty = Files.createFile(dir.resolve("empty.zip"))
    assertThrows(classOf[ZipException], open(notZip))
    assertThrows(classOf[ZipException], open(empty))
    assertThrows(
      classOf[ZipException],
      FileSystems.newFileSystem(jarUri(notZip), emptyEnv)
    )
    // The failed attempt did not register a file system
    assertThrows(
      classOf[FileSystemNotFoundException],
      FileSystems.getFileSystem(jarUri(notZip))
    )
  }

  @Test def openArchiveMovedAway(): Unit = withTempDir { dir =>
    assumeFalse("an open file cannot be moved on Windows", isWindows)
    assumeFalse("JDK 21 creates the archive", executingInJVM)
    val archive = dir.resolve("test.zip")
    val env = new HashMap[String, Object]()
    env.put("create", "true")
    val fs = FileSystems.newFileSystem(jarUri(archive), env)
    try {
      Files.move(archive, dir.resolve("moved.zip"))
      assertThrows(
        classOf[FileSystemAlreadyExistsException],
        FileSystems.newFileSystem(jarUri(archive), env)
      )
      // No archive was created where the open one was
      assertFalse(Files.exists(archive))
    } finally fs.close()
  }

  @Test def nameOfALinkDecides(): Unit = withTempDir { dir =>
    assumeFalse("symbolic links need privileges on Windows", isWindows)
    // Whether a file which is not an archive is said to be a bad one
    val notZip = Files.write(dir.resolve("bad.jar"), "not a zip".getBytes())
    val text = Files.write(dir.resolve("a.txt"), "not a zip".getBytes())
    val toNotZip = Files.createSymbolicLink(dir.resolve("link"), notZip)
    val toText = Files.createSymbolicLink(dir.resolve("link.zip"), text)
    assertThrows(classOf[ProviderNotFoundException], open(toNotZip))
    assertThrows(classOf[ZipException], open(toText))
  }

  @Test def otherFilesAreNotForThisProvider(): Unit = withTempDir { dir =>
    // Not an archive and not named like one (".zip", ".jar"): JDK 21 says so
    val text = Files.write(dir.resolve("a.txt"), "not a zip".getBytes())
    val upper = Files.write(dir.resolve("b.JAR"), "not a zip".getBytes())
    val empty = Files.createFile(dir.resolve("noext"))
    Seq(text, upper, empty).foreach { file =>
      assertThrows(classOf[ProviderNotFoundException], open(file))
      assertThrows(
        classOf[ProviderNotFoundException],
        FileSystems.newFileSystem(jarUri(file), emptyEnv)
      )
    }
    val directory = Files.createDirectory(dir.resolve("d.zip"))
    assertThrows(classOf[ProviderNotFoundException], open(directory))
    // An archive by content is opened whatever its name
    val archive = write(dir.resolve("archive.txt"), standardEntries)
    val fs = open(archive)
    try assertEquals("hello", readString(fs.getPath("/a/b/c.txt")))
    finally fs.close()
  }

  @Test def jarUriWithoutFileUriThrows(): Unit = {
    // JDK 21: FileSystemNotFoundException, the "http" provider is missing
    try {
      FileSystems.newFileSystem(URI.create("jar:http://foo/x.zip"), emptyEnv)
      fail("expected an exception")
    } catch {
      case _: IllegalArgumentException    => ()
      case _: FileSystemNotFoundException => ()
      case _: ProviderNotFoundException   => ()
    }
  }

  @Test def archiveInsideArchiveIsNotSupported(): Unit =
    withZipFs(standardEntries) { fs =>
      assertThrows(
        classOf[ProviderNotFoundException],
        FileSystems.newFileSystem(fs.getPath("/top.txt"), null: ClassLoader)
      )
    }

  @Test def closeIsIdempotent(): Unit = withArchive(standardEntries) {
    archive =>
      val uri = jarUri(archive)
      val fs = FileSystems.newFileSystem(uri, emptyEnv)
      val path = fs.getPath("/a/b/c.txt")
      fs.close()
      assertFalse(fs.isOpen())
      fs.close()
      assertFalse(fs.isOpen())

      assertThrows(classOf[ClosedFileSystemException], Files.exists(path))
      assertThrows(
        classOf[ClosedFileSystemException],
        Files.readAllBytes(path)
      )
      assertThrows(
        classOf[ClosedFileSystemException],
        Files.newInputStream(path)
      )
      assertThrows(
        classOf[ClosedFileSystemException],
        Files.readAttributes(path, "*")
      )
      // JDK 21 throws NullPointerException here, which is a bug
      try {
        Files.list(path.getParent())
        fail("expected an exception")
      } catch {
        case _: ClosedFileSystemException => ()
        case _: NullPointerException      => ()
      }

      // Pure path operations do not need an open file system
      assertEquals("/a/b", path.getParent().toString)
      assertEquals("x", fs.getPath("x").toString)

      assertThrows(
        classOf[FileSystemNotFoundException],
        FileSystems.getFileSystem(uri)
      )
      assertThrows(
        classOf[FileSystemNotFoundException],
        Paths.get(URI.create(uri.toString + "!/a"))
      )

      // The archive can be opened again
      val again = FileSystems.newFileSystem(uri, emptyEnv)
      try assertEquals("hello", readString(again.getPath("/a/b/c.txt")))
      finally again.close()
  }

  @Test def fileSystemProperties(): Unit = withZipFs(standardEntries) { fs =>
    assertEquals("/", fs.getSeparator())

    val roots = new java.util.ArrayList[Path]()
    fs.getRootDirectories().forEach(r => roots.add(r))
    assertEquals(1, roots.size())
    assertEquals("/", roots.get(0).toString)
    assertSame(fs, roots.get(0).getFileSystem())

    val stores = new java.util.ArrayList[FileStore]()
    fs.getFileStores().forEach(s => stores.add(s))
    assertEquals(1, stores.size())

    val views = fs.supportedFileAttributeViews()
    assertEquals(2, views.size())
    assertTrue(views.contains("basic"))
    assertTrue(views.contains("zip"))

    assertThrows(
      classOf[UnsupportedOperationException],
      fs.getUserPrincipalLookupService()
    )
    assertThrows(classOf[UnsupportedOperationException], fs.newWatchService())
  }

  @Test def fileSystemOfPathIsTheOpenedOne(): Unit =
    withZipFs(standardEntries) { fs =>
      assertSame(fs, fs.getPath("a").getFileSystem())
      assertSame(fs, fs.getPath("/").toAbsolutePath().getFileSystem())
    }
}
