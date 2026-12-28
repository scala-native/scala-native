package org.scalanative.testsuite.javalib.nio.file

import java.net.URI
import java.nio.file._
import java.nio.file.spi.FileSystemProvider
import java.util.zip.ZipException

import org.junit.Assert._
import org.junit.Assume.assumeFalse
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform.{executingInJVM, isWindows}

import ZipTestArchive._

/* The provider of the "jar" scheme and the life cycle of its file systems. */
class ZipFileSystemProviderTest {

  private def jarProvider: FileSystemProvider = {
    val it = FileSystemProvider.installedProviders().iterator()
    while (it.hasNext()) {
      val p = it.next()
      if (p.getScheme().equalsIgnoreCase("jar")) return p
    }
    null
  }

  private def entryUri(archive: Path, entry: String) =
    URI.create(jarUri(archive).toString + entry)

  @Test def newFileSystemOfPath(): Unit = withArchive(standardEntries) {
    archive =>
      val provider = jarProvider
      assertNotNull("no provider for the jar scheme", provider)
      assertEquals("jar", provider.getScheme())
      withFs(archive) { fs =>
        assertTrue(fs.isOpen())
        assertSame(provider, fs.provider())
        assertEquals("hello", readString(fs.getPath("/a/b/c.txt")))
        assertEquals("top", readString(fs.getPath("top.txt")))
        assertSame(fs, fs.getPath("a").getFileSystem())
        assertSame(fs, fs.getPath("/").toAbsolutePath().getFileSystem())
        // Not registered for the URI of the archive
        fsNotFound(FileSystems.getFileSystem(jarUri(archive)))
      }
      val byProvider = provider.newFileSystem(archive, env())
      try assertEquals("hello", readString(byProvider.getPath("/a/b/c.txt")))
      finally byProvider.close()
  }

  @Test def newFileSystemOfUri(): Unit = withArchive(standardEntries) {
    archive =>
      def uri(entry: String) = entryUri(archive, entry)
      fsNotFound(Paths.get(uri("!/a")))
      val fs = FileSystems.newFileSystem(uri(""), env())
      try {
        Seq("", "!/", "!/a").foreach { e =>
          assertSame(e, fs, FileSystems.getFileSystem(uri(e)))
        }
        val path = Paths.get(uri("!/a/b/c.txt"))
        assertSame(fs, path.getFileSystem())
        assertEquals("/a/b/c.txt", path.toString)
        assertEquals("hello", readString(path))
        assertSame(fs, jarProvider.getPath(uri("!/x")).getFileSystem())
        // The archive as found by its real path is the same file system
        assertSame(fs, FileSystems.getFileSystem(jarUri(archive.toRealPath())))
        // No entry in the URI
        illegalArgument(Paths.get(uri("")))
        illegalArgument(Paths.get(uri("!")))

        assertThrows(
          classOf[FileSystemAlreadyExistsException],
          FileSystems.newFileSystem(uri(""), env())
        )
        // Opened by path: an independent file system
        withFs(archive) { other =>
          assertNotSame(fs, other)
          assertSame(fs, FileSystems.getFileSystem(uri("")))
        }
        assertTrue(fs.isOpen())
        assertEquals("hello", readString(fs.getPath("/a/b/c.txt")))
      } finally fs.close()
  }

  @Test def filesWhichAreNotArchives(): Unit = withTempDir { dir =>
    val missing = dir.resolve("missing.zip")
    noSuchFile(open(missing))
    noSuchFile(FileSystems.newFileSystem(jarUri(missing), env()))
    noSuchFile(open(dir.resolve("missing.txt")))
    assertFalse(Files.exists(missing))

    // Named like an archive (".zip", ".jar"): said to be a bad archive
    val notZip = Files.write(dir.resolve("bad.jar"), "not a zip".getBytes())
    val empty = Files.createFile(dir.resolve("empty.zip"))
    zipException(open(notZip))
    zipException(open(empty))
    zipException(FileSystems.newFileSystem(jarUri(notZip), env()))
    // The failed attempt did not register a file system
    fsNotFound(FileSystems.getFileSystem(jarUri(notZip)))

    // Otherwise not for this provider, like on JDK 21
    val text = Files.write(dir.resolve("a.txt"), "not a zip".getBytes())
    val upper = Files.write(dir.resolve("b.JAR"), "not a zip".getBytes())
    val noExt = Files.createFile(dir.resolve("noext"))
    Seq(text, upper, noExt).foreach { file =>
      providerNotFound(open(file))
      providerNotFound(FileSystems.newFileSystem(jarUri(file), env()))
    }
    val directory = Files.createDirectory(dir.resolve("d.zip"))
    providerNotFound(open(directory))
    // An archive by content is opened whatever its name
    val archive = write(dir.resolve("archive.txt"), standardEntries)
    withFs(archive) { fs =>
      assertEquals("hello", readString(fs.getPath("/a/b/c.txt")))
      // No archive inside an archive
      providerNotFound(
        FileSystems.newFileSystem(fs.getPath("/top.txt"), null: ClassLoader)
      )
    }

    // JDK 21: FileSystemNotFoundException, the "http" provider is missing
    throwsOneOf(
      classOf[IllegalArgumentException],
      classOf[FileSystemNotFoundException],
      classOf[ProviderNotFoundException]
    )(FileSystems.newFileSystem(URI.create("jar:http://foo/x.zip"), env()))
  }

  @Test def openArchiveMovedAway(): Unit = withTempDir { dir =>
    assumeFalse("an open file cannot be moved on Windows", isWindows)
    assumeFalse("JDK 21 creates the archive", executingInJVM)
    val archive = dir.resolve("test.zip")
    val fs = create(archive)
    try {
      Files.move(archive, dir.resolve("moved.zip"))
      assertThrows(
        classOf[FileSystemAlreadyExistsException],
        create(archive)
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
    providerNotFound(open(toNotZip))
    zipException(open(toText))
  }

  @Test def closedFileSystem(): Unit = withArchive(standardEntries) { archive =>
    val uri = jarUri(archive)
    val fs = FileSystems.newFileSystem(uri, env())
    val path = fs.getPath("/a/b/c.txt")
    val dangling = Files.newOutputStream(fs.getPath("/dangling"))
    fs.close()
    assertFalse(fs.isOpen())
    fs.close()
    assertFalse(fs.isOpen())

    closedFs(Files.exists(path))
    closedFs(Files.readAllBytes(path))
    closedFs(Files.newInputStream(path))
    closedFs(Files.readAttributes(path, "*"))
    closedFs(Files.newOutputStream(path))
    closedFs(Files.createDirectory(fs.getPath("/later")))
    // JDK 21 throws a NullPointerException, also writing to `dangling`
    if (!executingInJVM) closedFs(Files.delete(path))
    val closedStream: Class[_ <: Exception] =
      if (executingInJVM) classOf[RuntimeException]
      else classOf[java.io.IOException]
    assertThrows(closedStream, { dangling.write(1); dangling.close() })
    // JDK 21 throws NullPointerException here, which is a bug
    throwsOneOf(
      classOf[ClosedFileSystemException],
      classOf[NullPointerException]
    ) {
      Files.list(path.getParent())
    }

    // Pure path operations do not need an open file system
    assertEquals("/a/b", path.getParent().toString)
    assertEquals("x", fs.getPath("x").toString)

    fsNotFound(FileSystems.getFileSystem(uri))
    fsNotFound(Paths.get(entryUri(archive, "!/a")))

    // The archive can be opened again, unchanged
    val again = FileSystems.newFileSystem(uri, env())
    try assertEquals("hello", readString(again.getPath("/a/b/c.txt")))
    finally again.close()
    val expected = javaList("a/b/c.txt=hello", "dir/=", "top.txt=top")
    assertEquals(expected, zipFileContents(archive))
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

    unsupported(fs.getUserPrincipalLookupService())
    unsupported(fs.newWatchService())
  }

  @Test def archiveInADirectoryNamedWithAnExclamationMark(): Unit = {
    assumeFalse("JDK 21 does not find the archive", executingInJVM)
    withTempDir { dir =>
      val archive = write(
        Files.createDirectory(dir.resolve("a!")).resolve("x.zip"),
        standardEntries
      )
      // The URI of an entry names the archive: "!/" in it ends the archive
      val entry = withFs(archive)(_.getPath("/a/b/c.txt").toUri())
      val text = entry.toString
      val fs = FileSystems.newFileSystem(
        URI.create(text.substring(0, text.indexOf("!/"))),
        env()
      )
      try assertEquals("hello", readString(Paths.get(entry)))
      finally fs.close()
    }
  }
}
