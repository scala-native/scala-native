package org.scalanative.testsuite.javalib.lang.management

import java.lang.management._
import java.util.concurrent.{CountDownLatch, TimeUnit}

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

import scala.scalanative.junit.utils.AssumesHelper.assumeMultithreadingIsEnabled

class ManagementFactoryTest {

  @Test def getMemoryMXBean(): Unit = {
    val bean = ManagementFactory.getMemoryMXBean
    val memoryUsage = bean.getHeapMemoryUsage()

    assertTrue(memoryUsage.getInit() >= 0L)
    assertTrue(memoryUsage.getCommitted() >= 0L)
    assertTrue(memoryUsage.getUsed() >= 0L)
    assertTrue(memoryUsage.getMax() >= 0L)
  }

  @Test def getThreadMXBean(): Unit = {
    val bean = ManagementFactory.getThreadMXBean

    assertTrue(bean.getThreadCount() >= 0)
    assertTrue(bean.getDaemonThreadCount() >= 0)
    assertTrue(bean.getAllThreadIds().length >= 0)
    assertTrue(bean.dumpAllThreads(false, false).length >= 0)
    assertTrue(bean.dumpAllThreads(true, true).length >= 0)
  }

  @Test def threadMXBeanListsThreadsSharingTheirGetId(): Unit = {
    assumeMultithreadingIsEnabled()

    val running = new CountDownLatch(2)
    val release = new CountDownLatch(1)
    val names = Seq("same-id-1", "same-id-2")
    val threads = names.map { name =>
      new Thread(name) {
        setDaemon(true)
        override def getId(): Long = Long.MaxValue
        override def run(): Unit = {
          running.countDown()
          release.await()
        }
      }
    }
    threads.foreach(_.start())
    try {
      assertTrue(running.await(10, TimeUnit.SECONDS))
      val bean = ManagementFactory.getThreadMXBean
      val ids = bean.getAllThreadIds()
      // null for threads that ended
      val listed = ids.zip(bean.getThreadInfo(ids)).filter(_._2 != null)
      listed.foreach { case (id, info) => assertEquals(id, info.getThreadId()) }
      val listedNames = listed.map(_._2.getThreadName())
      assertEquals(names, listedNames.filter(names.contains(_)).sorted.toSeq)
    } finally release.countDown()
    threads.foreach { thread =>
      thread.join(10000)
      assertFalse(thread.isAlive())
    }
  }

  @Test def threadMXBeanFailOnInvalidInput(): Unit = {
    val bean = ManagementFactory.getThreadMXBean

    assertThrows(
      classOf[java.lang.IllegalArgumentException],
      bean.getThreadInfo(-1L)
    )

    assertThrows(
      classOf[java.lang.IllegalArgumentException],
      bean.getThreadInfo(1L, -1)
    )
  }

  @Test def getOperatingSystemMXBean(): Unit = {
    val bean = ManagementFactory.getOperatingSystemMXBean

    assertEquals(bean.getArch(), System.getProperty("os.arch"))
    assertEquals(bean.getName(), System.getProperty("os.name"))
    assertEquals(bean.getVersion(), System.getProperty("os.version"))
    assertEquals(
      bean.getAvailableProcessors(),
      Runtime.getRuntime().availableProcessors()
    )
  }

  @Test def getRuntimeMXBean(): Unit = {
    val bean = ManagementFactory.getRuntimeMXBean

    assertEquals(bean.getVmName(), sys.props("java.vm.name"))
    assertEquals(bean.getVmVendor(), sys.props("java.vm.vendor"))
    assertEquals(bean.getVmVersion(), sys.props("java.vm.version"))
    assertEquals(bean.getSpecName(), sys.props("java.vm.specification.name"))
    assertEquals(
      bean.getSpecVendor(),
      sys.props("java.vm.specification.vendor")
    )
    assertEquals(
      bean.getSpecVersion(),
      sys.props("java.vm.specification.version")
    )
    assertTrue(bean.getUptime() > 0L)
    assertTrue(bean.getStartTime() > 0L)
    assertTrue(bean.getSystemProperties().size() > 0)
  }

  @Test def getGarbageCollectorMXBeans(): Unit = {
    val beans = ManagementFactory.getGarbageCollectorMXBeans

    assert(beans.size() > 0)
  }

  @Test def getMemoryManagerMXBeans(): Unit = {
    val beans = ManagementFactory.getMemoryManagerMXBeans

    assert(beans.size() > 0)
  }

}
