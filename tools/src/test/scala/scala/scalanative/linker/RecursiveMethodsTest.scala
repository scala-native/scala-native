package scala.scalanative
package linker

import scala.collection.mutable

import org.junit.Assert._
import org.junit.Test

class RecursiveMethodsTest extends LinkerSpec {

  private val source =
    """object Test {
      |  def direct(n: Int): Int = if (n <= 0) 0 else direct(n - 1) + 1
      |  def ping(n: Int): Int = if (n <= 0) 0 else pong(n - 1)
      |  def pong(n: Int): Int = ping(n - 1)
      |  def first(n: Int): Int = if (n <= 0) 0 else second(n - 1)
      |  def second(n: Int): Int = third(n)
      |  def third(n: Int): Int = first(n) + leaf(n)
      |  def leaf(n: Int): Int = n + 1
      |  def caller(n: Int): Int = direct(n) + ping(n) + first(n)
      |  def main(args: Array[String]): Unit = println(caller(args.length))
      |}
      |""".stripMargin

  // A search from each method, to check the methods found in one pass
  private def reachesItself(
      refs: Map[nir.Global.Member, Set[nir.Global.Member]],
      method: nir.Global.Member
  ): Boolean = {
    val todo = mutable.Queue.empty[nir.Global.Member]
    refs.get(method).foreach(todo ++= _)
    val visited = mutable.HashSet.empty[nir.Global.Member]
    while (todo.nonEmpty) {
      val next = todo.dequeue()
      if (next == method) return true
      if (visited.add(next)) refs.get(next).foreach(todo ++= _)
    }
    false
  }

  @Test def recursiveMethodsReachThemselves(): Unit =
    link("Test", Map("Test.scala" -> source)) { (_, result) =>
      val refs = result.references
      val methods = result.defns.collect {
        case defn: nir.Defn.Define => defn.name
      }
      def named(name: String) = methods.filter { method =>
        method.owner == nir.Global.Top("Test$") &&
        method.sig.unmangled.isInstanceOf[nir.Sig.Method] &&
        method.sig.unmangled.asInstanceOf[nir.Sig.Method].id == name
      }

      methods.foreach { method =>
        assertEquals(
          method.show,
          reachesItself(refs.methodDirectSymbolRefs, method),
          refs.isSelfRecursive(method)
        )
      }
      Seq("direct", "ping", "pong", "first", "second", "third").foreach {
        name =>
          assertTrue(name, named(name).nonEmpty)
          named(name).foreach(m => assertTrue(name, refs.isSelfRecursive(m)))
      }
      Seq("leaf", "caller").foreach { name =>
        assertTrue(name, named(name).nonEmpty)
        named(name).foreach(m => assertFalse(name, refs.isSelfRecursive(m)))
      }
    }
}
