package scala.scalanative
package linker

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

  // The methods found in one pass are the ones a search from each finds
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
          refs.isReachable(method, method),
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
