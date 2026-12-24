package org.scalanative.testsuite.javalib.lang

import java.io.{IOException, UncheckedIOException}
import java.net.URL

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class ClassLoaderResourcesTest {
  private val embedded = "embedded-resources-tests/basic-file.txt"
  private val missing = "no/such/resource"

  private def cl = ClassLoader.getSystemClassLoader()

  @Test def getResourceAbsentOrAbsoluteIsNull(): Unit = {
    assertNull(cl.getResource(missing))
    assertNull(cl.getResource("/" + embedded))
    assertNull(ClassLoader.getSystemResource(missing))
  }

  @Test def resourcesUsesOverriddenGetResources(): Unit = {
    val url = new URL("file:/virtual/config")
    val loader = new ClassLoader() {
      override def getResources(name: String): java.util.Enumeration[URL] =
        java.util.Collections.enumeration(java.util.Arrays.asList(url, url))
    }
    assertArrayEquals(
      Array[Object](url, url),
      loader.resources("virtual/config").toArray()
    )
  }

  @Test def resourcesLooksUpLazily(): Unit = {
    var lookups = 0
    val loader = new ClassLoader() {
      override def getResources(name: String): java.util.Enumeration[URL] = {
        lookups += 1
        throw new IOException("lookup failed")
      }
    }
    val stream = loader.resources("virtual/config")
    assertEquals(0, lookups)
    val e = assertThrows(classOf[UncheckedIOException], stream.count())
    assertEquals(1, lookups)
    assertEquals("lookup failed", e.getCause().getMessage())
  }

  @Test def nullNameThrowsNPE(): Unit = {
    assertThrows(classOf[NullPointerException], cl.getResource(null))
    assertThrows(classOf[NullPointerException], cl.getResources(null))
    assertThrows(classOf[NullPointerException], cl.resources(null))
    assertThrows(
      classOf[NullPointerException],
      ClassLoader.getSystemResource(null)
    )
    assertThrows(
      classOf[NullPointerException],
      ClassLoader.getSystemResources(null)
    )
    assertThrows(
      classOf[NullPointerException],
      ClassLoader.getSystemResourceAsStream(null)
    )
  }
}
