package java.nio.channels

import java.nio.channels.spi.{AbstractInterruptibleChannel, SelectorProvider}

abstract class SelectableChannel protected ()
    extends AbstractInterruptibleChannel
    with Channel {

  def provider(): SelectorProvider

  def validOps(): Int

  def isRegistered(): Boolean

  def keyFor(sel: Selector): SelectionKey

  def register(sel: Selector, ops: Int, att: Object): SelectionKey

  final def register(sel: Selector, ops: Int): SelectionKey =
    register(sel, ops, null)

  def configureBlocking(block: Boolean): SelectableChannel

  def isBlocking(): Boolean

  def blockingLock(): Object
}
