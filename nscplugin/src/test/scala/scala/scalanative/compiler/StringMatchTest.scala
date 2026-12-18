package scala.scalanative.compiler

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import scala.scalanative.buildinfo.ScalaNativeBuildInfo.scalaVersion
import scala.scalanative.linker.compileAndLoad
import scala.scalanative.nir._

class StringMatchTest {

  private def stringMethodCalls(insts: Seq[Inst]): Seq[String] =
    insts.collect {
      case Inst.Let(
            _,
            Op.Call(_, Val.Global(Global.Member(Rt.String.name, sig), _), _),
            _
          ) =>
        sig.unmangled match {
          case Sig.Method(id, _, _) => id
          case other                => other.toString
        }
    }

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
      val TestMethod = Global
        .Top("Test$")
        .member(Sig.Method("test", Seq(Rt.String, Type.Int)))
      val insts = defns
        .collectFirst {
          case defn: Defn.Define if defn.name == TestMethod => defn.insts
        }
        .getOrElse(throw new AssertionError(s"$TestMethod not found"))

      val switches = insts.collect { case sw: Inst.Switch => sw }
      assertEquals(insts.map(_.show).mkString("\n"), 1, switches.size)
      val hashes = switches.head.cases.collect {
        case Next.Case(Val.Int(h), _) => h
      }
      assertEquals(
        Set("Aa".hashCode, "c".hashCode, "d".hashCode),
        hashes.toSet
      )
      assertEquals(hashes.size, hashes.toSet.size)

      val calls = stringMethodCalls(insts)
      assertEquals(1, calls.count(_ == "hashCode"))
      // One equals per literal, not one per literal preceding it.
      assertEquals(4, calls.count(_ == "equals"))
    }
  }
}
