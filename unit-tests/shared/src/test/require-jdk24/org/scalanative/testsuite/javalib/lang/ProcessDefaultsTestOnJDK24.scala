package org.scalanative.testsuite.javalib.lang

import java.time.Duration

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class ProcessDefaultsTestOnJDK24 {

  @Test def waitForDuration(): Unit = {
    val p = new MinimalProcess()
    assertFalse(p.waitFor(Duration.ZERO))
    assertFalse(p.waitFor(Duration.ofMillis(1)))
    assertThrows(
      classOf[NullPointerException],
      p.waitFor(null: Duration)
    )
    p.exitCode = Some(0)
    assertTrue(p.waitFor(Duration.ZERO))
    assertTrue(p.waitFor(Duration.ofSeconds(Long.MaxValue)))
  }
}
