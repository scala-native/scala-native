/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

// Ported from JSR-166 CVS EntryTest.java r1.12.
package org.scalanative.testsuite.javalib.util

import java.util.AbstractMap.{SimpleEntry, SimpleImmutableEntry}

import org.junit.Assert._
import org.junit.Test

class EntryTest {
  private val k1 = "1"
  private val v1 = "a"
  private val k2 = "2"
  private val v2 = "b"

  /** A new mutable entry holds the supplied key and value. */
  @Test def testConstructor1(): Unit = {
    val entry = new SimpleEntry(k1, v1)
    assertEquals(k1, entry.getKey())
    assertEquals(v1, entry.getValue())
  }

  /** A new immutable entry holds the supplied key and value. */
  @Test def testConstructor2(): Unit = {
    val entry = new SimpleImmutableEntry(k1, v1)
    assertEquals(k1, entry.getKey())
    assertEquals(v1, entry.getValue())
  }

  /** A mutable entry copied from an entry holds its key and value. */
  @Test def testConstructor3(): Unit = {
    val original = new SimpleEntry(k1, v1)
    val entry = new SimpleEntry[String, String](original)
    assertEquals(k1, entry.getKey())
    assertEquals(v1, entry.getValue())
  }

  /** An immutable entry copied from an entry holds its key and value. */
  @Test def testConstructor4(): Unit = {
    val original = new SimpleImmutableEntry(k1, v1)
    val entry = new SimpleImmutableEntry[String, String](original)
    assertEquals(k1, entry.getKey())
    assertEquals(v1, entry.getValue())
  }

  /** Entries with the same key and value are equal and have the same hash. */
  @Test def testEquals(): Unit = {
    val mutable = new SimpleEntry(k1, v1)
    val mutableCopy = new SimpleEntry[String, String](mutable)
    val immutable = new SimpleImmutableEntry(k1, v1)
    val immutableCopy = new SimpleImmutableEntry[String, String](immutable)
    assertEquals(mutable, mutableCopy)
    assertEquals(mutable.hashCode(), mutableCopy.hashCode())
    assertEquals(immutable, immutableCopy)
    assertEquals(immutable.hashCode(), immutableCopy.hashCode())
    assertEquals(mutable, immutable)
    assertEquals(mutable.hashCode(), immutable.hashCode())
    assertEquals(mutableCopy, immutableCopy)
    assertEquals(mutableCopy.hashCode(), immutableCopy.hashCode())
  }

  /** Entries with different key-value pairs are not equal.
   */
  @Test def testNotEquals(): Unit = {
    val mutable = new SimpleEntry(k1, v1)
    assertFalse(mutable.equals(new SimpleEntry(k2, v1)))
    assertFalse(mutable.equals(new SimpleEntry(k1, v2)))
    assertFalse(mutable.equals(new SimpleEntry(k2, v2)))

    val immutable = new SimpleImmutableEntry(k1, v1)
    assertFalse(immutable.equals(new SimpleImmutableEntry(k2, v1)))
    assertFalse(immutable.equals(new SimpleImmutableEntry(k1, v2)))
    assertFalse(immutable.equals(new SimpleImmutableEntry(k2, v2)))
  }

  /** getValue returns the last setValue for SimpleEntry.
   */
  @Test def testSetValue1(): Unit = {
    val original = new SimpleEntry(k1, v1)
    val copy = new SimpleEntry[String, String](original)
    assertEquals(k1, copy.getKey())
    assertEquals(v1, copy.getValue())
    val _ = copy.setValue(k2)
    assertEquals(k2, copy.getValue())
    assertFalse(original.equals(copy))
  }

  /** setValue for SimpleImmutableEntry throws UnsupportedOperationException.
   */
  @Test def testSetValue2(): Unit = {
    val original = new SimpleImmutableEntry(k1, v1)
    val copy = new SimpleImmutableEntry[String, String](original)
    assertEquals(k1, copy.getKey())
    assertEquals(v1, copy.getValue())
    assertThrows(
      classOf[UnsupportedOperationException],
      () => {
        val _ = copy.setValue(k2)
      }
    )
  }
}
