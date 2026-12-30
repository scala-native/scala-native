package scala.scalanative.build

import java.nio.file.{Files, Path}

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

class NativeLibTest {

  private def withTarget(body: Path => Unit): Unit = {
    val dir = Files.createTempDirectory("scala-native-lib-test")
    try body(dir.resolve("target"))
    finally IO.deleteRecursive(dir)
  }

  /** Writes a source called `name`, returns if it was needed. */
  private def replace(target: Path, name: String): Boolean = {
    var written = false
    NativeLib.replaceIfChanged(target, "hash", name.getBytes()) {
      val sources = Files.createDirectories(target.resolve("src"))
      IO.write(sources.resolve(name), "int x;")
      written = true
    }
    written
  }

  @Test def replacesOnlyChangedSources(): Unit = withTarget { target =>
    assertTrue(replace(target, "a.c"))
    assertFalse(replace(target, "a.c"))
    assertTrue(replace(target, "b.c"))
    assertFalse(Files.exists(target.resolve("src/a.c")))
  }

  @Test def retriesIncompleteCleanup(): Unit = withTarget { target =>
    val dir = Files.createDirectories(target.resolve("locked"))
    val old = dir.resolve("old.c")
    IO.write(old, "int x;")
    dir.toFile.setWritable(false)
    try replace(target, "a.c")
    finally dir.toFile.setWritable(true)
    assumeTrue("Permissions do not prevent deletion", Files.exists(old))

    assertTrue(replace(target, "a.c"))
    assertFalse(Files.exists(old))
    assertFalse(replace(target, "a.c"))
  }

  @Test def invalidatesHashThatCannotBeDeleted(): Unit = withTarget { target =>
    assertTrue(replace(target, "a.c"))
    target.toFile.setWritable(false)
    try replace(target, "b.c")
    finally target.toFile.setWritable(true)
    // The new hash is written only after a complete cleanup
    assumeFalse(
      "Permissions do not prevent deletion",
      IO.readFully(target.resolve("hash")).contains("b.c")
    )

    assertTrue("reverted sources", replace(target, "a.c"))
    assertTrue(Files.exists(target.resolve("src/a.c")))
    assertFalse(Files.exists(target.resolve("src/b.c")))
  }
}
