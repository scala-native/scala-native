package scala.scalanative.junit.utils

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path, Paths}
import java.util.concurrent.ExecutionException

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.{
  AssumeTestAssertions, BeforeAndAfterTestAssertions
}

class RecordModeAssertions {
  private val suitePath = "scala/scalanative/junit"
  private val checkedIn = Paths.get("junit-test/outputs").resolve(suitePath)

  @Test def refusesToOverwritePlatformSpecificFixture(): Unit =
    withOutputDirectory { (root, dir) =>
      val name = "AssumeTestAssertions_v.txt"
      val fixture = dir.resolve(name)
      Files.copy(checkedIn.resolve(name), fixture)
      val original = Files.readAllBytes(fixture)
      assertTrue(new String(original, UTF_8).contains("\njvm:"))

      val failure =
        try {
          new AssumeTestAssertions()
            .checkJUnitOutput(root.toString, recordOutput = true)
          None
        } catch {
          case e: AssertionError     => Some(e)
          case e: ExecutionException =>
            e.getCause match {
              case cause: AssertionError => Some(cause)
              case _                     => throw e
            }
        }
      assertArrayEquals(original, Files.readAllBytes(fixture))
      assertTrue(failure.exists { error =>
        val message = error.getMessage
        message.startsWith("Cannot record ") &&
          message.contains(s"$name: it contains jvm: expectations")
      })
    }

  @Test def recordsExistingAndNewCommonFixtures(): Unit =
    withOutputDirectory { (root, dir) =>
      val existing = "BeforeAndAfterTestAssertions_.txt"
      val missing = "BeforeAndAfterTestAssertions_v.txt"
      Files.write(dir.resolve(existing), "stale\n".getBytes(UTF_8))
      assertFalse(Files.exists(dir.resolve(missing)))

      new BeforeAndAfterTestAssertions()
        .checkJUnitOutput(root.toString, recordOutput = true)

      for (name <- List(existing, missing))
        assertEquals(
          Files.readAllLines(checkedIn.resolve(name), UTF_8),
          Files.readAllLines(dir.resolve(name), UTF_8)
        )
    }

  private def withOutputDirectory(test: (Path, Path) => Unit): Unit = {
    val root = Files.createTempDirectory("junit-record-mode")
    val dir = Files.createDirectories(root.resolve(suitePath))
    try test(root, dir)
    finally {
      val fixtures = Files.newDirectoryStream(dir)
      try fixtures.forEach(fixture => Files.delete(fixture))
      finally fixtures.close()
      Files.delete(dir)
      Files.delete(dir.getParent)
      Files.delete(dir.getParent.getParent)
      Files.delete(root)
    }
  }
}
