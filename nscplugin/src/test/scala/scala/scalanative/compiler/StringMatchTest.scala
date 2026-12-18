package scala.scalanative.compiler

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import scala.scalanative.buildinfo.ScalaNativeBuildInfo.scalaVersion
import scala.scalanative.linker.{compileAndLoad, findMethod, methodName}
import scala.scalanative.nir._

class StringMatchTest {

  @Test def emitsHashCodeSwitch(): Unit = {
    // Scala 2.12 does not emit a Match for String literals: the pattern
    // matcher already generates a chain of equals, as on the JVM.
    assumeFalse(scalaVersion.startsWith("2.12."))
    compileAndLoad(
      "Test.scala" ->
        """|object Test {
           |  def test(s: String): Int = s match {
           |    case "Aa"      => 1
           |    case "BB" | "c" => 2
           |    case "d"       => 3
           |    case _         => 0
           |  }
           |}""".stripMargin
    ) { defns =>
      val insts = findMethod(defns, "test").insts

      val switches = insts.collect { case sw: Inst.Switch => sw }
      assertEquals(insts.map(_.show).mkString("\n"), 1, switches.size)
      // One switch case per hash: "Aa" and "BB" collide.
      assertEquals(
        Seq("Aa", "c", "d").map(_.hashCode).sorted,
        switches.head.cases.collect {
          case Next.Case(Val.Int(h), _) => h
        }.sorted
      )

      val calls = insts.collect {
        case Inst.Let(
              _,
              Op.Call(_, Val.Global(Global.Member(owner, sig), _), _),
              _
            ) if owner == Rt.StringName =>
          methodName(sig)
      }.flatten
      assertEquals(1, calls.count(_ == "hashCode"))
      // One equals per literal, not one per literal preceding it.
      assertEquals(4, calls.count(_ == "equals"))
    }
  }
}
