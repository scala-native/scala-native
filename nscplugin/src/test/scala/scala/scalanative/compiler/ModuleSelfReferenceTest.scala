package scala.scalanative
package compiler

import org.junit.Assert._
import org.junit.Test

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

  /** The extern forwarder of a `CFuncPtr` lambda passes the module itself. */
  @Test def externForwarderLoadsTheModule(): Unit = {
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
      for (d <- forwarders)
        assertEquals(d.show, Seq("Test$"), moduleLoads(d))
    }
  }

  private def moduleLoads(d: Defn.Define): Seq[String] = d.insts.collect {
    case Inst.Let(_, Op.Module(name), _) => name.id
  }
}
