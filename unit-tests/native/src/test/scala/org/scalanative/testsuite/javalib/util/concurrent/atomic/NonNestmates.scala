/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 * Other contributors include Andrew Wright, Jeffrey Hayes,
 * Pat Fisher, Mike Judd.
 */

// Uses custom Scala Native intrinsic based field updaters instead of reflection based used in JVM

package org.scalanative.testsuite.javalib.util.concurrent
package atomic

import java.util.concurrent.atomic._

import org.junit.Assert._

/** This source file contains test code deliberately not contained in the same
 *  source file as the tests that use them, to avoid making them nestmates,
 *  which affects accessibility rules (see JEP 181).
 */
object NonNestmates {
  class AtomicIntegerFieldUpdaterTestSubclass
      extends AtomicIntegerFieldUpdaterTest {
    // Impossible to test
    // Intrinsic based field updater does not allow to access private fields at compile time
    // In JVM it fails at runtime
    // def checkPrivateAccess(): Unit = ???

    def checkCompareAndSetProtectedSub(): Unit = {
      val a = AtomicIntegerFieldUpdater.newUpdater(
        classOf[AtomicIntegerFieldUpdaterTest],
        "protectedField"
      )
      this.protectedField = 1
      assertTrue(a.compareAndSet(this, 1, 2))
      assertTrue(a.compareAndSet(this, 2, -4))
      assertEquals(-4, a.get(this))
      assertFalse(a.compareAndSet(this, -5, 7))
      assertEquals(-4, a.get(this))
      assertTrue(a.compareAndSet(this, -4, 7))
      assertEquals(7, a.get(this))
    }
  }

  class AtomicLongFieldUpdaterTestSubclass extends AtomicLongFieldUpdaterTest {
    // Impossible, see AtomicIntFieldUpdaterTestSubclass
    // def checkPrivateAccess(): Unit = ???
    def checkCompareAndSetProtectedSub(): Unit = {
      val a = AtomicLongFieldUpdater.newUpdater(
        classOf[AtomicLongFieldUpdaterTest],
        "protectedField"
      )
      this.protectedField = 1
      assertTrue(a.compareAndSet(this, 1, 2))
      assertTrue(a.compareAndSet(this, 2, -4))
      assertEquals(-4, a.get(this))
      assertFalse(a.compareAndSet(this, -5, 7))
      assertEquals(-4, a.get(this))
      assertTrue(a.compareAndSet(this, -4, 7))
      assertEquals(7, a.get(this))
    }
  }
  class AtomicReferenceFieldUpdaterTestSubclass
      extends AtomicReferenceFieldUpdaterTest {
    // Impossible, see AtomicIntFieldUpdaterTestSubclass
    // def checkPrivateAccess(): Unit = ???
    def checkCompareAndSetProtectedSub(): Unit = {
      import AtomicReferenceFieldUpdaterItems._

      val a = AtomicReferenceFieldUpdater.newUpdater(
        classOf[AtomicReferenceFieldUpdaterTest],
        classOf[Item],
        "protectedField"
      )
      this.protectedField = one
      assertTrue(a.compareAndSet(this, one, two))
      assertTrue(a.compareAndSet(this, two, minusFour))
      assertSame(minusFour, a.get(this))
      assertFalse(a.compareAndSet(this, minusFive, seven))
      assertNotSame(seven, a.get(this))
      assertTrue(a.compareAndSet(this, minusFour, seven))
      assertSame(seven, a.get(this))
    }
  }
}

class NonNestmates {
  def checkPackageAccess(obj: AtomicIntegerFieldUpdaterTest): Unit = {
    obj.x = 72
    val a = AtomicIntegerFieldUpdater.newUpdater(
      classOf[AtomicIntegerFieldUpdaterTest],
      "x"
    )
    assertEquals(72, a.get(obj))
    assertTrue(a.compareAndSet(obj, 72, 73))
    assertEquals(73, a.get(obj))
  }
  def checkPackageAccess(obj: AtomicLongFieldUpdaterTest): Unit = {
    obj.x = 72L
    val a = obj.updaterForX
    assertEquals(72L, a.get(obj))
    assertTrue(a.compareAndSet(obj, 72L, 73L))
    assertEquals(73L, a.get(obj))
  }
  def checkPackageAccess(obj: AtomicReferenceFieldUpdaterTest): Unit = {
    val one = new Item(1)
    val two = new Item(2)
    obj.packageAccessItem = one
    val a = AtomicReferenceFieldUpdater.newUpdater(
      classOf[AtomicReferenceFieldUpdaterTest],
      classOf[Item],
      "packageAccessItem"
    )
    assertSame(one, a.get(obj))
    assertTrue(a.compareAndSet(obj, one, two))
    assertSame(two, a.get(obj))
  }

  // Impossible to test, would not compile
  // def checkPrivateAccess(obj: AtomicIntegerFieldUpdaterTest): Unit = ???
  // def checkPrivateAccess(obj: AtomicLongFieldUpdaterTest): Unit = ???
  // def checkPrivateAccess(obj: AtomicReferenceFieldUpdaterTest): Unit = ???
}
