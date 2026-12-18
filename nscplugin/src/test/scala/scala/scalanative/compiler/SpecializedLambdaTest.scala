package scala.scalanative
package compiler

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.linker.{compileAndLoad, methodName}
import scala.scalanative.nir._

/** Lambdas of primitive function types implement the `apply$mc..$sp` that
 *  callers use, instead of FunctionN's boxing default.
 */
class SpecializedLambdaTest {

  /** Names of the methods defined by each lambda class of `Test`. */
  private def lambdaMethods(defns: Seq[Defn]): Seq[Set[String]] = {
    val methods = defns.collect {
      case d: Defn.Define if d.name.top.id.startsWith("Test$$$Lambda") =>
        val nir.Global.Member(owner, sig) = d.name
        (owner.id, methodName(sig).getOrElse(""))
    }
    methods.map(_._1).distinct.map { owner =>
      methods.filter(_._1 == owner).map(_._2).toSet
    }
  }

  private def assertLambdaImplements(source: String, method: String): Unit =
    compileAndLoad("Test.scala" -> s"object Test { $source }") { defns =>
      val lambdas = lambdaMethods(defns)
      assertEquals(s"lambda classes: $lambdas", 1, lambdas.size)
      assertTrue(
        s"$method not in ${lambdas.head}",
        lambdas.head.contains(method)
      )
    }

  @Test def intToInt(): Unit =
    assertLambdaImplements(
      "def f(c: Int): Int => Int = _ + c",
      "apply$mcII$sp"
    )

  @Test def longToDouble(): Unit =
    assertLambdaImplements(
      "def f: Long => Double = _.toDouble",
      "apply$mcDJ$sp"
    )

  @Test def intIntToBoolean(): Unit =
    assertLambdaImplements(
      "def f: (Int, Int) => Boolean = _ < _",
      "apply$mcZII$sp"
    )

  @Test def intToUnit(): Unit =
    assertLambdaImplements(
      "var sum = 0; def f: Int => Unit = sum += _",
      "apply$mcVI$sp"
    )
}
