package scala.scalanative
package optimizer

import org.junit.Assert._
import org.junit._

import scala.scalanative.OptimizerSpec
import scala.scalanative.build.Mode

/** The array of a string literal that escapes without the literal is the one of
 *  the literal's constant, not a copy of it.
 */
class StringLiteralArrayTest extends OptimizerSpec {

  private val sources = Map(
    "Test.scala" ->
      """|object Test {
         |  @noinline def charAt(i: Int): Char = "0123456789abcdef".charAt(i & 15)
         |  @noinline def charAtUtf16(i: Int): Char = "\u0105\u0107\u0119".charAt(i % 3)
         |  @noinline def append(sb: java.lang.StringBuilder, n: Int): String =
         |    sb.append(n).append("-").append(n).append("ab").toString
         |  @noinline def interpolate(x: Int, y: Int): String = s"x=$x, y=$y"
         |  @noinline def literalAfterChars(i: Int): String = {
         |    val s = "hello"
         |    if (s.charAt(i) == 'e') s else null
         |  }
         |  @noinline def copyChars(): Array[Char] = "abc".toCharArray
         |  def main(args: Array[String]): Unit = {
         |    val n = args.length
         |    println(charAt(n) + charAtUtf16(n))
         |    println(append(new java.lang.StringBuilder, n))
         |    println(interpolate(n, n + 1))
         |    println(literalAfterChars(n + 1))
         |    val chars = copyChars()
         |    chars(0) = 'x'
         |    println(new String(chars))
         |  }
         |}
         |""".stripMargin
  )

  private def withMethod(name: String)(f: nir.Defn.Define => Unit): Unit =
    Seq(Mode.releaseFast, Mode.releaseFull).foreach { mode =>
      optimize("Test", sources, _.withMode(mode)) {
        case (_, result) => f(optimizedMethod(result.defns, "Test$", name))
      }
    }

  private def ops(defn: nir.Defn.Define): Seq[nir.Op] =
    defn.insts.collect { case nir.Inst.Let(_, op, _) => op }

  // An array allocated as a copy of constant data
  private def copiedConstants(defn: nir.Defn.Define): Seq[nir.Op] =
    ops(defn).collect {
      case op @ nir.Op.Arrayalloc(_, _: nir.Val.ArrayValue, _) => op
    }

  private def assertNoCopy(name: String): Unit =
    withMethod(name) { defn =>
      assertEquals(defn.show, Nil, copiedConstants(defn))
    }

  @Test def charAtOfLiteral(): Unit = assertNoCopy("charAt")
  @Test def charAtOfUtf16Literal(): Unit = assertNoCopy("charAtUtf16")
  @Test def appendLiteral(): Unit = assertNoCopy("append")
  @Test def interpolation(): Unit = assertNoCopy("interpolate")

  @Test def literalRemainsConstant(): Unit =
    withMethod("literalAfterChars") { defn =>
      val allocs = ops(defn).collect {
        case op @ nir.Op.Classalloc(nir.Rt.StringName, _) => op
      }
      assertEquals(defn.show, Nil, copiedConstants(defn) ++ allocs)
    }

  @Test def toCharArrayCopies(): Unit =
    withMethod("copyChars") { defn =>
      val ids = returned(defn).collect { case nir.Val.Local(id, _) => id }.toSet
      val allocs = defn.insts.collect {
        case nir.Inst.Let(id, op: nir.Op.Arrayalloc, _) if ids(id) => op
      }
      assertEquals(defn.show, 1, allocs.size)
    }
}
