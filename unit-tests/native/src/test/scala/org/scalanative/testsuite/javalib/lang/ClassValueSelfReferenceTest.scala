package org.scalanative.testsuite.javalib.lang

import org.junit.{Before, Test}

/* Native only: the JDK keeps ClassValue tables in the Class, so a value that
 * refers to its ClassValue stays reachable there.
 */
class ClassValueSelfReferenceTest {
  import ClassValueReachabilityTest._

  @Before def requiresWeakReferences(): Unit = assumeCollectable()

  @Test def valueReferringToItsClassValueDiesWithIt(): Unit =
    assertCollected(onOtherThread(weakValueOf(new SelfReferring)))
}
