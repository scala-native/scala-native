package org.scalanative.testsuite.javalib.lang

import org.junit.{Before, Test}

/* Native only: the JDK keeps ClassValue tables in the Class, so a value that
 * refers to its ClassValue stays reachable there.
 */
class ClassValueSelfReferenceTest {
  import ClassValueReachabilityTest._

  @Before def requiresWeakReferences(): Unit = assumeCollectable()

  // Conservative scanning can retain one of the cycles, a leak retains all
  @Test def valueReferringToItsClassValueDiesWithIt(): Unit =
    assertAnyCollected(
      Seq.fill(8)(onOtherThread(weakValueOf(new SelfReferring)))
    )
}
