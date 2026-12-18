package org.scalanative.testsuite.javalib.util.concurrent
package atomic

import java.util.concurrent.atomic.{
  AtomicIntegerFieldUpdater, AtomicLongFieldUpdater, AtomicReferenceFieldUpdater
}

import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class AtomicFieldUpdaterNullTest {
  @volatile var intField: Int = 0
  @volatile var longField: Long = 0L
  @volatile var refField: String = null

  /** Updaters throw ClassCastException for a null receiver */
  @Test def nullReceiverThrowsClassCastException(): Unit = {
    val ints = AtomicIntegerFieldUpdater
      .newUpdater(classOf[AtomicFieldUpdaterNullTest], "intField")
    val longs = AtomicLongFieldUpdater
      .newUpdater(classOf[AtomicFieldUpdaterNullTest], "longField")
    val refs = AtomicReferenceFieldUpdater.newUpdater(
      classOf[AtomicFieldUpdaterNullTest],
      classOf[String],
      "refField"
    )
    assertThrows(classOf[ClassCastException], ints.get(null))
    assertThrows(classOf[ClassCastException], longs.get(null))
    assertThrows(classOf[ClassCastException], refs.get(null))
  }
}
