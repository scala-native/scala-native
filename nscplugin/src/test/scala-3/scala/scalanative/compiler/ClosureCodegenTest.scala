package scala.scalanative
package compiler

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.linker.{compileAndLoad, findMethod, lambdaOps}
import scala.scalanative.nir._

class ClosureCodegenTest {

  /** A lambda without captures has no captured values, the linker gives it a
   *  statically allocated instance.
   */
  @Test def nonCapturingLambdaHasNoCaptures(): Unit = {
    compileAndLoad(
      "Test.scala" ->
        """|object Test {
           |  def nonCapturing: Int => Int = _ + 1
           |  def capturing(c: Int): Int => Int = _ + c
           |}
           |""".stripMargin
    ) { defns =>
      def lambdaCreatedBy(method: String): Op.Lambda = {
        val defn = findMethod(defns, method)
        val created = lambdaOps(Seq(defn))
        assertEquals(defn.show, 1, created.size)
        created.head
      }

      assertEquals(Nil, lambdaCreatedBy("nonCapturing").captures)
      assertEquals(1, lambdaCreatedBy("capturing").captures.size)
    }
  }
}
