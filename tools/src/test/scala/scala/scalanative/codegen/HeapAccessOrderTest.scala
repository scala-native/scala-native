package scala.scalanative.codegen

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.nir

/** Memory orders of lowered field and array accesses. */
class HeapAccessOrderTest extends CodeGenSpec {

  private val source = Map(
    "Main.scala" ->
      """|class Box {
         |  var i: Int = 0
         |  var d: Double = 0.0
         |  var z: Boolean = false
         |  var r: AnyRef = null
         |  @volatile var v: Int = 0
         |}
         |object Main {
         |  @noinline def touch(b: Box, ints: Array[Int], refs: Array[AnyRef]): Int = {
         |    b.i = b.i + 1
         |    b.d = b.d * 2
         |    b.z = !b.z
         |    b.r = refs(0)
         |    refs(1) = b.r
         |    ints(0) = ints(1) + ints.length + b.v
         |    b.v = 3
         |    b.i
         |  }
         |  def main(args: Array[String]): Unit =
         |    println(touch(new Box, new Array[Int](2), new Array[AnyRef](2)))
         |}""".stripMargin
  )

  /** (type, memory order) of every load and store of `Main.touch`. */
  private def accesses: Seq[(nir.Type, Option[nir.MemoryOrder])] =
    lowered("Main", source) { defns =>
      val touch = defns.collectFirst {
        case defn: nir.Defn.Define if defn.name.show.contains("touch") => defn
      }
      assertTrue("Main.touch not found", touch.isDefined)
      touch.get.insts.collect {
        case nir.Inst.Let(_, nir.Op.Load(ty, _, order, _, _), _) => (ty, order)
        case nir.Inst.Let(_, nir.Op.Store(ty, _, _, order, _, _), _) =>
          (ty, order)
      }
    }

  @Test def primitivesArePlainReferencesUnorderedVolatilesSeqCst(): Unit = {
    val all = accesses
    def orders(p: nir.Type => Boolean) =
      all.collect { case (ty, order) if p(ty) => order }.toSet
    val primitives = orders {
      case nir.Type.Int | nir.Type.Double | nir.Type.Byte => true
      case _                                              => false
    }
    assertEquals(Set(None, Some(nir.MemoryOrder.SeqCst)), primitives)
    // The load and the store of the volatile field
    assertEquals(
      2,
      all.count(_ == ((nir.Type.Int, Some(nir.MemoryOrder.SeqCst))))
    )
    val references = orders(_.isInstanceOf[nir.Type.RefKind])
    assertEquals(Set(Some(nir.MemoryOrder.Unordered)), references)
    // Booleans of objects are accessed as bytes
    assertFalse(all.exists(_._1 == nir.Type.Bool))
  }
}
