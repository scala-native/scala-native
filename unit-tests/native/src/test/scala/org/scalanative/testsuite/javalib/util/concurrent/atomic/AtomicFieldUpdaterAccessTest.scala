/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 * Other contributors include Andrew Wright, Jeffrey Hayes,
 * Pat Fisher, Mike Judd.
 */

package org.scalanative.testsuite.javalib.util.concurrent
package atomic

import java.util.concurrent.atomic.{
  AtomicIntegerFieldUpdater, AtomicLongFieldUpdater, AtomicReferenceFieldUpdater
}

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

  /** Object and wildcard array updaters of fields declared with other types */
  @Test def testReferenceFieldsReadAsDeclaredClass(): Unit = {
    import AtomicFieldUpdaterAccessTest.ErasedBox
    val box = new ErasedBox[String]
    val anys = AtomicReferenceFieldUpdater.newUpdater(
      classOf[ErasedBox[_]],
      classOf[AnyRef],
      "any"
    )
    val boxed = Integer.valueOf(1)
    assertTrue(anys.compareAndSet(box, null, boxed))
    assertSame(boxed, anys.getAndSet(box, "next"))
    assertEquals("next", box.any)

    val arrays = AtomicReferenceFieldUpdater.newUpdater(
      classOf[ErasedBox[_]],
      classOf[Array[Array[Option[_]]]],
      "nested"
    )
    val nested = Array(Array[Option[String]](Some("a")))
    box.nested = nested
    assertSame(nested, arrays.getAndSet(box, null))
    assertNull(box.nested)
  }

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
    val wrong: AnyRef = "notALegacyBox"
    assertThrows(
      classOf[ClassCastException],
      ints.asInstanceOf[AtomicIntegerFieldUpdater[AnyRef]].get(wrong)
    )
    assertThrows(
      classOf[ClassCastException],
      longs.asInstanceOf[AtomicLongFieldUpdater[AnyRef]].get(wrong)
    )
    assertThrows(
      classOf[ClassCastException],
      refs
        .asInstanceOf[AtomicReferenceFieldUpdater[AnyRef, String]]
        .get(wrong)
    )
  }

  /** FieldBinding updaters validate wrong-class/null receivers and wrap RMW */
  @Test def testWrongReceiverTypeAndAtomicRmwOverflow(): Unit = {
    import AtomicFieldUpdaterAccessTest.{GenericCell, LegacyBox}
    val ints = AtomicIntegerFieldUpdater.newUpdater(classOf[LegacyBox], "i")
    val longs = AtomicLongFieldUpdater.newUpdater(classOf[LegacyBox], "l")
    val refs = AtomicReferenceFieldUpdater.newUpdater(
      classOf[LegacyBox],
      classOf[String],
      "r"
    )
    val rawInts = ints.asInstanceOf[AtomicIntegerFieldUpdater[AnyRef]]
    val rawLongs = longs.asInstanceOf[AtomicLongFieldUpdater[AnyRef]]
    val rawRefs = refs.asInstanceOf[AtomicReferenceFieldUpdater[AnyRef, String]]
    val wrong: AnyRef = "notALegacyBox"

    for (target <- Seq[AnyRef](null, wrong)) {
      assertThrows(classOf[ClassCastException], rawInts.get(target))
      assertThrows(classOf[ClassCastException], rawInts.set(target, 1))
      assertThrows(classOf[ClassCastException], rawInts.lazySet(target, 1))
      assertThrows(
        classOf[ClassCastException],
        rawInts.compareAndSet(target, 1, 2)
      )
      assertThrows(
        classOf[ClassCastException],
        rawInts.weakCompareAndSet(target, 1, 2)
      )
      assertThrows(classOf[ClassCastException], rawInts.getAndSet(target, 2))
      assertThrows(classOf[ClassCastException], rawInts.getAndAdd(target, 2))
      assertThrows(classOf[ClassCastException], rawInts.addAndGet(target, 2))
      assertThrows(classOf[ClassCastException], rawInts.getAndIncrement(target))
      assertThrows(classOf[ClassCastException], rawInts.incrementAndGet(target))
      assertThrows(classOf[ClassCastException], rawInts.getAndDecrement(target))
      assertThrows(classOf[ClassCastException], rawInts.decrementAndGet(target))

      assertThrows(classOf[ClassCastException], rawLongs.get(target))
      assertThrows(classOf[ClassCastException], rawLongs.set(target, 1L))
      assertThrows(classOf[ClassCastException], rawLongs.lazySet(target, 1L))
      assertThrows(
        classOf[ClassCastException],
        rawLongs.compareAndSet(target, 1L, 2L)
      )
      assertThrows(
        classOf[ClassCastException],
        rawLongs.weakCompareAndSet(target, 1L, 2L)
      )
      assertThrows(classOf[ClassCastException], rawLongs.getAndSet(target, 2L))
      assertThrows(classOf[ClassCastException], rawLongs.getAndAdd(target, 2L))
      assertThrows(classOf[ClassCastException], rawLongs.addAndGet(target, 2L))
      assertThrows(
        classOf[ClassCastException],
        rawLongs.getAndIncrement(target)
      )
      assertThrows(
        classOf[ClassCastException],
        rawLongs.incrementAndGet(target)
      )
      assertThrows(
        classOf[ClassCastException],
        rawLongs.getAndDecrement(target)
      )
      assertThrows(
        classOf[ClassCastException],
        rawLongs.decrementAndGet(target)
      )

      assertThrows(classOf[ClassCastException], rawRefs.get(target))
      assertThrows(classOf[ClassCastException], rawRefs.set(target, "x"))
      assertThrows(classOf[ClassCastException], rawRefs.lazySet(target, "x"))
      assertThrows(
        classOf[ClassCastException],
        rawRefs.compareAndSet(target, "a", "x")
      )
      assertThrows(
        classOf[ClassCastException],
        rawRefs.weakCompareAndSet(target, "a", "x")
      )
      assertThrows(classOf[ClassCastException], rawRefs.getAndSet(target, "x"))
    }

    val box = new LegacyBox
    ints.set(box, Int.MaxValue)
    assertEquals(Int.MinValue, ints.incrementAndGet(box))
    assertEquals(Int.MaxValue, ints.decrementAndGet(box))
    assertEquals(Int.MaxValue, ints.getAndIncrement(box))
    assertEquals(Int.MinValue, ints.getAndDecrement(box))
    assertEquals(Int.MaxValue, ints.get(box))

    longs.set(box, Long.MaxValue)
    assertEquals(Long.MinValue, longs.incrementAndGet(box))
    assertEquals(Long.MaxValue, longs.decrementAndGet(box))
    assertEquals(Long.MaxValue, longs.getAndIncrement(box))
    assertEquals(Long.MinValue, longs.getAndDecrement(box))
    assertEquals(Long.MaxValue, longs.get(box))

    val cell = new GenericCell[String]("init")
    val elemU = GenericCell.elemUpdater[String]
    assertEquals("init", elemU.getAndSet(cell, "next"))
    assertEquals("next", elemU.get(cell))
  }

  /** Non-trivial getClass class-token arguments run once in order and NPE on
   *  null
   */
  @Test def testGetClassTokenSideEffectsAndNullEvaluation(): Unit = {
    import AtomicFieldUpdaterAccessTest.LegacyBox
    val trace = scala.collection.mutable.ArrayBuffer.empty[String]
    def nextTarget(): LegacyBox = {
      trace += "target"
      new LegacyBox
    }
    def nextValue(): String = {
      trace += "value"
      "sample"
    }
    val refs = AtomicReferenceFieldUpdater.newUpdater(
      nextTarget().getClass.asInstanceOf[Class[LegacyBox]],
      nextValue().getClass.asInstanceOf[Class[String]],
      "r"
    )
    assertEquals(Seq("target", "value"), trace.toSeq)
    val box = new LegacyBox
    assertEquals("a", refs.getAndSet(box, "updated"))
    assertEquals("updated", refs.get(box))

    val wildcardRefs = AtomicReferenceFieldUpdater.newUpdater(
      nextTarget().getClass.asInstanceOf[Class[LegacyBox]],
      nextValue().getClass,
      "r"
    )
    assertEquals(Seq("target", "value", "target", "value"), trace.toSeq)
    assertEquals("updated", wildcardRefs.get(box))

    trace.clear()
    def nullTarget(): LegacyBox = {
      trace += "nullTarget"
      null
    }
    def unreachableValue(): String = {
      trace += "unreachableValue"
      ""
    }
    assertThrows(
      classOf[NullPointerException], {
        AtomicReferenceFieldUpdater.newUpdater(
          nullTarget().getClass.asInstanceOf[Class[LegacyBox]],
          unreachableValue().getClass,
          "r"
        )
        ()
      }
    )
    assertEquals(Seq("nullTarget"), trace.toSeq)

    trace.clear()
    def nullValue(): String = {
      trace += "nullValue"
      null
    }
    assertThrows(
      classOf[NullPointerException], {
        AtomicReferenceFieldUpdater.newUpdater(
          nextTarget().getClass.asInstanceOf[Class[LegacyBox]],
          nullValue().getClass,
          "r"
        )
        ()
      }
    )
    assertEquals(Seq("target", "nullValue"), trace.toSeq)
  }
}

object AtomicFieldUpdaterAccessTest {
  final class LegacyBox {
    @volatile var i: Int = 1
    @volatile var l: Long = 2L
    @volatile var r: String = "a"
  }

  final class ErasedBox[A] {
    @volatile var any: Any = null
    @volatile var nested: Array[Array[Option[A]]] = null
  }

  final class GenericCell[A <: AnyRef](@volatile var elem: A)
  object GenericCell {
    def elemUpdater[A <: AnyRef]
        : AtomicReferenceFieldUpdater[GenericCell[A], A] =
      AtomicReferenceFieldUpdater.newUpdater(
        classOf[GenericCell[_]].asInstanceOf[Class[GenericCell[A]]],
        classOf[AnyRef].asInstanceOf[Class[A]],
        "elem"
      )
  }
}
