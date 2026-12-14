package scala.scalanative.unsafe

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.linker._
import scala.scalanative.nir._

class CFuncPtrInteropTest {
  @Test def resolvesIntrinsicsInCallArguments(): Unit = compileAndLoad(
    "Test.scala" ->
      """import scala.scalanative.unsafe._
        |
        |object Test {
        |  def call(fn: CFuncPtr2[Int, CSize, Int]): Int =
        |    fn(sizeOf[Long], alignmentof[Long])
        |}
        |""".stripMargin
  ) { defns => assertEquals(Nil, unresolvedLayoutIntrinsics(allInsts(defns))) }

  @Test def resolvesIntrinsicsInFunctionBody(): Unit = compileAndLoad(
    "Test.scala" ->
      """import scala.scalanative.unsafe._
        |
        |object Test {
        |  def explicitly: CFuncPtr1[Int, Int] =
        |    CFuncPtr1.fromScalaFunction { (x: Int) =>
        |      val ptr = stackalloc[Int]()
        |      !ptr = x * sizeOf[Long]
        |      !ptr
        |    }
        |  def implicitly: CFuncPtr1[Int, Int] = (x: Int) => {
        |    val ptr = stackalloc[Int](2)
        |    !ptr = x * alignmentOf[Long]
        |    !ptr
        |  }
        |}
        |""".stripMargin
  ) { defns =>
    assertEquals(Nil, unresolvedLayoutIntrinsics(allInsts(defns)))
    val stackallocs = allInsts(defns).collect {
      case Inst.Let(_, Op.Stackalloc(ty, _), _) => ty
    }
    assertEquals(Seq(Type.Int, Type.Int), stackallocs)
  }
}
