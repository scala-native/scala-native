package org.scalanative.testsuite.javalib.nio.file

import java.nio.file._
import java.nio.file.attribute._

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform

class FileStoreTest {

  private def withTempFile(body: Path => Unit): Unit = {
    val file = Files.createTempFile("filestore", ".tmp")
    try body(file)
    finally Files.deleteIfExists(file)
  }

  private def missingPath(): Path =
    Paths
      .get(System.getProperty("java.io.tmpdir"))
      .resolve("filestore-missing-" + System.nanoTime())
      .resolve("child")

  private def assertSpaceRelations(
      total: Long,
      free: Long,
      usable: Long
  ): Unit = {
    assertTrue(s"total $total > 0", total > 0)
    assertTrue(s"free $free >= 0", free >= 0)
    assertTrue(
      s"0 <= usable $usable <= total $total",
      usable >= 0 && usable <= total
    )
  }

  @Test def fileStoreOfExistingFile(): Unit = withTempFile { file =>
    val store = Files.getFileStore(file)
    assertNotNull(store.name())
    assertNotNull(store.`type`())
    assertFalse(s"$store is read-only", store.isReadOnly())
    assertSpaceRelations(
      store.getTotalSpace(),
      store.getUnallocatedSpace(),
      store.getUsableSpace()
    )
    assertEquals(store, Files.getFileStore(file.getParent()))
    assertEquals(
      store.getTotalSpace(),
      store.getAttribute("totalSpace").asInstanceOf[java.lang.Long].longValue()
    )
    assertThrows(
      classOf[UnsupportedOperationException],
      store.getAttribute("unknownAttribute")
    )
    assertThrows(classOf[NullPointerException], store.getAttribute(null))
    assertThrows(
      classOf[NullPointerException],
      store.supportsFileAttributeView(null: String)
    )
  }

  @Test def fileStoreOfMissingPath(): Unit = {
    assertThrows(
      classOf[NoSuchFileException],
      Files.getFileStore(missingPath())
    )
  }

  @Test def supportedViewsMatchFileSystem(): Unit = withTempFile { file =>
    val store = Files.getFileStore(file)
    assertTrue(store.supportsFileAttributeView(classOf[BasicFileAttributeView]))
    assertTrue(store.supportsFileAttributeView("basic"))
    // On Windows, owner and acl need a volume with persistent ACLs.
    if (Platform.isWindows)
      assertEquals(
        store.supportsFileAttributeView("acl"),
        store.supportsFileAttributeView("owner")
      )
    else assertTrue(store.supportsFileAttributeView("owner"))
    assertEquals(
      store.supportsFileAttributeView("user"),
      store.supportsFileAttributeView(classOf[UserDefinedFileAttributeView])
    )
    assertFalse(store.supportsFileAttributeView("unknown"))
    // The JDK also reports views backed by extended attributes, e.g. dos on Linux.
    if (Platform.executingInScalaNative) {
      assertEquals(Platform.isWindows, store.supportsFileAttributeView("dos"))
      if (!Platform.isWindows)
        assertFalse(store.supportsFileAttributeView("acl"))
      assertEquals(
        !Platform.isWindows,
        store.supportsFileAttributeView("posix")
      )
      assertEquals(
        Platform.isWindows,
        store.supportsFileAttributeView(classOf[DosFileAttributeView])
      )
    }
    assertEquals(
      !Platform.isWindows,
      store.supportsFileAttributeView(classOf[PosixFileAttributeView])
    )
    assertNull(
      store.getFileStoreAttributeView(classOf[FileStoreAttributeView])
    )
  }

  @Test def fileStoresContainStoreOfTempFile(): Unit = {
    assumeTrue(
      "mount table is only read on Linux; JDK results vary in containers",
      Platform.isWindows || (Platform.executingInScalaNative && Platform.isLinux)
    )
    withTempFile { file =>
      val store = Files.getFileStore(file)
      val stores = FileSystems.getDefault().getFileStores()
      var found = false
      stores.forEach { s =>
        assertNotNull(s.name())
        assertNotNull(s.`type`())
        if (s == store) found = true
      }
      assertTrue(s"$store in getFileStores", found)
    }
  }

  @Test def fileSpaceOfExistingFile(): Unit = withTempFile { path =>
    val file = path.toFile()
    assertSpaceRelations(
      file.getTotalSpace(),
      file.getFreeSpace(),
      file.getUsableSpace()
    )
    assertEquals(
      file.getTotalSpace(),
      file.getParentFile().getTotalSpace()
    )
    assertEquals(
      Files.getFileStore(path).getTotalSpace(),
      file.getTotalSpace()
    )
  }

  @Test def fileSpaceOfMissingFile(): Unit = {
    val file = missingPath().toFile()
    assertEquals(0L, file.getTotalSpace())
    assertEquals(0L, file.getFreeSpace())
    assertEquals(0L, file.getUsableSpace())
  }
}
