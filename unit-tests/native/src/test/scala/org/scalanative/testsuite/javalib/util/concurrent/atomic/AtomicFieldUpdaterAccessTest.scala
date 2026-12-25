/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 * Other contributors include Andrew Wright, Jeffrey Hayes,
 * Pat Fisher, Mike Judd.
 */

package org.scalanative.testsuite.javalib.util.concurrent
package atomic

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

import scala.scalanative.runtime.{AtomicFieldUpdater, Intrinsics, fromRawPtr}
import scala.scalanative.unsafe.Ptr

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

  /** Legacy Function1 factory overloads remain functional for binary compat */
  @Test def testLegacyFunction1FactoryOverloads(): Unit = {
    import AtomicFieldUpdaterAccessTest.LegacyBox
    val intBinding: AnyRef => Ptr[Int] = obj =>
      fromRawPtr[Int](
        Intrinsics.classFieldRawPtr(obj.asInstanceOf[LegacyBox], "i")
      )
    val longBinding: AnyRef => Ptr[Long] = obj =>
      fromRawPtr[Long](
        Intrinsics.classFieldRawPtr(obj.asInstanceOf[LegacyBox], "l")
      )
    val refBinding: AnyRef => Ptr[String] = obj =>
      fromRawPtr[String](
        Intrinsics.classFieldRawPtr(obj.asInstanceOf[LegacyBox], "r")
      )
    val ints =
      AtomicFieldUpdater.createIntegerFieldUpdater[LegacyBox](intBinding)
    val longs =
      AtomicFieldUpdater.createLongFieldUpdater[LegacyBox](longBinding)
    val refs = AtomicFieldUpdater
      .createReferenceFieldUpdater[LegacyBox, String](refBinding)
    val box = new LegacyBox
    assertTrue(ints.compareAndSet(box, 1, 10))
    assertEquals(10, ints.get(box))
    assertTrue(longs.compareAndSet(box, 2L, 20L))
    assertEquals(20L, longs.get(box))
    assertTrue(refs.compareAndSet(box, "a", "b"))
    assertEquals("b", refs.get(box))
    assertThrows(classOf[ClassCastException], ints.get(null))
    assertThrows(classOf[ClassCastException], longs.get(null))
    assertThrows(classOf[ClassCastException], refs.get(null))
  }
}

object AtomicFieldUpdaterAccessTest {
  final class LegacyBox {
    @volatile var i: Int = 1
    @volatile var l: Long = 2L
    @volatile var r: String = "a"
  }
}
