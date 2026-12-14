package scala.scalanative.unsafe

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.linker._
import scala.scalanative.nir._

class CFuncPtrInteropTest {
  private def unresolvedIntrinsics(defns: Seq[Defn]): Seq[String] =
    unresolvedLayoutIntrinsics(insts(defns))

  private def insts(defns: Seq[Defn]): Seq[Inst] =
    defns.collect { case defn: Defn.Define => defn.insts }.flatten

  @Test def resolvesIntrinsicsInCallArguments(): Unit = compileAndLoad(
    "Test.scala" ->
      """import scala.scalanative.unsafe._
        |
        |object Test {
        |  def call(fn: CFuncPtr2[Int, CSize, Int]): Int =
        |    fn(sizeOf[Long], alignmentof[Long])
        |}
        |""".stripMargin
  ) { defns => assertEquals(Nil, unresolvedIntrinsics(defns)) }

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
    assertEquals(Nil, unresolvedIntrinsics(defns))
    val stackallocs = insts(defns).collect {
      case Inst.Let(_, Op.Stackalloc(ty, _), _) => ty
    }
    assertEquals(Seq(Type.Int, Type.Int), stackallocs)
  }
}
