package scala.scalanative
package optimizer

import scala.concurrent.Await
import scala.concurrent.duration.Duration

import org.junit.Assert._
import org.junit._

import scala.scalanative.OptimizerSpec
import scala.scalanative.build.BuildThreads.Implicits.global
import scala.scalanative.build.{Mode, ScalaNative}
import scala.scalanative.linker.ReachabilityAnalysis

/** Recursive calls of a specialized method target its specialization. */
class RecursiveDuplicatesTest extends OptimizerSpec {

  private val sources = Map(
    "Test.scala" ->
      """|import scala.scalanative.runtime.Intrinsics
         |object Test {
         |  class C
         |  @noinline def rec(x: Any, n: Int): Int =
         |    if (n == 0) x.hashCode() else rec(x, n - 1) + 1
         |  // Fails to optimize after its call of `helper` was visited, see
         |  // `failingToOptimize`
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

  /** Replaces the cast to a pointer in `bails` with an operation that the
   *  optimizer does not support, the compiler plugin never emits one.
   */
  private def failingToOptimize(
      linked: ReachabilityAnalysis.Result
  ): ReachabilityAnalysis.Result = {
    val defns = linked.defns.map {
      case defn: nir.Defn.Define if defn.name.show.contains("D5bails") =>
        val insts = defn.insts.map {
          case let @ nir.Inst.Let(_, conv: nir.Op.Conv, _)
              if conv.conv == nir.Conv.Inttoptr =>
            let.copy(op = nir.Op.As(nir.Type.Ptr, nir.Val.Null))(
              let.pos,
              let.scopeId
            )
          case inst => inst
        }
        defn.copy(insts = insts)(defn.pos)
      case defn => defn
    }
    new ReachabilityAnalysis.Result(
      infos = linked.infos,
      entries = linked.entries,
      links = linked.links,
      linkCppRuntime = linked.linkCppRuntime,
      preprocessorDefinitions = linked.preprocessorDefinitions,
      defns = defns,
      dynsigs = linked.dynsigs,
      dynimpls = linked.dynimpls,
      resolvedVals = linked.resolvedVals,
      foundServiceProviders = linked.foundServiceProviders
    )
  }

  private def releaseFull(fn: Seq[nir.Defn.Define] => Unit): Unit =
    link("Test", sources, _.withMode(Mode.releaseFull)) {
      case (config, linked) =>
        val optimized = ScalaNative.optimize(config, failingToOptimize(linked))
        val result = Await.result(optimized, Duration.Inf)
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
