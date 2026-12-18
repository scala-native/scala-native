package scala.scalanative
package compiler

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.buildinfo.ScalaNativeBuildInfo.scalaVersion
import scala.scalanative.linker.{compileAndLoad, findMethod, methodName}
import scala.scalanative.nir._

class ModuleSelfReferenceTest {

  /** A module's own methods use `this` instead of loading the module. */
  @Test def moduleRefersToItselfThroughThis(): Unit = {
    compileAndLoad(
      "Test.scala" ->
        """|object Test {
           |  var state = 0
           |  def self: Int = Test.state + Test.helper()
           |  def helper(): Int = 1
           |  def other: Int = Other.state
           |  def inLambda: () => Int = () => Test.state
           |}
           |object Other { var state = 0 }
           |""".stripMargin
    ) { defns =>
      assertEquals(Nil, moduleLoads(findMethod(defns, "self")))
      assertEquals(Seq("Other$"), moduleLoads(findMethod(defns, "other")))
      // The lambda's class is not the module: it may load it, never `this`
      val lambdaCode = defns.collect {
        case d: Defn.Define
            if d.name.top.id.startsWith("Test$$$Lambda") ||
              methodName(d.name.sig).exists(_.contains("anonfun")) =>
          d
      }
      val loads = lambdaCode.flatMap(moduleLoads)
      assertTrue(loads.toString, loads.forall(_ == "Test$"))
    }
  }

  /** `CFuncPtr` forwarders are functions of their own; on Scala 2 they call the
   *  lambda body without the module, so it does not use `this`.
   */
  @Test def externForwarderDoesNotUseOuterThis(): Unit = {
    compileAndLoad(
      "Test.scala" ->
        """|import scala.scalanative.unsafe._
           |object Test {
           |  var state = 42
           |  val fn: CFuncPtr0[Int] = () => state
           |}
           |""".stripMargin
    ) { defns =>
      val forwarders = defns.collect {
        case d: Defn.Define if d.name.sig.show.contains("extern$forwarder") => d
      }
      assertTrue(forwarders.nonEmpty)
      for (d <- forwarders) {
        val defined = d.insts.flatMap {
          case Inst.Label(_, params) => params.map(_.id)
          case Inst.Let(id, _, _)    => Seq(id)
          case _                     => Nil
        }.toSet
        val used = d.insts
          .flatMap {
            case Inst.Let(_, Op.Call(_, _, args), _) => args
            case _                                   => Nil
          }
          .collect { case v: Val.Local => v.id }
        assertTrue(d.show, used.forall(defined))
      }
      if (scalaVersion.startsWith("2.")) {
        val body = findMethod(defns, "$anonfun$fn$1")
        assertEquals(body.show, Seq("Test$"), moduleLoads(body))
      }
    }
  }

  private def moduleLoads(d: Defn.Define): Seq[String] = d.insts.collect {
    case Inst.Let(_, Op.Module(name), _) => name.id
  }
}
