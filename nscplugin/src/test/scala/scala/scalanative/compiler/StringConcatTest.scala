package scala.scalanative
package compiler

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.linker.{compileAndLoad, findMethod}
import scala.scalanative.nir._

class StringConcatTest {

  /** Builder capacity: constants' length, plus 16 if there are other values. */
  @Test def builderCapacity(): Unit = {
    compileAndLoad(
      "Test.scala" ->
        """|object Test {
           |  def twoValues(a: String, b: String): String = a + b
           |  def withConstants(a: String, i: Int): String = a + "=" + i + ";"
           |}
           |""".stripMargin
    ) { defns =>
      val ctor =
        Global.Top("java.lang.StringBuilder").member(Sig.Ctor(Seq(Type.Int)))
      def capacity(method: String): Int = {
        val insts = findMethod(defns, method).insts
        val capacities = insts.collect {
          case Inst.Let(
                _,
                Op.Call(_, Val.Global(`ctor`, _), Seq(_, Val.Int(n))),
                _
              ) =>
            n
        }
        assertEquals(insts.map(_.show).mkString("\n"), 1, capacities.size)
        capacities.head
      }
      assertEquals(16, capacity("twoValues"))
      assertEquals(2 + 16, capacity("withConstants"))
    }
  }
}
