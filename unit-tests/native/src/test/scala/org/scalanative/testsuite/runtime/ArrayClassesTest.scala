package org.scalanative.testsuite.runtime

import java.lang.ref.WeakReference

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.runtime.{
  ArrayClasses, ByteArray, IntArray, ObjectArray
}

class ArrayClassesTest {
  import ArrayClassesTest._

  // Arrays of OnlyReflective are created only by reflection
  @Test def classesOfArrayTypesUnknownToTheLinker(): Unit = {
    val component: Class[_] = (new OnlyReflective: AnyRef).getClass
    val array = java.lang.reflect.Array
      .newInstance(component, 64)
      .asInstanceOf[Array[AnyRef]]
    val cls = array.getClass
    assertSame(cls, ArrayClasses.of(component))
    assertEquals("[L" + component.getName() + ";", cls.getName())
    assertSame(component, cls.getComponentType())
    assertTrue((array: AnyRef).isInstanceOf[ObjectArray])
    assertTrue(classOf[Array[AnyRef]].isAssignableFrom(cls))
    assertFalse(classOf[Array[String]].isAssignableFrom(cls))
    assertSame(cls, array.clone().getClass)

    for (i <- 0 until array.length) array(i) = new OnlyReflective
    val refs = array.map(new WeakReference(_))
    collectGarbage()
    refs.foreach(ref => assertNotNull(ref.get()))
    // Keeps the array alive until here
    assertTrue(array.forall(_.isInstanceOf[OnlyReflective]))

    val nested = java.lang.reflect.Array.newInstance(cls, 1).getClass
    assertSame(cls, nested.getComponentType())
    assertEquals("[[L" + component.getName() + ";", nested.getName())
    assertSame(nested, Class.forName(nested.getName()))
  }

  @Test def runtimeArrayClassesDispatchToObjectArray(): Unit = {
    import scala.language.reflectiveCalls
    val component: Class[_] = (new OnlyReflective: AnyRef).getClass
    val array: AnyRef = java.lang.reflect.Array.newInstance(component, 2)
    val values: Seq[AnyRef] = Seq("a", array, Integer.valueOf(1), array)
    assertEquals(
      Seq(true, false, true, false),
      values.map(_.isInstanceOf[Comparable[_]])
    )
    assertEquals(
      Seq(false, true, false, true),
      values.map(v => v.equals(v) && (v eq array))
    )
    val structural = array.asInstanceOf[{ def hashCode(): Int }]
    assertEquals(System.identityHashCode(array), structural.hashCode())
  }

  @Test def linkerClassesAreReused(): Unit = {
    val cls = ArrayClasses.of(classOf[Component])
    assertSame(cls, ArrayClasses.of(classOf[Component]))
    assertSame(cls, new Array[Component](0).getClass)
    assertSame(classOf[Component], cls.getComponentType)
    val array: AnyRef = new Array[Component](0)
    assertTrue(array.isInstanceOf[ObjectArray])
  }

  @Test def classesOfPrimitivesAndObjectAreTheRuntimeArrayClasses(): Unit = {
    assertSame(classOf[IntArray], ArrayClasses.of(classOf[scala.Int]))
    assertSame(classOf[ByteArray], ArrayClasses.of(classOf[scala.Byte]))
    assertSame(classOf[ObjectArray], ArrayClasses.of(classOf[Object]))
  }

  // runtime.Array has no component type, so it is an ordinary class
  @Test def abstractArrayClassIsNotAnArray(): Unit = {
    val cls = opaque(classOf[scala.scalanative.runtime.Array[_]])
    assertFalse(cls.isArray())
    assertNull(cls.getComponentType)
    assertEquals("Array", cls.getSimpleName)
    assertEquals("scala.scalanative.runtime.Array", cls.getTypeName)
    assertSame(classOf[Object], cls.getSuperclass)

    val arrays = opaque(ArrayClasses.of(cls))
    assertTrue(arrays.isArray())
    assertEquals("Array[]", arrays.getSimpleName)
    assertEquals("scala.scalanative.runtime.Array[]", arrays.getTypeName)
  }

  @Test def classOfArraysOfTheAbstractArrayClass(): Unit = {
    val component = classOf[scala.scalanative.runtime.Array[_]]
    val cls = ArrayClasses.of(component)
    assertEquals("[Lscala.scalanative.runtime.Array;", cls.getName)
    assertSame(component, cls.getComponentType)
    assertTrue(cls.isInstance(new Array[Array[Int]](1)))
    assertTrue(cls.isInstance(new Array[Array[String]](1)))
    assertFalse(cls.isInstance(new Array[String](1)))
    assertSame(
      ArrayClasses.of(cls),
      java.lang.reflect.Array.newInstance(component, 1, 1).getClass
    )
  }

  // Only the class, which is not on the heap, references its name
  @Test def nameOfARuntimeClassSurvivesCollections(): Unit = {
    val name = new WeakReference(
      ArrayClasses.of(classOf[NamedAtRuntime]).getName()
    )
    collectGarbage()
    assertNotNull("the name of the class was collected", name.get())
    assertEquals(
      "[L" + classOf[NamedAtRuntime].getName() + ";",
      ArrayClasses.of(classOf[NamedAtRuntime]).getName()
    )
  }

  // The monitor must not treat the class, in static storage, as a heap object
  @Test def monitorOfARuntimeClassSurvivesCollections(): Unit = {
    val cls = ArrayClasses.of(classOf[LockedAtRuntime])
    cls.synchronized { cls.wait(1L) } // inflates the monitor
    collectGarbage()
    cls.synchronized { cls.wait(1L) }
    assertSame(cls, ArrayClasses.of(classOf[LockedAtRuntime]))
    assertEquals("[L" + classOf[LockedAtRuntime].getName() + ";", cls.getName())
  }

  @Test def elementsOfArraysOfReferencesAreScanned(): Unit = {
    val arrays = Array.fill(16)(Array.fill(64)(new Component))
    val refs = arrays.map(a => new WeakReference(a(0)))
    collectGarbage()
    refs.foreach(ref => assertNotNull(ref.get()))
    arrays.foreach(a => assertSame(classOf[Array[Component]], a.getClass))
  }
}

object ArrayClassesTest {
  private class Component
  private class NamedAtRuntime
  private class LockedAtRuntime
  private class OnlyReflective

  @noinline private def opaque(cls: Class[_]): Class[_] = cls

  private def collectGarbage(): Unit =
    for (_ <- 0 until 5) {
      Seq.fill(1000)(new Array[Byte](64))
      System.gc()
    }
}
