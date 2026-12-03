package runtime

import scala.scalanative.meta.LinktimeInfo

object VirtualThreads:
  // A direct link-time check, so unsupported targets never link virtual threads
  def run(body: () => Unit): Unit =
    if LinktimeInfo.isVirtualThreadsSupported then
      Thread.ofVirtual().start(() => body()).join()
    else throw new UnsupportedOperationException("virtual threads")
