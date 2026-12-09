package scala.scalanative.runtime

import org.junit.Assert._
import org.junit.Assume.assumeTrue
import org.junit.Test

import scala.scalanative.meta.LinktimeInfo

/** FramePointerWalkTest on a virtual thread, which needs the Scala 3 javalib.
 */
class FramePointerWalkVirtualThreadTest {
  import FramePointerWalkTest._

  @Test def virtualThread(): Unit = {
    assumeSupportsStackTraces()
    assumeTrue(
      "virtual threads",
      LinktimeInfo.isMultithreadingEnabled &&
        LinktimeInfo.isVirtualThreadsSupported
    )
    assumeTrue("frame pointers not kept", framePointersKept)
    failure = null
    val t = Thread.ofVirtual().start { () =>
      checkAt(0)
      Thread.sleep(5) // can continue on another carrier
      checkAt(40)
    }
    t.join()
    assertNull(failure, failure)
  }
}
