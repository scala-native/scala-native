package org.scalanative.testsuite.javalib.lang

import org.junit.Assert._
import org.junit.Test

class SystemWithPosixTest {
  @Test def systemCurrentTimeMillisSecondsShouldApproximatePosixTime(): Unit = {
    // This is a coarse-grain sanity check, primarily to ensure that 64 bit
    // math is being done on 32 bit systems. Only seconds are considered.

    // Taking the two time samples can not be done atomically, so the two
    // times can validly differ by one second. On a mighty slow system the
    // two times might differ by two.
    // Spurious false failures are expensive and annoying to track down,
    // be defensive and add _two_ extra seconds tolerance to expected
    // difference.

    import scalanative.posix.time.time

    val tolerance = 3

    val ctmMillis = System.currentTimeMillis()
    val cSeconds = time(null)

    // Truncate down to keep math simple & reduce number of bits in play.
    val ctmSeconds = ctmMillis / 1000

    assertEquals(cSeconds.toLong.toFloat, ctmSeconds.toFloat, tolerance.toFloat)
  }

  @Test def systemGetenvReflectsInitialSnapshotAfterSetenv(): Unit = {
    import scala.scalanative.posix.stdlib.{setenv, unsetenv}
    import scala.scalanative.unsafe._
    import org.junit.Assume.assumeFalse
    import org.scalanative.testsuite.utils.Platform.isWindows

    assumeFalse("POSIX only", isWindows)

    val existingKey = "HOME"
    val addedKey = "SCALA_NATIVE_ENV_ADDED_AFTER_SNAPSHOT"

    // Trigger snapshot capture via single-key lookup first.
    val initialHome = System.getenv(existingKey)
    assertNotNull(initialHome)
    assertNull(System.getenv(addedKey))

    Zone.acquire { implicit z =>
      assertEquals(
        0,
        setenv(toCString(existingKey), toCString("/tmp/mutated-home"), 1)
      )
      assertEquals(0, setenv(toCString(addedKey), toCString("mutated"), 1))
    }
    try {
      // Single-key lookup and map view must both reflect the frozen snapshot.
      assertEquals(initialHome, System.getenv(existingKey))
      assertEquals(System.getenv(existingKey), System.getenv().get(existingKey))
      assertNull(System.getenv(addedKey))
      assertNull(System.getenv().get(addedKey))
    } finally {
      Zone.acquire { implicit z =>
        setenv(toCString(existingKey), toCString(initialHome), 1)
        unsetenv(toCString(addedKey))
      }
    }
  }
}
