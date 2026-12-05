package java.util.concurrent

import scala.reflect.Selectable.reflectiveSelectable

// Keep Native's node type opaque: the host JDK uses a different node type.
// These structural calls only observe the queue's existing Scala accessors.
private[concurrent] object LinkedTransferQueueNodeLinks {
  def headOf(q: LinkedTransferQueue[Object]): AnyRef =
    q.asInstanceOf[{ def head: AnyRef }].head

  def nextOf(n: AnyRef): AnyRef =
    n.asInstanceOf[{ def next: AnyRef }].next
}
