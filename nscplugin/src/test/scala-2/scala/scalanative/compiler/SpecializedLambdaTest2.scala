package scala.scalanative
package compiler

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.linker.{compileAndLoad, methodName}
import scala.scalanative.nir._

class SpecializedLambdaTest2 {

  /** Scala 2 callers of `Range.foreach` use `apply$mcVI$sp`. */
  @Test def specializedVariantsOfForeachLambdas(): Unit = {
    compileAndLoad(
      "Test.scala" ->
        """|object Test {
           |  def loop(n: Int): Int = { var s = 0; for (i <- 0 until n) s += i; s }
           |  def noVariant: Int => String = _.toString
           |  def valueClass: V => Float = _.value
           |}
           |final class V(val value: Float) extends AnyVal
           |""".stripMargin
    ) { defns =>
      val methods = defns.collect {
        case d: Defn.Define if d.name.top.id.startsWith("Test$$$Lambda") =>
          methodName(d.name.asInstanceOf[Global.Member].sig).getOrElse("")
      }.toSet
      assertTrue(methods.toString, methods("apply$mcVI$sp"))
      assertFalse(methods.toString, methods.exists(_.startsWith("apply$mcL")))
      assertFalse(methods.toString, methods("apply$mcFF$sp"))
    }
  }
}
