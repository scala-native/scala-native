/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 * Other contributors include Andrew Wright, Jeffrey Hayes,
 * Pat Fisher, Mike Judd.
 */

package org.scalanative.testsuite.javalib.util.concurrent
package atomic

import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

import org.junit.Assert._
import org.junit.Test

class AtomicReferenceTckTest {
  private val one = Integer.valueOf(1)
  private val two = Integer.valueOf(2)

  /** constructor initializes to the given value
   */
  @Test def testConstructor(): Unit = {
    val initial = new Item(1)
    val ai = new AtomicReference[Item](initial)
    assertSame(initial, ai.get())
  }

  /** default constructed initializes to null
   */
  @Test def testConstructor2(): Unit = {
    val ai = new AtomicReference[Integer]()
    assertNull(ai.get())
  }

  /** get returns the last value set
   */
  @Test def testGetSet(): Unit = {
    val initial = new Item(1)
    val next = new Item(2)
    val minusThree = new Item(-3)
    val ai = new AtomicReference[Item](initial)
    assertSame(initial, ai.get())
    ai.set(next)
    assertSame(next, ai.get())
    ai.set(minusThree)
    assertSame(minusThree, ai.get())
  }

  /** get returns the last value lazySet in same thread
   */
  @Test def testGetLazySet(): Unit = {
    val minusThree = Integer.valueOf(-3)
    val ai = new AtomicReference[Integer](one)
    assertSame(one, ai.get())
    ai.lazySet(two)
    assertSame(two, ai.get())
    ai.lazySet(minusThree)
    assertSame(minusThree, ai.get())
  }

  /** compareAndSet succeeds if the expected reference matches
   */
  @Test def testCompareAndSet(): Unit = {
    val initial = new Item(1)
    val next = new Item(2)
    val minusFour = new Item(-4)
    val minusFive = new Item(-5)
    val seven = new Item(7)
    val ai = new AtomicReference[Item](initial)
    assertTrue(ai.compareAndSet(initial, next))
    assertTrue(ai.compareAndSet(next, minusFour))
    assertSame(minusFour, ai.get())
    assertFalse(ai.compareAndSet(minusFive, seven))
    assertSame(minusFour, ai.get())
    assertTrue(ai.compareAndSet(minusFour, seven))
    assertSame(seven, ai.get())
  }

  /** repeated weakCompareAndSet succeeds in changing value when equal to
   *  expected
   */
  @deprecated @Test def testWeakCompareAndSet(): Unit = {
    val minusFour = Integer.valueOf(-4)
    val seven = Integer.valueOf(7)
    val ai = new AtomicReference[Integer](one)
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10L)

    def weakSet(expected: Integer, replacement: Integer): Unit = {
      var changed = ai.weakCompareAndSet(expected, replacement)
      while (!changed && deadline - System.nanoTime() > 0L)
        changed = ai.weakCompareAndSet(expected, replacement)
      assertTrue("weakCompareAndSet did not succeed before deadline", changed)
    }

    weakSet(one, two)
    weakSet(two, minusFour)
    assertSame(minusFour, ai.get())
    weakSet(minusFour, seven)
    assertSame(seven, ai.get())
  }

  /** getAndSet returns previous value and sets to given value
   */
  @Test def testGetAndSet(): Unit = {
    val zero = Integer.valueOf(0)
    val minusTen = Integer.valueOf(-10)
    val ai = new AtomicReference[Integer](one)
    assertSame(one, ai.getAndSet(zero))
    assertSame(zero, ai.getAndSet(minusTen))
    assertSame(minusTen, ai.getAndSet(one))
    assertSame(one, ai.get())
  }

  /** toString returns current value.
   */
  @Test def testToString(): Unit = {
    val ai = new AtomicReference[Integer](one)
    assertEquals("1", ai.toString())
    ai.set(two)
    assertEquals("2", ai.toString())
  }
}
