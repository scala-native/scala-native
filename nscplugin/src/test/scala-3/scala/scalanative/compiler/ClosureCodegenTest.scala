package scala.scalanative
package compiler

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.linker.{compileAndLoad, findMethod}
import scala.scalanative.nir._

class ClosureCodegenTest {

  /** A lambda without captures is a module with an empty constructor. */
  @Test def nonCapturingLambdaIsAConstantModule(): Unit = {
    compileAndLoad(
      "Test.scala" ->
        """|object Test {
           |  def nonCapturing: Int => Int = _ + 1
           |  def capturing(c: Int): Int => Int = _ + c
           |}
           |""".stripMargin
    ) { defns =>
      val modules = defns.collect { case d: Defn.Module => d.name }.toSet
      val classes = defns.collect { case d: Defn.Class => d.name }.toSet

      def lambdaCreatedBy(method: String): Global.Top = {
        val insts = findMethod(defns, method).insts
        val created = insts.collect {
          case Inst.Let(_, Op.Module(name), _)        => name
          case Inst.Let(_, Op.Classalloc(name, _), _) => name
        }
        assertEquals(insts.map(_.show).mkString("\n"), 1, created.size)
        created.head
      }

      val nonCapturing = lambdaCreatedBy("nonCapturing")
      assertTrue(s"$nonCapturing is not a module", modules(nonCapturing))
      val ctor = defns.collectFirst {
        case d: Defn.Define if d.name == nonCapturing.member(Sig.Ctor(Nil)) =>
          d.insts
      }
      assertTrue(s"no constructor of $nonCapturing", ctor.nonEmpty)
      ctor.get match {
        case Seq(_: Inst.Label, _: Inst.Ret) => ()
        case insts                           =>
          fail(
            s"constructor is not empty:\n${insts.map(_.show).mkString("\n")}"
          )
      }

      val capturing = lambdaCreatedBy("capturing")
      assertTrue(s"$capturing is not a class", classes(capturing))
    }
  }
}
