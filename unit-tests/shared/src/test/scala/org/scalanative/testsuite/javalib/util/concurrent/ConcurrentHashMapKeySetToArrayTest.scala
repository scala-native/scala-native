/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

// Ported 2026-12-04 from the public-domain JSR-166 TCK:
// src/test/tck/ConcurrentHashMap8Test.java, CVS 1.39.
package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.ConcurrentHashMap

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.Platform

class ConcurrentHashMapKeySetToArrayTest {
  @Test def testToArray2(): Unit = {
    val size = 20
    val sentinel = new Item(42)
    val empty = ConcurrentHashMap.newKeySet[Item]()
    val noSlots = new Array[Item](0)

    assertSame(noSlots, empty.toArray(noSlots))

    val oversizedForEmpty = Array.fill(size / 2)(sentinel)
    assertSame(oversizedForEmpty, empty.toArray(oversizedForEmpty))
    assertNull(oversizedForEmpty(0))
    for (i <- 1 until oversizedForEmpty.length)
      assertSame(sentinel, oversizedForEmpty(i))

    val elements = Array.tabulate(size)(i => new Item(i))
    val full = ConcurrentHashMap.newKeySet[Item]()
    elements.foreach(e => assertTrue(full.add(e)))

    val undersized = Array.fill(size / 2)(sentinel)
    val allocated = full.toArray(undersized)
    assertNotSame(undersized, allocated)
    assertMembers(elements, allocated)
    undersized.foreach(e => assertSame(sentinel, e))
    // Native cannot distinguish reference-array component types yet (#4845).
    if (Platform.executingInJVM)
      assertSame(classOf[Array[Item]], allocated.getClass())

    val exact = Array.fill(size)(sentinel)
    val reused = full.toArray(exact)
    assertSame(exact, reused)
    assertMembers(elements, reused)
  }

  private def assertMembers(
      expected: Array[Item],
      actual: Array[Item]
  ): Unit = {
    assertEquals(expected.length, actual.length)
    expected.foreach(e => assertTrue(actual.exists(_ eq e)))
  }
}
