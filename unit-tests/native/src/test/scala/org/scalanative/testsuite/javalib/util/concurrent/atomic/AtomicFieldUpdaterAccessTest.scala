/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 * Other contributors include Andrew Wright, Jeffrey Hayes,
 * Pat Fisher, Mike Judd.
 */

package org.scalanative.testsuite.javalib.util.concurrent
package atomic

import org.junit.Test

/* Updaters created outside the class declaring the field. On the JVM a Scala
 * field is always private in bytecode, so the reflective updaters reject
 * these callers; the Scala Native intrinsics follow Scala access rules.
 */
class AtomicFieldUpdaterAccessTest {

  /** construction from unrelated class; package access is allowed */
  @Test def testIntegerUnrelatedClassAccess(): Unit =
    new NonNestmates().checkPackageAccess(new AtomicIntegerFieldUpdaterTest)

  @Test def testLongUnrelatedClassAccess(): Unit =
    new NonNestmates().checkPackageAccess(new AtomicLongFieldUpdaterTest)

  @Test def testReferenceUnrelatedClassAccess(): Unit =
    new NonNestmates().checkPackageAccess(new AtomicReferenceFieldUpdaterTest)

  /** compareAndSet in subclass succeeds in changing protected field value */
  @Test def testIntegerCompareAndSetProtectedInSubclass(): Unit =
    new NonNestmates.AtomicIntegerFieldUpdaterTestSubclass()
      .checkCompareAndSetProtectedSub()

  @Test def testLongCompareAndSetProtectedInSubclass(): Unit =
    new NonNestmates.AtomicLongFieldUpdaterTestSubclass()
      .checkCompareAndSetProtectedSub()

  @Test def testReferenceCompareAndSetProtectedInSubclass(): Unit =
    new NonNestmates.AtomicReferenceFieldUpdaterTestSubclass()
      .checkCompareAndSetProtectedSub()
}
