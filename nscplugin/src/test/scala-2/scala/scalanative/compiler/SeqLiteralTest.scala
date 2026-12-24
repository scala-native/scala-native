package scala.scalanative
package compiler

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.linker.{compileAndLoad, findMethod, methodName}
import scala.scalanative.nir._

/** Short `List` and `Seq` literals are built from `::` cells. */
class SeqLiteralTest {
  @Test def shortListAndSeqLiterals(): Unit = {
    compileAndLoad(
      "Test.scala" ->
        """|object Test {
           |  def refs(a: String, b: String): List[String] = List(a, b, "c")
           |  def ints(i: Int): List[Int] = List(i, i + 1)
           |  def seq(a: String): Seq[String] = Seq(a)
           |  def empty: Seq[Int] = Seq()
           |  def long: List[Int] = List(1, 2, 3, 4, 5, 6, 7, 8)
           |  def vector: Vector[Int] = Vector(1, 2)
           |}
           |""".stripMargin
    ) { defns =>
      val cons = "scala.collection.immutable.$colon$colon"
      def ops(method: String): Seq[Op] =
        findMethod(defns, method).insts.collect {
          case Inst.Let(_, op, _) => op
        }
      def show(method: String) =
        findMethod(defns, method).insts.map(_.show).mkString("\n")
      def conses(method: String): Int = ops(method).count {
        case Op.Classalloc(Global.Top(`cons`), _) => true
        case _                                    => false
      }
      def callsFactory(method: String): Boolean = ops(method).exists {
        case Op.Method(_, sig) => methodName(sig).contains("apply")
        case _                 => false
      }
      for ((method, n) <- Seq("refs" -> 3, "ints" -> 2, "seq" -> 1)) {
        assertEquals(show(method), n, conses(method))
        assertFalse(show(method), callsFactory(method))
      }
      assertEquals(show("ints"), 2, ops("ints").count(_.isInstanceOf[Op.Box]))
      assertEquals(
        show("empty"),
        Seq(Op.Module(Global.Top("scala.collection.immutable.Nil$"))),
        ops("empty").filterNot(_.isInstanceOf[Op.As])
      )
      for (method <- Seq("long", "vector")) {
        assertEquals(show(method), 0, conses(method))
        assertTrue(show(method), callsFactory(method))
      }
    }
  }
}
