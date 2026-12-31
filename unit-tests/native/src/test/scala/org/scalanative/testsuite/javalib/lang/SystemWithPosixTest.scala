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

  // getenv shows the environment as captured on first access. Which test
  // triggers that capture depends on the test order, so this does not tell
  // apart a capture before or during this test.
  @Test def systemGetenvIsUnchangedBySetenvAndUnsetenv(): Unit =
    if (!scala.scalanative.meta.LinktimeInfo.isWindows) {
      import scala.scalanative.posix.stdlib
      import scala.scalanative.unsafe._

      val changedKey = "HOME"
      val removedKey = "Scala_Native_Env_Mixed_Case" // set by the build
      val addedKey = "SCALA_NATIVE_ENV_ADDED_AFTER_READ"

      val before = new java.util.HashMap[String, String](System.getenv())
      val changedValue = before.get(changedKey)
      val removedValue = before.get(removedKey)
      assertNotNull(changedValue)
      assertNotNull(removedValue)
      assertFalse(before.containsKey(addedKey))

      Zone.acquire { implicit z =>
        assertEquals(
          0,
          stdlib.setenv(toCString(changedKey), toCString("/tmp/changed"), 1)
        )
        assertEquals(0, stdlib.unsetenv(toCString(removedKey)))
        assertEquals(
          0,
          stdlib.setenv(toCString(addedKey), toCString("added"), 1)
        )
      }
      try {
        // The process environment did change...
        Zone.acquire { implicit z =>
          assertEquals(
            "/tmp/changed",
            fromCString(stdlib.getenv(toCString(changedKey)))
          )
          assertNull(stdlib.getenv(toCString(removedKey)))
          assertEquals("added", fromCString(stdlib.getenv(toCString(addedKey))))
        }
        // ...but both getenv views still show the first read
        assertEquals(before, System.getenv())
        before.forEach((k, v) => assertEquals(k, v, System.getenv(k)))
        assertNull(System.getenv(addedKey))
      } finally {
        Zone.acquire { implicit z =>
          stdlib.setenv(toCString(changedKey), toCString(changedValue), 1)
          stdlib.setenv(toCString(removedKey), toCString(removedValue), 1)
          stdlib.unsetenv(toCString(addedKey))
        }
      }
    }
}
