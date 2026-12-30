package scala.collection.immutable

import scala.scalanative.concurrent.atomic._

// Backport from scala.runtime moved into s.c.immutable and made package
// private to avoid the need for MiMa allowlisting.
/* private[immutable] */
object VM {
  def releaseFence(): Unit = Fence.thread(MemoryOrder.Release)
}
