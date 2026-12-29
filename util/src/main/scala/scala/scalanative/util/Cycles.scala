package scala.scalanative
package util

import scala.collection.mutable

private[scalanative] object Cycles {

  /** The nodes that reach themselves: the ones with an edge to themselves and
   *  the members of the strongly connected components of the graph that have
   *  more of them (Tarjan's algorithm, with an explicit stack).
   */
  def members[T](nodes: Iterator[T])(
      successors: T => Iterator[T]
  ): collection.Set[T] = {
    val result = mutable.HashSet.empty[T]
    // The order of discovery and the first node each one reaches back
    val index = mutable.HashMap.empty[T, Int]
    val lowest = mutable.HashMap.empty[T, Int]
    // Discovered nodes whose component is not complete yet
    val open = mutable.ArrayBuffer.empty[T]
    val isOpen = mutable.HashSet.empty[T]
    // The path of the search, with the edges left to follow
    val path = mutable.ArrayBuffer.empty[T]
    val pending = mutable.ArrayBuffer.empty[Iterator[T]]

    def enter(node: T): Unit = {
      index(node) = index.size
      lowest(node) = index(node)
      open += node
      isOpen += node
      path += node
      pending += successors(node)
    }

    nodes.filterNot(index.contains).foreach { root =>
      enter(root)
      while (path.nonEmpty) {
        val node = path.last
        if (pending.last.hasNext) {
          val next = pending.last.next()
          if (next == node) result += node
          if (!index.contains(next)) enter(next)
          else if (isOpen(next))
            lowest(node) = math.min(lowest(node), index(next))
        } else {
          path.remove(path.length - 1)
          pending.remove(pending.length - 1)
          if (path.nonEmpty)
            lowest(path.last) = math.min(lowest(path.last), lowest(node))
          if (lowest(node) == index(node)) {
            // The component is what was discovered from the node on
            val start = open.lastIndexOf(node)
            val size = open.length - start
            (start until open.length).foreach { idx =>
              isOpen -= open(idx)
              if (size > 1) result += open(idx)
            }
            open.remove(start, size)
          }
        }
      }
    }
    result
  }
}
