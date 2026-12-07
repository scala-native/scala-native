/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 * Other contributors include Andrew Wright, Jeffrey Hayes,
 * Pat Fisher, Mike Judd.
 *
 * Ported from the JSR-166 TCK LinkedListTest.java (CVS r1.52) on 2026-12-06.
 */

package org.scalanative.testsuite.javalib.util

import java.util.LinkedList

import org.junit.Test

import org.scalanative.testsuite.javalib.util.concurrent.Item
import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class LinkedListJSR166Test {

  /** addAll with too large an index throws IOOBE
   */
  @Test def testAddAll2_IndexOutOfBoundsException(): Unit = {
    val l = new LinkedList[Item]()
    l.add(new Item(0))
    val m = new LinkedList[Item]()
    m.add(new Item(1))
    val _ = assertThrows(classOf[IndexOutOfBoundsException], l.addAll(4, m))
  }

  /** addAll with negative index throws IOOBE
   */
  @Test def testAddAll4_BadIndex(): Unit = {
    val l = new LinkedList[Item]()
    l.add(new Item(0))
    val m = new LinkedList[Item]()
    m.add(new Item(1))
    val _ = assertThrows(classOf[IndexOutOfBoundsException], l.addAll(-1, m))
  }
}
