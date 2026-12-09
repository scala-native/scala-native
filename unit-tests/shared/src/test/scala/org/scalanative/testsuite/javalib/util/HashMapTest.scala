package org.scalanative.testsuite.javalib.util

import java.util._
import java.{util => ju}

import scala.reflect.ClassTag

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class HashMapTest extends MapTest {
  def factory: HashMapFactory = new HashMapFactory

  // Map javadoc: NullPointerException if the (re)mapping function is null,
  // also when the function would not be called.
  @Test def remappingMethodsRejectNullFunction(): Unit = {
    val m = factory.empty[String, String]
    m.put("one", "1")
    assertThrows(classOf[NullPointerException], m.computeIfAbsent("one", null))
    assertThrows(classOf[NullPointerException], m.computeIfPresent("two", null))
    assertThrows(classOf[NullPointerException], m.compute("one", null))
    assertThrows(classOf[NullPointerException], m.merge("two", "2", null))
    assertEquals(1, m.size())
    assertEquals("1", m.get("one"))
  }
}

class HashMapFactory extends AbstractMapFactory {
  override def implementationName: String =
    "java.util.HashMap"

  override def empty[K: ClassTag, V: ClassTag]: ju.HashMap[K, V] =
    new ju.HashMap[K, V]

  def allowsNullKeys: Boolean = true
  def allowsNullValues: Boolean = true
}
