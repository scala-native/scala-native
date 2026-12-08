/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 * Other contributors include Andrew Wright, Jeffrey Hayes,
 * Pat Fisher, Mike Judd.
 */

package org.scalanative.testsuite.javalib.util.concurrent
package atomic

import java.util.concurrent.atomic.AtomicReferenceFieldUpdater

import org.junit.Assert._
import org.junit._

private[atomic] object AtomicReferenceFieldUpdaterItems {
  val zero = JSR166Test.itemFor(0)
  val one = JSR166Test.itemFor(1)
  val two = JSR166Test.itemFor(2)
  val three = JSR166Test.itemFor(3)
  val seven = JSR166Test.itemFor(7)
  val minusThree = JSR166Test.itemFor(-3)
  val minusFour = JSR166Test.itemFor(-4)
  val minusFive = JSR166Test.itemFor(-5)
  val minusTen = JSR166Test.itemFor(-10)
}

class AtomicReferenceFieldUpdaterTest extends JSR166Test {
  import AtomicReferenceFieldUpdaterItems._
  import JSR166Test.LONG_DELAY_MS

  @volatile var x: Item = null
  @volatile protected var protectedField: Item = null

  // Keep the unrelated-class fixture package-scoped.
  @volatile private[atomic] var packageAccessItem: Item = null

  def updaterForX =
    AtomicReferenceFieldUpdater.newUpdater(
      classOf[AtomicReferenceFieldUpdaterTest],
      classOf[Item],
      "x"
    )
  def updaterForProtectedField =
    AtomicReferenceFieldUpdater.newUpdater(
      classOf[AtomicReferenceFieldUpdaterTest],
      classOf[Item],
      "protectedField"
    )

  // Platform limitatios: following cases would not compile / would not be checked
  // Construction with non-existent field throws RuntimeException
  // @Test def testConstructor(): Unit = ???

  // construction with field not of given type throws IllegalArgumentException
  // @Test def testConstructor2(): Unit = ???

  // construction with non-volatile field throws IllegalArgumentException
  // @Test def testConstructor3(): Unit = ???

  // construction using private field from subclass throws RuntimeException
  // @Test def testPrivateFieldInSubclass(): Unit = ???

  // Constructor with non-reference field throws ClassCastException
  // @Test def testConstructor4(): Unit = ???

  /** construction from unrelated class; package access is allowed, private
   *  access is not
   */
  @Test def testUnrelatedClassAccess(): Unit = {
    new NonNestmates().checkPackageAccess(this)
    // Imposible to create
    // new NonNestmates().checkPrivateAccess(this)
  }

  /** get returns the last value set or assigned
   */
  @Test def testGetSet(): Unit = {
    val a = updaterForX
    x = one
    assertSame(one, a.get(this))
    a.set(this, two)
    assertSame(two, a.get(this))
    a.set(this, minusThree)
    assertSame(minusThree, a.get(this))
  }

  /** get returns the last value lazySet by same thread
   */
  @Test def testGetLazySet(): Unit = {
    val a = updaterForX
    x = one
    assertSame(one, a.get(this))
    a.lazySet(this, two)
    assertSame(two, a.get(this))
    a.lazySet(this, minusThree)
    assertSame(minusThree, a.get(this))
  }

  /** compareAndSet succeeds in changing value if same as expected else fails
   */
  @Test def testCompareAndSet(): Unit = {
    val a = updaterForX
    x = one
    assertTrue(a.compareAndSet(this, one, two))
    assertTrue(a.compareAndSet(this, two, minusFour))
    assertSame(minusFour, a.get(this))
    assertFalse(a.compareAndSet(this, minusFive, seven))
    assertNotSame(seven, a.get(this))
    assertTrue(a.compareAndSet(this, minusFour, seven))
    assertSame(seven, a.get(this))
  }

  /** compareAndSet succeeds in changing protected field value if same as
   *  expected else fails
   */
  @Test def testCompareAndSetProtectedInSubclass(): Unit = {
    new NonNestmates.AtomicReferenceFieldUpdaterTestSubclass()
      .checkCompareAndSetProtectedSub()
  }

  /** compareAndSet in one thread enables another waiting for value to succeed
   */
  @throws[Exception]
  @Test def testCompareAndSetInMultipleThreads(): Unit = {
    val self = this
    x = one
    val a = updaterForX
    val t = new Thread(new CheckedRunnable() {
      override def realRun(): Unit = {
        while (!a.compareAndSet(self, two, three)) Thread.`yield`()
      }
    })
    t.start()
    assertTrue(a.compareAndSet(this, one, two))
    t.join(LONG_DELAY_MS)
    assertFalse(t.isAlive)
    assertSame(three, a.get(this))
  }

  /** repeated weakCompareAndSet succeeds in changing value when same as
   *  expected
   */
  @Test def testWeakCompareAndSet(): Unit = {
    val a = updaterForX
    x = one
    while (!a.weakCompareAndSet(this, one, two)) ()
    while (!a.weakCompareAndSet(this, two, minusFour)) ()
    assertSame(minusFour, a.get(this))
    while (!a.weakCompareAndSet(this, minusFour, seven)) ()
    assertSame(seven, a.get(this))
  }

  /** getAndSet returns previous value and sets to given value
   */
  @Test def testGetAndSet(): Unit = {
    val a = updaterForX
    x = one
    assertSame(one, a.getAndSet(this, zero))
    assertSame(zero, a.getAndSet(this, minusTen))
    assertSame(minusTen, a.getAndSet(this, one))
  }
}
