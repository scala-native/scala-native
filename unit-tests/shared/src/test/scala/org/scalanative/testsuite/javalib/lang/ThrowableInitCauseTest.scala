// SPDX-License-Identifier: Apache-2.0
// Part of Scala Native. See LICENSE.md for the Apache License, Version 2.0.

package org.scalanative.testsuite.javalib.lang

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class ThrowableInitCauseTest {
  @Test def initCauseNullCanOnlySucceedOnce(): Unit = {
    val throwable = new Throwable()
    assertSame(throwable, throwable.initCause(null))
    assertNull(throwable.getCause())
    assertThrows(classOf[IllegalStateException], throwable.initCause(null))
    assertNull(throwable.getCause())
  }

  @Test def initCauseNullRejectsNonNullReplacement(): Unit = {
    val throwable = new Throwable()
    assertSame(throwable, throwable.initCause(null))
    assertThrows(
      classOf[IllegalStateException],
      throwable.initCause(new Throwable("replacement"))
    )
    assertNull(throwable.getCause())
  }

  @Test def initializedNullCauseRejectsSelfAsAnOverwrite(): Unit = {
    val throwable = new Throwable()
    assertSame(throwable, throwable.initCause(null))
    assertThrows(
      classOf[IllegalStateException],
      throwable.initCause(throwable)
    )
    assertNull(throwable.getCause())
  }

  @Test def constructorCauseRejectsSelfAsAnOverwrite(): Unit = {
    val cause = new Throwable("cause")
    val throwable = new Throwable("detail", cause)
    assertThrows(
      classOf[IllegalStateException],
      throwable.initCause(throwable)
    )
    assertSame(cause, throwable.getCause())
  }

  @Test def rejectedSelfCauseDoesNotConsumeInitialization(): Unit = {
    val throwable = new Throwable()
    assertThrows(
      classOf[IllegalArgumentException],
      throwable.initCause(throwable)
    )
    assertNull(throwable.getCause())
    val cause = new Throwable("cause")
    assertSame(throwable, throwable.initCause(cause))
    assertSame(cause, throwable.getCause())
  }

  @Test def stackTraceHookCanInitializeCauseToNull(): Unit = {
    val throwable = new Throwable() {
      override def fillInStackTrace(): Throwable = {
        initCause(null)
        super.fillInStackTrace()
      }
    }
    assertNull(throwable.getCause())
    assertThrows(
      classOf[IllegalStateException],
      throwable.initCause(new Throwable("replacement"))
    )
    assertNull(throwable.getCause())
  }
}
