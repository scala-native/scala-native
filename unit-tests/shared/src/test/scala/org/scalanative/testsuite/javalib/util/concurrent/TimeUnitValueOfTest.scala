package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.TimeUnit

import org.junit.Assert.assertSame
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class TimeUnitValueOfTest {
  @Test def validNameReturnsCanonicalConstant(): Unit = {
    assertSame(TimeUnit.SECONDS, TimeUnit.valueOf(new String("SECONDS")))
  }

  @Test def nullNameThrowsNullPointerException(): Unit = {
    assertThrows(classOf[NullPointerException], TimeUnit.valueOf(null))
  }

  @Test def unknownNameThrowsIllegalArgumentException(): Unit = {
    assertThrows(
      classOf[IllegalArgumentException],
      TimeUnit.valueOf("FORTNIGHTS")
    )
  }
}
