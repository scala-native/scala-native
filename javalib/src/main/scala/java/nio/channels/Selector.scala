package java.nio.channels

import java.io.Closeable
import java.nio.channels.spi.SelectorProvider

/* The API shape only: selectors are implemented in a later change. */
abstract class Selector protected () extends Closeable {
  def isOpen(): Boolean
  def provider(): SelectorProvider
  def keys(): java.util.Set[SelectionKey]
  def selectedKeys(): java.util.Set[SelectionKey]
  def selectNow(): Int
  def select(timeout: Long): Int
  def select(): Int
  def wakeup(): Selector
  def close(): Unit
}
