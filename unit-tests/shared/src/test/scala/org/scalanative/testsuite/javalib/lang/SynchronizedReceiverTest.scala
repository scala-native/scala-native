package org.scalanative.testsuite.javalib.lang

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class SynchronizedReceiverTest {

  @Test def receiverIsEvaluatedOnce(): Unit = {
    var calls = 0
    def receiver(): AnyRef = { calls += 1; new Object }
    val result = receiver().synchronized {
      assertEquals("calls on entry", 1, calls)
      42
    }
    assertEquals(42, result)
    assertEquals("calls after exit", 1, calls)
  }

  @Test def receiverIsEvaluatedOnceWhenTheBodyThrows(): Unit = {
    var calls = 0
    def receiver(): AnyRef = { calls += 1; new Object }
    try {
      receiver().synchronized {
        throw new IllegalStateException("boom")
      }
      fail("expected an exception")
    } catch {
      case _: IllegalStateException => ()
    }
    assertEquals("calls after exit", 1, calls)
  }

  @Test def exitReleasesTheObjectTheEntryLocked(): Unit = {
    val locks = Array(new Object, new Object, new Object)
    var next = 0
    def receiver(): AnyRef = { val lock = locks(next % 3); next += 1; lock }
    // Evaluating the receiver again on exit would release an object this
    // thread does not own and throw IllegalMonitorStateException.
    for (_ <- 1 to 3) receiver().synchronized { () }
    assertEquals(3, next)
  }

  @noinline private def nullReceiver(): AnyRef = null

  @Test def nullReceiverThrowsBeforeTheBody(): Unit = {
    var calls = 0
    var entered = false
    def receiver(): AnyRef = { calls += 1; nullReceiver() }
    assertThrows(
      classOf[NullPointerException],
      receiver().synchronized { entered = true }
    )
    assertFalse("body was executed", entered)
    assertEquals("receiver evaluations", 1, calls)
  }

  @Test def nullLiteralReceiverThrowsBeforeTheBody(): Unit = {
    var entered = false
    assertThrows(
      classOf[NullPointerException],
      (null: AnyRef).synchronized { entered = true }
    )
    assertFalse("body was executed", entered)
  }

  @Test def nullReceiverKeepsTheOuterLockHeld(): Unit = {
    val outer = new Object
    outer.synchronized {
      assertThrows(
        classOf[NullPointerException],
        nullReceiver().synchronized { () }
      )
      // Throws IllegalMonitorStateException unless the lock is still held
      outer.notify()
    }
  }
}
