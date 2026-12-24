package org.scalanative.testsuite.javalib.nio.channels

import java.nio.channels._

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper.assumeSupportsVirtualThreads

// Issue #5260 on virtual threads; native only, as the JDK does not wake them
// promptly. FileChannelVirtualThreadInterruptTest has the shared case.
class FileChannelVirtualThreadTest {
  import FileChannelInterruptTest._

  private val virtual: Runnable => Thread = Thread.ofVirtual().start(_)

  @Test def closeWakesBlockedRead(): Unit = {
    assumeSupportsVirtualThreads()
    checkCloseWakesRead(virtual)
  }

  @Test def interruptWakesBlockedRead(): Unit = {
    assumeSupportsVirtualThreads()
    checkInterruptWakesRead(virtual)
  }

  @Test def interruptWakesBlockedWrite(): Unit = {
    assumeSupportsVirtualThreads()
    checkInterruptWakesWrite(virtual)
  }
}
