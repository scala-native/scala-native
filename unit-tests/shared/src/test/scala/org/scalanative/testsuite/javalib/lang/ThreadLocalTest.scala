/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 * Other contributors include Andrew Wright, Jeffrey Hayes,
 * Pat Fisher, Mike Judd.
 */
package org.scalanative.testsuite.javalib.lang

import org.junit.Assert._
import org.junit.{BeforeClass, Ignore, Test}

import org.scalanative.testsuite.javalib.util.concurrent.{Item, JSR166Test}

import scala.scalanative.junit.utils.AssumesHelper

import JSR166Test._

object ThreadLocalTest {
  val tl = new ThreadLocal[Item]() {
    override def initialValue: Item = itemFor(1)
  }
  val itl = new InheritableThreadLocal[Item]() {
    override def initialValue: Item = itemFor(0)
    override def childValue(parentValue: Item): Item =
      new Item(parentValue.intValue + 1)
  }
}
class ThreadLocalTest extends JSR166Test {
  import ThreadLocalTest._

  /** remove causes next access to return initial value
   */
  @Test def testRemove(): Unit = {
    assertSame(ThreadLocalTest.tl.get, itemFor(1))
    ThreadLocalTest.tl.set(itemFor(2))
    assertSame(ThreadLocalTest.tl.get, itemFor(2))
    ThreadLocalTest.tl.remove()
    assertSame(ThreadLocalTest.tl.get, itemFor(1))
  }

  /** remove in InheritableThreadLocal causes next access to return initial
   *  value
   */
  @Test def testRemoveITL(): Unit = {
    assertSame(ThreadLocalTest.itl.get, itemFor(0))
    ThreadLocalTest.itl.set(itemFor(2))
    assertSame(ThreadLocalTest.itl.get, itemFor(2))
    ThreadLocalTest.itl.remove()
    assertSame(ThreadLocalTest.itl.get, itemFor(0))
  }

  private class ITLThread(val x: Array[Int]) extends Thread {
    override def run(): Unit = {
      var child: ITLThread = null
      if (ThreadLocalTest.itl.get.intValue < x.length - 1) {
        child = new ITLThread(x)
        child.start()
      }
      Thread.`yield`()
      val threadId = ThreadLocalTest.itl.get.intValue
      for (j <- 0 until threadId) {
        x(threadId) += 1
        Thread.`yield`()
      }
      if (child != null) { // Wait for child (if any)
        try child.join()
        catch { case e: InterruptedException => threadUnexpectedException(e) }
      }
    }
  }

  /** InheritableThreadLocal propagates generic values.
   */
  @Test def testGenericITL(): Unit = {
    val threadCount = 10
    val x = new Array[Int](threadCount)
    val progenitor = new ITLThread(x)
    progenitor.start()
    progenitor.join()
    for (i <- 0 until threadCount) { assertEquals(i, x(i)) }
  }

  @Test def issue3956(): Unit = {
    // Ensure ThreadLocal values table can grow over the initial size of 16 entries
    0.until(1024).foreach { _ =>
      val tl = new ThreadLocal[String]() {
        override def initialValue: String = "foo"
      }
      assertSame(tl.get(), "foo")
    }
  }
}
