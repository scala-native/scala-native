package scala.scalanative
package compiler

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.linker.compileAndLoad
import scala.scalanative.nir._

class SpecializedLambdaTest2 {

  /** Scala 2 callers of a by-name `Int` (a `Function0[Int]`) and of
   *  `Range.foreach` use the specialized `apply$mcI$sp` / `apply$mcVI$sp`.
   */
  @Test def specializedVariantsOfByNameAndForeachLambdas(): Unit = {
    compileAndLoad(
      "Test.scala" ->
        """|object Test {
           |  def byName(x: => Int): Int = x
           |  def callByName(i: Int): Int = byName(i + 1)
           |  def loop(n: Int): Int = { var s = 0; for (i <- 0 until n) s += i; s }
           |  def noVariant: Int => String = _.toString
           |  def valueClass: V => Float = _.value
           |}
           |final class V(val value: Float) extends AnyVal
           |""".stripMargin
    ) { defns =>
      val methods = defns.collect {
        case d: Defn.Define if d.name.top.id.startsWith("Test$$$Lambda") =>
          d.name.asInstanceOf[Global.Member].sig.unmangled match {
            case Sig.Method(name, _, _) => name
            case _                      => ""
          }
      }.toSet
      assertTrue(methods.toString, methods("apply$mcI$sp"))
      assertTrue(methods.toString, methods("apply$mcVI$sp"))
      assertFalse(methods.toString, methods.exists(_.startsWith("apply$mcL")))
      // Value classes are never specialized, though erased to a primitive
      assertFalse(methods.toString, methods("apply$mcFF$sp"))
    }
  }
}
