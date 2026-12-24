package org.scalanative.testsuite.javalib.lang

import java.io.File
import java.lang._
import java.util.concurrent.TimeUnit

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper._
import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.posix.unistd.{_SC_NPROCESSORS_CONF, sysconf}
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows.ProcessThreadsApi.GetCurrentProcess
import scala.scalanative.windows.WinBaseApi._
import scala.scalanative.windows.WinBaseApiExt.ALL_PROCESSOR_GROUPS

class RuntimeOsTest {

  // See also the major /unit-tests/shared RuntimeTest.scala
  @Test def availableProcessors(): Unit = {
    val available = Runtime.getRuntime().availableProcessors()

    assertTrue(s"${available} < 1", available >= 1)

    /* Do a coherence check of 'available' against an upper bound. Is it
     * in a believable closed range?
     *
     * A tight upper bound is desirable but problematic.
     * 'available' should match the number of online processors,
     * _SC_NPROCESSORS_ONLN exactly. Since the value fetch and comparison
     * are not atomic, there is a race, albeit tortoise slow.
     *
     * Check against the number of configured processors, _SC_NPROCESSORS_CONF.
     * It gives a higher ceiling but fewer chances intermittent errors.
     */

    if (LinktimeInfo.isLinux) {
      val nprocConf = sysconf(_SC_NPROCESSORS_CONF).toInt
      assertTrue(
        "available > sysconf(_SC_NPROCESSORS_CONF): " +
          s"${available} > ${nprocConf}",
        available <= nprocConf
      )
    }

    if (LinktimeInfo.isWindows) {
      val total = GetActiveProcessorCount(ALL_PROCESSOR_GROUPS).toInt
      assertTrue(s"${available} > ${total}", available <= total)
    }
  }

  @Test def availableProcessorsFollowsWindowsAffinity(): Unit = {
    assumeTrue("Windows only", LinktimeInfo.isWindows)
    if (LinktimeInfo.isWindows) checkAffinity()
  }

  private def checkAffinity(): Unit = {
    val process = GetCurrentProcess()
    val groupCount = stackalloc[UShort]()
    !groupCount = 1.toUShort
    val group = stackalloc[UShort]()
    assumeTrue(
      "process spans several processor groups",
      GetProcessGroupAffinity(process, groupCount, group)
    )
    val processMask = stackalloc[CSize]()
    val systemMask = stackalloc[CSize]()
    assertTrue(GetProcessAffinityMask(process, processMask, systemMask))
    val original = !processMask
    assertNotEquals(0.toUSize, original)
    val before = Runtime.getRuntime().availableProcessors()

    val lowest = original & (~original + 1.toUSize)
    val rest = original & ~lowest
    val twoCpus = lowest | (rest & (~rest + 1.toUSize))
    try {
      assertTrue(SetProcessAffinityMask(process, lowest))
      assertEquals(1, Runtime.getRuntime().availableProcessors())
      if (rest != 0.toUSize) {
        assertTrue(SetProcessAffinityMask(process, twoCpus))
        assertEquals(
          Math.min(2, before),
          Runtime.getRuntime().availableProcessors()
        )
      }
    } finally assertTrue(SetProcessAffinityMask(process, original))
    assertEquals(before, Runtime.getRuntime().availableProcessors())
  }
}
