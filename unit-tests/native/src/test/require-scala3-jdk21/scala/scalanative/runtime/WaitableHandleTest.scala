package scala.scalanative.runtime

import java.net.UnixDomainSocketAddress
import java.nio.file.{Files, Path}
import java.util.concurrent.atomic.AtomicInteger

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper
import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.nio.net.{Net, NetFd}
import scala.scalanative.runtime.io.ReadyCallback
import scala.scalanative.runtime.io.windows.WaitableHandle
import scala.scalanative.windows.{FALSE, HandleApi, SynchApi, TRUE}

class WaitableHandleTest {
  import IOPollerTest._

  /* Windows hands a closed handle's value out again, here to a socket: the
   * socket must not inherit a pending wait on the waitable object.
   */
  @Test def releasedHandleValueServesASocket(): Unit = {
    assumeTrue("Windows waitable objects", isWindows)
    AssumesHelper.assumeSupportsVirtualThreads()
    // A link-time branch: the Windows calls stay out of other platforms' links.
    if (isWindows) releasedHandleValueServesASocketOnWindows()
  }

  private def releasedHandleValueServesASocketOnWindows(): Unit = {
    val poller = builtinPoller()
    // A socket takes a few handles, so free several values for it to reuse.
    val events = Seq.fill(16)(SynchApi.CreateEventW(null, TRUE, FALSE, null))
    events.foreach(e => assertNotNull(e))
    val raws = events.map(_.toLong)
    val fired = new AtomicInteger()
    raws.foreach { raw =>
      val callback: ReadyCallback = () => fired.incrementAndGet()
      assertTrue(WaitableHandle.await(raw, callback))
    }
    // Closed while still waited for, like a process handle on close.
    raws.foreach(WaitableHandle.release)
    assertEquals("each released wait calls back once", raws.size, fired.get())
    events.foreach(HandleApi.CloseHandle(_))

    // Holds sockets open until one gets a freed value.
    val freed = raws.map(_.toInt).toSet
    val others = scala.collection.mutable.ArrayBuffer.empty[Int]
    var reused = -1
    while (reused < 0 && others.size < 100) {
      val s = Net.openStreamSocket(Net.Family.Unix)
      if (freed.contains(s)) reused = s else others += s
    }
    others.foreach(Net.closeFd)
    assumeTrue("no socket reused a freed handle value", reused >= 0)

    val listener = new NetFd(reused)
    val client = new NetFd(Net.openStreamSocket(Net.Family.Unix))
    var path: Path = null
    try {
      path = Net.bindTempUnix(listener)
      Net.listen(listener, 1)
      assertFalse(
        "no connection is pending yet",
        poller.park(listener.fd, IOPoller.Interest.Read, deadlineIn(200))
      )
      val addr = UnixDomainSocketAddress.of(path)
      if (!Net.startConnect(client, Net.Family.Unix, addr))
        Net.finishConnect(client, blocking = true)
      assertTrue(
        "a pending connection makes the listener readable",
        poller.park(listener.fd, IOPoller.Interest.Read, deadlineIn(5000))
      )
    } finally {
      poller.release(listener.fd)
      listener.close()
      client.close()
      if (path != null) Files.deleteIfExists(path)
    }
  }
}
