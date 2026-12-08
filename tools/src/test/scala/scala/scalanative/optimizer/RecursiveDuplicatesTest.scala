package scala.scalanative
package optimizer

import org.junit.Assert._
import org.junit._

import scala.scalanative.OptimizerSpec
import scala.scalanative.build.Mode

/** Recursive calls of a specialized method target its specialization. */
class RecursiveDuplicatesTest extends OptimizerSpec {

  private val sources = Map(
    "Test.scala" ->
      """|import scala.scalanative.runtime.Intrinsics
         |object Test {
         |  class C
         |  @noinline def rec(x: Any, n: Int): Int =
         |    if (n == 0) x.hashCode() else rec(x, n - 1) + 1
         |  // Fails to optimize after its call of `helper` was visited
         |  @noinline def bails(x: Any, n: Int): Int = {
         |    val r = if (n > 0) helper(x, n - 1) else x.hashCode()
         |    r + Intrinsics.castRawPtrToInt(Intrinsics.castLongToRawPtr(1L))
         |  }
         |  @noinline def helper(x: Any, n: Int): Int = bails(x, n) + 1
         |  def main(args: Array[String]): Unit = {
         |    println(rec(new C, args.length))
         |    println(bails(new C, args.length))
         |    println(helper(new C, args.length))
         |  }
         |}
         |""".stripMargin
  )

  private def isDuplicate(name: nir.Global): Boolean = name match {
    case nir.Global.Member(_, sig) => sig.isDuplicate
    case _                         => false
  }

  private def callTargets(defn: nir.Defn.Define): Seq[nir.Global] =
    defn.insts.collect {
      case nir.Inst.Let(_, nir.Op.Call(_, nir.Val.Global(name, _), _), _) =>
        name
    }

  private def releaseFull(fn: Seq[nir.Defn.Define] => Unit): Unit =
    optimize("Test", sources, _.withMode(Mode.releaseFull)) {
      case (_, result) =>
        fn(result.defns.collect { case defn: nir.Defn.Define => defn })
    }

  @Test def recursiveCallKeepsSpecialization(): Unit = releaseFull { defns =>
    val rec = optimizedMethod(defns, "Test$", "rec")
    assertTrue(rec.show, isDuplicate(rec.name))
    assertTrue(rec.show, callTargets(rec).contains(rec.name))
  }

  @Test def duplicateFailingToOptimizeIsDefined(): Unit = releaseFull { defns =>
    val bails = defns.filter(_.name.show.contains("D5bails"))
    assertTrue(
      "expected to bail out",
      bails.exists(_.attrs.opt.isInstanceOf[nir.Attr.BailOpt])
    )
    val defined = defns.map(_.name: nir.Global).toSet
    val missing = for {
      defn <- defns
      target <- callTargets(defn)
      if isDuplicate(target) && !defined.contains(target)
    } yield s"${target.show} called from ${defn.name.show}"
    assertEquals(Nil, missing)
  }
}
