package scala.scalanative.build

import java.nio.file.Files

import org.junit.Assert._
import org.junit.Test

class IOTest {

  @Test def writeReplacesLongerContent(): Unit = {
    val dir = Files.createTempDirectory("scala-native-io-test")
    val file = dir.resolve("build-checksum")
    try {
      IO.write(file, "18176379366")
      IO.write(file, "1817637936")
      assertEquals(Some("1817637936"), IO.readFully(file))
    } finally IO.deleteRecursive(dir)
  }

  @Test def hashOfFilesDependsOnNames(): Unit = {
    val dir = Files.createTempDirectory("scala-native-io-test")
    def hash(names: String*) = {
      val files = names.map(dir.resolve(_))
      IO.sha1files(dir, files).toSeq
    }
    try {
      Files.createDirectories(dir.resolve("sub"))
      for (name <- Seq("a.c", "a.cpp", "sub/a.c", "b.c"))
        IO.write(dir.resolve(name), "int x;")
      assertNotEquals(hash("a.c"), hash("a.cpp"))
      assertNotEquals(hash("a.c"), hash("sub/a.c"))
      assertEquals(hash("a.c", "b.c"), hash("b.c", "a.c"))
      val before = hash("a.c", "b.c")
      IO.write(dir.resolve("b.c"), "int y;")
      assertNotEquals(before, hash("a.c", "b.c"))
    } finally IO.deleteRecursive(dir)
  }
}
