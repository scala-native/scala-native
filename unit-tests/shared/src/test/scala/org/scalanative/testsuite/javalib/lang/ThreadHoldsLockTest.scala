package org.scalanative.testsuite.javalib.lang

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform

class ThreadHoldsLockTest {

  @Test def nullThrows(): Unit =
    assertThrows(classOf[NullPointerException], Thread.holdsLock(null))

  // Monitors are elided without multithreading
  @Test def heldOnlyInSynchronized(): Unit = {
    val lock, other = new Object
    assertFalse("before", Thread.holdsLock(lock))
    lock.synchronized {
      assertEquals(
        "inside",
        Platform.isMultithreadingEnabled,
        Thread.holdsLock(lock)
      )
      assertFalse("other", Thread.holdsLock(other))
    }
    assertFalse("after", Thread.holdsLock(lock))
  }
}
