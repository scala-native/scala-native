// SPDX-License-Identifier: Apache-2.0
// Part of Scala Native. See LICENSE.md for the Apache License, Version 2.0.

package org.scalanative.testsuite.javalib.lang

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class ThrowableCauseConstructorTest {
  import ThrowableCauseConstructorTest._

  @Test def causeOnlyConstructorWithNullLocksCause(): Unit = {
    val throwable = new Throwable(null: Throwable)
    assertNull(throwable.getMessage())
    assertLockedCause(throwable, null)
  }

  @Test def messageAndNullCauseConstructorLocksCause(): Unit = {
    val throwable = new Throwable(Detail, null)
    assertEquals(Detail, throwable.getMessage())
    assertLockedCause(throwable, null)
  }

  @Test def protectedNullCauseLocksWithNonWritableStack(): Unit = {
    val throwable = withExpectedHookCalls(0) {
      new ProtectedThrowable(
        null,
        enableSuppression = true,
        writableStackTrace = false
      )
    }
    assertEquals(Detail, throwable.getMessage())

    val suppressed = new Throwable("suppressed")
    throwable.addSuppressed(suppressed)
    val suppressedCauses = throwable.getSuppressed()
    assertEquals(1, suppressedCauses.length)
    assertSame(suppressed, suppressedCauses(0))

    throwable.setStackTrace(Array(TraceElement))
    assertEquals(0, throwable.getStackTrace().length)
    assertLockedCause(throwable, null)
  }

  @Test def explicitCauseReplacesCauseInstalledByStackTraceHook(): Unit = {
    val explicitCause = new Throwable("explicit cause")
    for (cause <- List(null, explicitCause)) {
      val throwable = withExpectedHookCalls(1) {
        new ProtectedThrowable(
          cause,
          enableSuppression = false,
          writableStackTrace = true
        )
      }
      assertEquals(Detail, throwable.getMessage())
      throwable.addSuppressed(new Throwable("suppressed"))
      assertEquals(0, throwable.getSuppressed().length)

      throwable.setStackTrace(Array(TraceElement))
      val stackTrace = throwable.getStackTrace()
      assertEquals(1, stackTrace.length)
      assertEquals(TraceElement, stackTrace(0))
      assertLockedCause(throwable, cause)
    }
  }

  @Test def noArgConstructorsLeaveCauseUnassigned(): Unit = {
    assertCauseCanBeInitialized(new Throwable())
    assertCauseCanBeInitialized(new Error())
    assertCauseCanBeInitialized(new Exception())
  }

  @Test def messageOnlyConstructorsDoNotSetCause(): Unit = {
    assertCauseCanBeInitialized(new Throwable(Detail))
    assertCauseCanBeInitialized(new Error(Detail))
    assertCauseCanBeInitialized(new Exception(Detail))

    val throwable = withExpectedHookCalls(1)(new MessageOnlyThrowable)
    assertEquals(Detail, throwable.getMessage())
    assertLockedCause(throwable, HookCause)
  }

  private def assertLockedCause(
      throwable: Throwable,
      cause: Throwable
  ): Unit = {
    assertSame(cause, throwable.getCause())
    assertThrows(
      classOf[IllegalStateException],
      throwable.initCause(new Throwable("replacement"))
    )
    assertThrows(classOf[IllegalStateException], throwable.initCause(null))
    assertSame(cause, throwable.getCause())
  }

  private def assertCauseCanBeInitialized(throwable: Throwable): Unit = {
    assertNull(throwable.getCause())
    val cause = new Throwable("late cause")
    assertSame(throwable, throwable.initCause(cause))
    assertLockedCause(throwable, cause)
  }
}

object ThrowableCauseConstructorTest {
  private val Detail = "constructor detail"
  private val HookCause = new Throwable("set by fillInStackTrace")
  private val TraceElement =
    new StackTraceElement("Test", "run", "Test.scala", 7)

  // Constructor dispatch can run before any subclass fields are initialized.
  private var hookCalls = 0

  private def withExpectedHookCalls(expected: Int)(
      create: => Throwable
  ): Throwable =
    synchronized {
      hookCalls = 0
      val throwable = create
      assertEquals("constructor fillInStackTrace calls", expected, hookCalls)
      throwable
    }

  private def installHookCause(throwable: Throwable): Unit = {
    hookCalls += 1
    assertNull(throwable.getCause())
    assertSame(throwable, throwable.initCause(HookCause))
    assertSame(HookCause, throwable.getCause())
  }

  private final class ProtectedThrowable(
      cause: Throwable,
      enableSuppression: Boolean,
      writableStackTrace: Boolean
  ) extends Throwable(Detail, cause, enableSuppression, writableStackTrace) {
    override def fillInStackTrace(): Throwable = {
      installHookCause(this)
      super.fillInStackTrace()
    }
  }

  private final class MessageOnlyThrowable extends Throwable(Detail) {
    override def fillInStackTrace(): Throwable = {
      installHookCause(this)
      super.fillInStackTrace()
    }
  }
}
