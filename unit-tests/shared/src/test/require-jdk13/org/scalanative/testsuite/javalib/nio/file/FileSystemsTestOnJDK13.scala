package org.scalanative.testsuite.javalib.nio.file

import java.nio.file._
import java.util.HashMap

import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class FileSystemsTestOnJDK13 {

  @Test def newFileSystemOfPlainFileFindsNoProvider(): Unit = {
    val file = Files.createTempFile("FileSystemsTestOnJDK13", ".txt")
    try {
      Files.write(file, "not an archive".getBytes())
      assertThrows(
        classOf[ProviderNotFoundException],
        FileSystems.newFileSystem(file)
      )
      assertThrows(
        classOf[ProviderNotFoundException],
        FileSystems.newFileSystem(file, new HashMap[String, Object]())
      )
      assertThrows(
        classOf[ProviderNotFoundException],
        FileSystems.newFileSystem(file, new HashMap[String, Object](), null)
      )
    } finally Files.delete(file)
  }

  @Test def newFileSystemOfNullPathThrows(): Unit = {
    assertThrows(
      classOf[NullPointerException],
      FileSystems.newFileSystem(null: Path)
    )
  }
}
