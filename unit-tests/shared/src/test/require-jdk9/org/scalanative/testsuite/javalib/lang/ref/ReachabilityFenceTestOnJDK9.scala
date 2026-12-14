package org.scalanative.testsuite.javalib.lang.ref

import java.lang.ref._

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.utils.Platform

class ReachabilityFenceTestOnJDK9 {
  import PhantomReferenceTestOnJDK9.{clobberStack, collectEnqueued}

  private final val AttemptSeconds = 5

  @Test def acceptsAnyValue(): Unit = {
    Reference.reachabilityFence(null)
    Reference.reachabilityFence(new Object)
    Reference.reachabilityFence(42)
  }

  @noinline private def allocWeakRef(
      queue: ReferenceQueue[AnyRef]
  ): WeakReference[AnyRef] =
    new WeakReference[AnyRef](new Object, queue)

  /* The control referent is collected while the fenced one, not used after
   * its reference is created but kept by the fence, survives. Returns null if
   * the control referent was not collected.
   */
  @noinline private def fencedReferent(
      queue: ReferenceQueue[AnyRef]
  ): WeakReference[AnyRef] = {
    val controlQueue = new ReferenceQueue[AnyRef]()
    val control = allocWeakRef(controlQueue)
    val referent = new Object
    val ref = new WeakReference[AnyRef](referent, queue)
    clobberStack()
    val controlCollected =
      collectEnqueued(controlQueue, 1, AttemptSeconds) == List(control)
    assertNotNull("referent collected before the fence", ref.get())
    assertNull("reference enqueued before the fence", queue.poll())
    Reference.reachabilityFence(referent)
    if (controlCollected) ref else null
  }

  @Test def keepsReferentReachableUntilTheFence(): Unit = {
    assumeTrue(
      "References are cleared only by Immix, Commix and Boehm",
      Platform.executingInJVM || Platform.isWeakReferenceSupported
    )
    assumeFalse(
      "Unreliable collection on Windows in the CI, see WeakReferenceTestOnJDK9",
      sys.env.contains("CI") && Platform.isWindows
    )
    // Conservative stack scanning can retain a referent, try with other ones
    val collected = (1 to 8).exists { _ =>
      val queue = new ReferenceQueue[AnyRef]()
      val ref = fencedReferent(queue)
      clobberStack()
      ref != null && {
        val enqueued = collectEnqueued(queue, 1, AttemptSeconds)
        if (enqueued.isEmpty)
          assertNotNull("referent cleared, reference not enqueued", ref.get())
        else {
          assertEquals("enqueued after the fence", List(ref), enqueued)
          assertNull("referent cleared after the fence", ref.get())
        }
        enqueued.nonEmpty
      }
    }
    assertTrue("no referent was collected after the fence", collected)
  }
}
