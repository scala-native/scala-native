package scala.scalanative
package optimizer

import org.junit.Assert._
import org.junit._

import scala.scalanative.OptimizerSpec
import scala.scalanative.build.Mode

/** Non-escaping virtual Tuple2 instances cross control-flow merges by fields
 *  (#5807).
 */
class MergeVirtualTuplesTest extends OptimizerSpec {

  private val sources = Map(
    "Test.scala" ->
      """|object Test {
         |  @noinline def branchInts(flag: Boolean, a: Int, b: Int): Int = {
         |    val t = if (flag) (a, b) else (b, a)
         |    t._1 - t._2
         |  }
         |
         |  @noinline def branchRefs(flag: Boolean, a: String, b: String): String = {
         |    val t = if (flag) (a, b) else (b, a)
         |    t._1 + t._2
         |  }
         |
         |  @noinline def branchNested(flag: Boolean, a: Int, b: Int): Int = {
         |    val t = if (flag) ((a, b), a + b) else ((b, a), a - b)
         |    t._1._1 + t._1._2 + t._2
         |  }
         |
         |  @noinline def escaping(flag: Boolean, a: Int, b: Int): (Int, Int) =
         |    if (flag) (a, b) else (b, a)
         |
         |  @noinline def aliased(flag: Boolean, a: Int, b: Int): Boolean = {
         |    val t = if (flag) (a, b) else (b, a)
         |    val u = t
         |    t eq u
         |  }
         |
         |  @noinline def survivingIdentity(flag: Boolean, a: Int, b: Int): Boolean = {
         |    val t1 = (a, b)
         |    val t2 = (b, a)
         |    val c = if (flag) t1 else t2
         |    c eq t1
         |  }
         |
         |  def main(args: Array[String]): Unit = {
         |    val n = args.length
         |    val f = n > 0
         |    println(branchInts(f, n, n + 1))
         |    println(branchRefs(f, "a", "b"))
         |    println(branchNested(f, n, n + 1))
         |    println(escaping(f, n, n + 1))
         |    println(aliased(f, n, n + 1))
         |    println(survivingIdentity(f, n, n + 1))
         |  }
         |}
         |""".stripMargin
  )

  private def tupleAllocs(defn: nir.Defn.Define): Seq[nir.Op.Classalloc] =
    defn.insts.collect {
      case nir.Inst.Let(_, op: nir.Op.Classalloc, _)
          if op.name.id.startsWith("scala.Tuple2") =>
        op
    }

  private def withMethod(name: String, modes: Mode*)(
      f: (Mode, nir.Defn.Define) => Unit
  ): Unit =
    modes.foreach { mode =>
      optimize("Test", sources, _.withMode(mode)) {
        case (_, result) =>
          f(mode, optimizedMethod(result.defns, "Test$", name))
      }
    }

  private def checkTupleAllocs(name: String, expected: Int): Unit =
    withMethod(name, Mode.releaseFast, Mode.releaseFull) { (mode, defn) =>
      assertEquals(s"$mode\n${defn.show}", expected, tupleAllocs(defn).size)
    }

  @Test def branchIntTuples(): Unit = checkTupleAllocs("branchInts", 0)
  @Test def branchRefTuples(): Unit = checkTupleAllocs("branchRefs", 0)
  @Test def branchNestedTuples(): Unit = checkTupleAllocs("branchNested", 0)
  @Test def escapingMergedTuple(): Unit = checkTupleAllocs("escaping", 1)

  @Test def aliasesOfMergedTuple(): Unit =
    withMethod("aliased", Mode.releaseFull) { (_, defn) =>
      assertEquals(defn.show, Seq(nir.Val.True), returned(defn))
    }

  @Test def identityOfSurvivingTuple(): Unit =
    withMethod("survivingIdentity", Mode.releaseFull) { (_, defn) =>
      assertTrue(defn.show, returned(defn).forall(!_.isCanonical))
    }
}
