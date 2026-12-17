package java.nio.channels

import java.nio.channels.spi.{AbstractSelectableChannel, SelectorProvider}

abstract class Pipe protected () {
  def source(): Pipe.SourceChannel
  def sink(): Pipe.SinkChannel
}

object Pipe {

  abstract class SourceChannel protected (provider: SelectorProvider)
      extends AbstractSelectableChannel(provider)
      with ReadableByteChannel
      with ScatteringByteChannel {
    final def validOps(): Int = SelectionKey.OP_READ
  }

  abstract class SinkChannel protected (provider: SelectorProvider)
      extends AbstractSelectableChannel(provider)
      with WritableByteChannel
      with GatheringByteChannel {
    final def validOps(): Int = SelectionKey.OP_WRITE
  }

  def open(): Pipe = SelectorProvider.provider().openPipe()
}
