package org.scalanative.testsuite.javalib.util

import java.util._
import java.{util => ju}

import scala.reflect.ClassTag

import org.junit.Assert._
import org.junit.Test

class HashMapTest extends MapTest {
  def factory: HashMapFactory = new HashMapFactory

  @Test def cloneKeepsRuntimeClassAndCopiesEntries(): Unit = {
    val map = factory.empty[String, String]
    map.put("a", "1")
    map.put("b", "2")
    map.put(null, null)

    val copy = map.clone().asInstanceOf[ju.HashMap[String, String]]
    assertNotSame(map, copy)
    assertEquals(map.getClass(), copy.getClass())
    assertEquals(map, copy)

    copy.put("a", "changed")
    copy.remove("b")
    for (i <- 0 until 40) copy.put("new" + i, "")
    assertEquals(3, map.size())
    assertEquals("1", map.get("a"))
    assertEquals("2", map.get("b"))

    map.clear()
    assertEquals(42, copy.size())
    assertEquals("changed", copy.get("a"))
    assertTrue(copy.containsKey(null))
  }

  @Test def cloneOfSubclassKeepsItsState(): Unit = {
    val map = new HashMapTest.SubHashMap("label")
    map.put("a", "1")
    val copy = map.clone().asInstanceOf[HashMapTest.SubHashMap]
    assertEquals("label", copy.label)
    assertEquals("1", copy.get("a"))
  }
}

object HashMapTest {
  class SubHashMap(val label: String) extends ju.HashMap[String, String]
}

class HashMapFactory extends AbstractMapFactory {
  override def implementationName: String =
    "java.util.HashMap"

  override def empty[K: ClassTag, V: ClassTag]: ju.HashMap[K, V] =
    new ju.HashMap[K, V]

  def allowsNullKeys: Boolean = true
  def allowsNullValues: Boolean = true
}
