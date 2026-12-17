package org.scalanative.testsuite.javalib.lang

import java.lang.ref.WeakReference

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{Before, Test}

import org.scalanative.testsuite.utils.Platform

class ClassValueReachabilityTest {
  import ClassValueReachabilityTest._

  @Before def requiresWeakReferences(): Unit = assumeCollectable()

  @Test def valueLivesAsLongAsItsClassValue(): Unit = {
    val classValue = new Plain
    val value = onOtherThread(weakValueOf(classValue))

    collect()
    collect()
    assertNotNull(value.get())
    assertSame(value.get(), classValue.get(classOf[String]))
  }

  @Test def removedValueIsReleased(): Unit = {
    val classValue = new Plain
    val value = onOtherThread {
      val ref = weakValueOf(classValue)
      classValue.remove(classOf[String])
      ref
    }

    assertCollected(value)
    assertNotNull(classValue.get(classOf[String]))
  }
}

object ClassValueReachabilityTest {
  def assumeCollectable(): Unit = {
    assumeTrue(
      "requires a GC with weak references",
      Platform.isWeakReferenceSupported
    )
    // Objects are created on threads that exit, so no stack retains them
    assumeTrue(
      "requires multithreading",
      Platform.isMultithreadingEnabled
    )
    // Conservative scanning can retain any object on some platforms
    assumeTrue(
      "unreachable objects are not reliably collected",
      isCollected(onOtherThread(new WeakReference(new Object)))
    )
  }

  class Plain extends ClassValue[AnyRef] {
    protected def computeValue(cls: Class[_]): AnyRef = new Object
  }

  class SelfReferring extends ClassValue[AnyRef] {
    protected def computeValue(cls: Class[_]): AnyRef = new Holder(this)
  }

  class Holder(val owner: ClassValue[AnyRef])

  @noinline def weakValueOf(
      classValue: ClassValue[AnyRef]
  ): WeakReference[AnyRef] =
    new WeakReference(classValue.get(classOf[String]))

  def onOtherThread[T <: AnyRef](compute: => T): T = {
    var result: T = null.asInstanceOf[T]
    val thread = new Thread(() => result = compute)
    thread.start()
    thread.join()
    result
  }

  @noinline private def isCleared(ref: WeakReference[AnyRef]): Boolean =
    ref.get() eq null

  @noinline private def collect(): Unit = {
    Seq.fill(1000)(new Array[Byte](64))
    System.gc()
    Thread.sleep(10)
  }

  private def isAnyCollected(refs: Seq[WeakReference[AnyRef]]): Boolean = {
    var attempts = 100
    while (!refs.exists(isCleared) && attempts > 0) {
      collect()
      attempts -= 1
    }
    refs.exists(isCleared)
  }

  private def isCollected(ref: WeakReference[AnyRef]): Boolean =
    isAnyCollected(Seq(ref))

  def assertCollected(ref: WeakReference[AnyRef]): Unit =
    assertTrue("the object was not collected", isCollected(ref))

  def assertAnyCollected(refs: Seq[WeakReference[AnyRef]]): Unit =
    assertTrue("none of the objects was collected", isAnyCollected(refs))
}
