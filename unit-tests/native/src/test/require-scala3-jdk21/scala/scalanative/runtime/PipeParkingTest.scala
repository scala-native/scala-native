package scala.scalanative.runtime

import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.channels.Pipe

import org.junit.Assume._
import org.junit.{BeforeClass, Test}

import scala.scalanative.junit.utils.AssumesHelper
import scala.scalanative.meta.LinktimeInfo.isWindows

/* Virtual threads blocked reading pipes park on fd readiness, so thousands
 * of them leave the scheduler responsive.
 */
object PipeParkingTest {
  @BeforeClass def checkRuntime(): Unit = {
    AssumesHelper.assumeSupportsVirtualThreads()
    assumeFalse("no pipe channels on Windows yet", isWindows)
  }

  // Stands in for a server: each connect opens a pipe, accept takes its source.
  private final class Pipes extends Closeable {
    var last: Pipe = _
    def close(): Unit = ()
  }
}

class PipeParkingTest {
  import PipeParkingTest._

  @Test def virtualPipeReadersDoNotPinCarriers(): Unit =
    SocketChannelParkingTest.checkReadersPark[Pipes, Closeable](
      listen = _ => new Pipes,
      connect = s => { s.last = Pipe.open(); s.last.sink() },
      accept = _.last.source(),
      readsOne = c =>
        c.asInstanceOf[Pipe.SourceChannel].read(ByteBuffer.allocate(1)) == 1,
      writeOne = c =>
        c.asInstanceOf[Pipe.SinkChannel]
          .write(ByteBuffer.wrap(scala.Array[Byte](1)))
    )
}
