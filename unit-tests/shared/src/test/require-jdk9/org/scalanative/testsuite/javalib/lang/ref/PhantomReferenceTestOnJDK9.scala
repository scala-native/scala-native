package org.scalanative.testsuite.javalib.lang.ref

import java.lang.ref._

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import org.scalanative.testsuite.utils.Platform

class PhantomReferenceTestOnJDK9 {
  import PhantomReferenceTestOnJDK9._

  @Test def getIsAlwaysNull(): Unit = {
    val queue = new ReferenceQueue[AnyRef]()
    val referent = new Object
    val ref = new PhantomReference[AnyRef](referent, queue)
    assertNull("get() of a phantom reference", ref.get())
    assertFalse("isEnqueued() before enqueue", ref.isEnqueued())
    assertNotNull(referent)
  }

  @Test def acceptsNullQueue(): Unit = {
    val ref = new PhantomReference[AnyRef](new Object, null)
    assertNull(ref.get())
    assertFalse("never enqueued without a queue", ref.enqueue())
  }

  @Test def enqueueAndClear(): Unit = {
    val queue = new ReferenceQueue[AnyRef]()
    val referent = new Object
    val ref = new PhantomReference[AnyRef](referent, queue)
    assertNull("queue empty before enqueue", queue.poll())
    assertTrue("enqueue() succeeds once", ref.enqueue())
    assertTrue("isEnqueued() after enqueue", ref.isEnqueued())
    assertFalse("enqueue() fails the second time", ref.enqueue())
    assertSame("queue holds the reference", ref, queue.poll())
    assertNull("queue holds only the reference", queue.poll())
    assertNull(ref.get())
    assertNotNull(referent)
  }

  @Test def enqueueAfterClearWhileOthersAreDropped(): Unit = {
    val queue = new ReferenceQueue[AnyRef]()
    val referent = new Object
    val ref = new PhantomReference[AnyRef](referent, queue)
    ref.clear()
    // Enough cleared references to make the registry drop them
    for (_ <- 0 until 1000)
      new PhantomReference[AnyRef](referent, queue).clear()
    assertNull("not enqueued by clear()", queue.poll())
    assertTrue("enqueue() after clear()", ref.enqueue())
    assertSame("queue holds the reference", ref, queue.poll())
    assertNull("queue holds only the reference", queue.poll())
  }

  @Test def enqueuedAfterReferentIsCollected(): Unit = {
    assumeTrue(
      "References are cleared only by Immix, Commix and Boehm",
      Platform.executingInJVM || Platform.isWeakReferenceSupported
    )
    assumeFalse(
      "Unreliable collection on Windows in the CI, see WeakReferenceTestOnJDK9",
      sys.env.contains("CI") && Platform.isWindows
    )
    val queue = new ReferenceQueue[AnyRef]()
    // Conservative stack scanning can retain some of the referents
    val refs = allocPhantomRefs(queue, 16)
    clobberStack()

    val enqueued = collectUntilEnqueued(queue, refs.size / 2)
    assertEquals("enqueued once", enqueued.size, enqueued.toSet.size)
    assertTrue("enqueued references", enqueued.forall(e => refs.contains(e)))
    enqueued.foreach { ref => assertNull("get() after enqueue", ref.get()) }
  }

  @Test def notEnqueuedWhileReferentIsReachable(): Unit = {
    assumeTrue(
      "References are cleared only by Immix, Commix and Boehm",
      Platform.executingInJVM || Platform.isWeakReferenceSupported
    )
    val queue = new ReferenceQueue[AnyRef]()
    val referent = new Object
    val ref = new PhantomReference[AnyRef](referent, queue)
    for (_ <- 0 until 3) collect()
    assertNull("reachable referent enqueued", queue.poll())
    Reference.reachabilityFence(referent)
    Reference.reachabilityFence(ref)
  }
}

object PhantomReferenceTestOnJDK9 {
  @noinline def allocPhantomRefs(
      queue: ReferenceQueue[AnyRef],
      count: Int
  ): List[PhantomReference[AnyRef]] =
    List.fill(count)(new PhantomReference[AnyRef](new Object, queue))

  // Overwrites stale stack slots that could keep referents alive
  def clobberStack(): Unit = Platform.clobberStack()

  // Allocates some garbage and collects
  def collect(): Unit = {
    locally {
      val _ = Seq.fill(1000)(new Object {})
    }
    System.gc()
  }

  /** Collects until `count` references were enqueued on `queue` or the timeout
   *  elapsed.
   */
  def collectEnqueued(
      queue: ReferenceQueue[AnyRef],
      count: Int,
      timeoutSeconds: Int
  ): List[Reference[_ <: AnyRef]] = {
    val deadline = System.nanoTime() + timeoutSeconds * 1000000000L
    var enqueued = List.empty[Reference[_ <: AnyRef]]
    while (enqueued.size < count && System.nanoTime() - deadline < 0) {
      collect()
      val ref = queue.remove(200)
      if (ref != null) enqueued ::= ref
    }
    enqueued
  }

  /** Collects until `count` references were enqueued on `queue`, fails after a
   *  minute.
   */
  def collectUntilEnqueued(
      queue: ReferenceQueue[AnyRef],
      count: Int
  ): List[Reference[_ <: AnyRef]] = {
    val enqueued = collectEnqueued(queue, count, timeoutSeconds = 60)
    if (enqueued.size < count)
      fail(s"only ${enqueued.size} of $count references enqueued")
    enqueued
  }
}
