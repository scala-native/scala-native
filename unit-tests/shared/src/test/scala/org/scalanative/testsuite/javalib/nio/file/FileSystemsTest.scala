package org.scalanative.testsuite.javalib.nio.file

import java.net.URI
import java.nio.file._
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.spi.FileSystemProvider
import java.util.HashMap

import org.junit.Assert._
import org.junit.Assume.assumeTrue
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform.isWindows

class FileSystemsTest {

  private def rootUri = URI.create("file:///")

  @Test def installedProvidersStartWithDefaultProvider(): Unit = {
    val providers = FileSystemProvider.installedProviders()
    assertFalse("no providers", providers.isEmpty())
    assertEquals("file", providers.get(0).getScheme())
    assertSame(FileSystems.getDefault().provider(), providers.get(0))
  }

  @Test def installedProvidersAreLoadedOnce(): Unit = {
    val providers = FileSystemProvider.installedProviders()
    val again = FileSystemProvider.installedProviders()
    assertEquals(providers.size(), again.size())
    (0 until providers.size()).foreach { i =>
      assertSame(providers.get(i), again.get(i))
    }
  }

  @Test def installedProvidersAreUnmodifiable(): Unit = {
    val providers = FileSystemProvider.installedProviders()
    assertThrows(
      classOf[UnsupportedOperationException],
      providers.add(providers.get(0))
    )
  }

  @Test def installedProvidersHaveUniqueSchemes(): Unit = {
    val providers = FileSystemProvider.installedProviders()
    val schemes = new java.util.HashSet[String]()
    providers.forEach { p =>
      assertTrue(p.getScheme(), schemes.add(p.getScheme().toLowerCase()))
    }
  }

  @Test def getFileSystemOfFileRootIsDefault(): Unit = {
    assertSame(FileSystems.getDefault(), FileSystems.getFileSystem(rootUri))
    assertSame(
      FileSystems.getDefault(),
      FileSystems.getFileSystem(URI.create("FILE:///"))
    )
  }

  @Test def getFileSystemOfUnknownSchemeThrows(): Unit = {
    assertThrows(
      classOf[ProviderNotFoundException],
      FileSystems.getFileSystem(URI.create("nosuchscheme:///"))
    )
  }

  @Test def newFileSystemOfDefaultSchemeThrows(): Unit = {
    assertThrows(
      classOf[FileSystemAlreadyExistsException],
      FileSystems.newFileSystem(rootUri, new HashMap[String, Object]())
    )
  }

  @Test def newFileSystemOfUnknownSchemeThrows(): Unit = {
    assertThrows(
      classOf[ProviderNotFoundException],
      FileSystems.newFileSystem(
        URI.create("nosuchscheme:///"),
        new HashMap[String, Object]()
      )
    )
    assertThrows(
      classOf[ProviderNotFoundException],
      FileSystems.newFileSystem(
        URI.create("nosuchscheme:///"),
        new HashMap[String, Object](),
        null
      )
    )
  }

  @Test def newFileSystemOfDirectoryFindsNoProvider(): Unit = {
    val dir = Files.createTempDirectory("FileSystemsTest")
    try
      assertThrows(
        classOf[ProviderNotFoundException],
        FileSystems.newFileSystem(dir, null: ClassLoader)
      )
    finally Files.delete(dir)
  }

  @Test def newFileSystemOfPlainFileFindsNoProvider(): Unit = {
    val file = Files.createTempFile("FileSystemsTest", ".txt")
    try {
      Files.write(file, "not an archive".getBytes())
      assertThrows(
        classOf[ProviderNotFoundException],
        FileSystems.newFileSystem(file, null: ClassLoader)
      )
    } finally Files.delete(file)
  }

  @Test def providerGetPathOfFileUri(): Unit = {
    val provider = FileSystems.getDefault().provider()
    val uri = if (isWindows) "file:///C:/foo/bar" else "file:///foo/bar"
    val expected = if (isWindows) raw"C:\foo\bar" else "/foo/bar"
    assertEquals(expected, provider.getPath(URI.create(uri)).toString)
    assertEquals(expected, Paths.get(URI.create(uri)).toString)
  }

  @Test def pathsGetOfUnknownSchemeThrows(): Unit = {
    assertThrows(
      classOf[FileSystemNotFoundException],
      Paths.get(URI.create("nosuchscheme:///foo"))
    )
  }

  @Test def defaultProviderCheckAccessOfMissingFileThrows(): Unit = {
    val dir = Files.createTempDirectory("FileSystemsTest")
    try {
      val provider = FileSystems.getDefault().provider()
      provider.checkAccess(dir)
      assertThrows(
        classOf[NoSuchFileException],
        provider.checkAccess(dir.resolve("missing"))
      )
    } finally Files.delete(dir)
  }

  @Test def fileKeysEqualOnlyKeysOfTheSameFile(): Unit = {
    val dir = Files.createTempDirectory("FileSystemsTest")
    try {
      def keyOf(p: Path) =
        Files.readAttributes(p, classOf[BasicFileAttributes]).fileKey()
      val key = keyOf(dir)
      assumeTrue("no file keys", key != null)
      assertEquals(key, keyOf(dir))
      assertNotEquals(key, Integer.valueOf(key.hashCode()))
      assertNotEquals(key, keyOf(Files.createTempFile(dir, "a", ".txt")))
    } finally {
      val walk = Files.list(dir)
      try walk.forEach(p => Files.delete(p))
      finally walk.close()
      Files.delete(dir)
    }
  }

  @Test def defaultFileSystemPathsUseDefaultProvider(): Unit = {
    val path = Paths.get("foo")
    assertSame(FileSystems.getDefault(), path.getFileSystem())
    assertSame(
      FileSystemProvider.installedProviders().get(0),
      path.getFileSystem().provider()
    )
  }
}
