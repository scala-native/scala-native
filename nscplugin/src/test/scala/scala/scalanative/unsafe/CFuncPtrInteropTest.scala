package scala.scalanative.unsafe

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.linker.compileAndLoad
import scala.scalanative.nir._

class CFuncPtrInteropTest {
  private val layoutIntrinsics = Set("sizeOf", "alignmentOf")

  private def unresolvedIntrinsics(defns: Seq[Defn]): Seq[String] =
    defns.collect {
      case defn: Defn.Define if defn.insts.exists {
            case Inst.Let(_, Op.Method(_, sig), _) =>
              sig.unmangled match {
                case Sig.Method(name, _, _) => layoutIntrinsics.contains(name)
                case _                      => false
              }
            case _ => false
          } =>
        defn.show
    }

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
    val stackallocs = defns.collect {
      case defn: Defn.Define =>
        defn.insts.collect {
          case Inst.Let(_, Op.Stackalloc(ty, _), _) => ty
        }
    }.flatten
    assertEquals(Seq(Type.Int, Type.Int), stackallocs)
  }
}
