package org.scalanative.testsuite.javalib.lang.management

import java.lang.management._

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class PlatformMXBeansTest {
  import ManagementFactory.getPlatformMXBeans

  @Test def singletonBeans(): Unit = {
    assertSame(
      ManagementFactory.getRuntimeMXBean(),
      getPlatformMXBeans(classOf[RuntimeMXBean]).get(0)
    )
    val thread = ManagementFactory.getThreadMXBean()
    assertSame(thread, getPlatformMXBeans(classOf[ThreadMXBean]).get(0))
    assertSame(
      thread,
      getPlatformMXBeans(classOf[com.sun.management.ThreadMXBean]).get(0)
    )
  }

  @Test def subInterfacesMatch(): Unit = {
    // A garbage collector is a memory manager; the JDK has other managers too
    assertTrue(
      getPlatformMXBeans(classOf[MemoryManagerMXBean])
        .containsAll(ManagementFactory.getGarbageCollectorMXBeans())
    )
    assertEquals(
      ManagementFactory.getMemoryPoolMXBeans(),
      getPlatformMXBeans(classOf[MemoryPoolMXBean])
    )
  }

  @Test def otherTypesAreRejected(): Unit = {
    // Only possible with a cast: the JDK bounds the type
    def platform(c: Class[_]) = c.asInstanceOf[Class[PlatformManagedObject]]
    for (c <- Seq(classOf[Runnable], classOf[Object]))
      assertThrows(
        classOf[IllegalArgumentException],
        getPlatformMXBeans(platform(c))
      )
  }
}
