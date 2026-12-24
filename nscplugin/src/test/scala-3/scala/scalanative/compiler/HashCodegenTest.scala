package scala.scalanative
package compiler

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.linker.{compileAndLoad, findMethod}
import scala.scalanative.nir._

class HashCodegenTest {

  /** `x.##` of an Int-like primitive does not box. */
  @Test def hashOfIntLikePrimitivesDoesNotBox(): Unit = {
    compileAndLoad(
      "Test.scala" ->
        """|object Test {
           |  def hashInt(x: Int): Int = x.##
           |  def hashShort(x: Short): Int = x.##
           |  def hashByte(x: Byte): Int = x.##
           |  def hashChar(x: Char): Int = x.##
           |}
           |""".stripMargin
    ) { defns =>
      for (method <- Seq("hashInt", "hashShort", "hashByte", "hashChar")) {
        val insts = findMethod(defns, method).insts
        val boxesOrCalls = insts.collect {
          case inst @ Inst.Let(_, _: Op.Box | _: Op.Call, _) => inst
        }
        assertTrue(
          s"$method:\n${insts.map(_.show).mkString("\n")}",
          boxesOrCalls.isEmpty
        )
      }
    }
  }
}
