package org.scalanative.testsuite.javalib.lang

import java.nio.file.{Files, Paths}
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.LockSupport
import java.util.concurrent.{CountDownLatch, TimeUnit}

import org.junit.Assert._
import org.junit.Assume._
import org.junit._

import org.scalanative.testsuite.utils.Platform

import scala.scalanative.junit.utils.AssumesHelper

/** Linux limits the memory mappings of a process (vm.max_map_count): parked
 *  virtual threads must not take two of them each.
 */
object VirtualThreadStackMappingsTest {
  @BeforeClass def checkRuntime(): Unit =
    AssumesHelper.assumeSupportsVirtualThreads()
}

class VirtualThreadStackMappingsTest {
  private val maps = Paths.get("/proc/self/maps")

  private def mappings(): Int = {
    val content = Files.readAllBytes(maps)
    content.count(_ == '\n')
  }

  // Guard regions, which Scala Native needs for it, came with Linux 6.13.
  private def hasGuardRegions: Boolean =
    System.getProperty("os.version", "").split("[.-]").take(2) match {
      case Array(major, minor) =>
        try major.toInt > 6 || (major.toInt == 6 && minor.toInt >= 13)
        catch { case _: NumberFormatException => false }
      case _ => false
    }

  @Test def parkedThreadsTakeNoMemoryMappings(): Unit = {
    assumeTrue("needs Linux", Platform.isLinux && Files.isReadable(maps))
    if (!Platform.executingInJVM)
      assumeTrue("needs Linux 6.13 or newer", hasGuardRegions)

    // More than the stacks other tests may have left for reuse.
    val count = 4000
    val parked = new CountDownLatch(count)
    val done = new AtomicBoolean()
    val before = mappings()
    val threads = Array.fill(count) {
      Thread.ofVirtual().start { () =>
        parked.countDown()
        while (!done.get()) LockSupport.park()
      }
    }
    try {
      assertTrue(parked.await(60, TimeUnit.SECONDS))
      val added = mappings() - before
      assertTrue(s"$added mappings for $count threads", added < count / 4)
    } finally {
      done.set(true)
      threads.foreach(LockSupport.unpark(_))
      threads.foreach(_.join())
    }
  }
}
