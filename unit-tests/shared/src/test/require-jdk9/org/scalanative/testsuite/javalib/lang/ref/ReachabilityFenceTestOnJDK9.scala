package org.scalanative.testsuite.javalib.lang.ref

import java.lang.ref._

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.utils.Platform

class ReachabilityFenceTestOnJDK9 {
  import PhantomReferenceTestOnJDK9.{clobberStack, collectUntilEnqueued}

  // Conservative stack scanning can retain some of the referents
  private final val Referents = 8

  @Test def acceptsAnyValue(): Unit = {
    Reference.reachabilityFence(null)
    Reference.reachabilityFence(new Object)
    Reference.reachabilityFence(42)
  }

  @noinline private def allocWeakRefs(
      queue: ReferenceQueue[AnyRef]
  ): List[WeakReference[AnyRef]] =
    List.fill(Referents)(new WeakReference[AnyRef](new Object, queue))

  /* A control referent is collected while the fenced ones, not used after
   * their references are created but kept by the fence, survive.
   */
  @noinline private def fencedReferents(
      queue: ReferenceQueue[AnyRef]
  ): List[WeakReference[AnyRef]] = {
    val controlQueue = new ReferenceQueue[AnyRef]()
    val controls = allocWeakRefs(controlQueue)
    val referents = Array.fill(Referents)(new Object)
    val refs = referents.toList.map(new WeakReference[AnyRef](_, queue))
    clobberStack()
    val collected = collectUntilEnqueued(controlQueue, 1)
    assertTrue("control collected", collected.forall(c => controls.contains(c)))
    refs.foreach { ref =>
      assertNotNull("referent collected before the fence", ref.get())
    }
    assertNull("reference enqueued before the fence", queue.poll())
    Reference.reachabilityFence(referents)
    refs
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
    val queue = new ReferenceQueue[AnyRef]()
    val refs = Platform.belowStackPadding(fencedReferents(queue))
    clobberStack()
    val enqueued = collectUntilEnqueued(queue, 1)
    assertTrue(
      "enqueued after the fence",
      enqueued.forall(e => refs.contains(e))
    )
    enqueued.foreach { ref =>
      assertNull("referent cleared after the fence", ref.get())
    }
  }
}
