package scala.scalanative
package optimizer

import org.junit.Assert._
import org.junit._

import scala.scalanative.OptimizerSpec
import scala.scalanative.build.Mode

/** Scalar replacement of non-escaping `scala.Tuple2` allocations in Interflow.
 */
class Tuple2SraTest extends OptimizerSpec {

  private val Tuple2Global = nir.Global.Top("scala.Tuple2")
  private val Tuple2ModuleGlobal = nir.Global.Top("scala.Tuple2$")

  private def tuple2Allocs(defn: nir.Defn.Define): Seq[nir.Op.Classalloc] =
    defn.insts.collect {
      case nir.Inst.Let(_, op @ nir.Op.Classalloc(`Tuple2Global`, _), _) => op
    }

  private def tuple2ApplyCalls(defn: nir.Defn.Define): Seq[nir.Op.Call] =
    defn.insts
      .collect {
        case nir.Inst.Let(
              _,
              op @ nir.Op.Call(_, nir.Val.Global(m: nir.Global.Member, _), _),
              _
            ) if m.owner == Tuple2ModuleGlobal =>
          val base = m.sig.unmangled match {
            case nir.Sig.Duplicate(inner, _) => inner.unmangled
            case other                       => other
          }
          base match {
            case nir.Sig.Method("apply", _, _) => Some(op)
            case _                             => None
          }
      }
      .flatten

  private def withSmallCallerBudget(
      mode: Mode
  ): build.NativeConfig => build.NativeConfig =
    _.withMode(mode).withOptimizerConfig(
      _.withMaxCallerSize(16)
    )

  private val sources = Map(
    "Test.scala" ->
      """|sealed trait V
         |final case class Num(d: Double) extends V
         |final case class Str(s: String) extends V
         |final case class Arr(xs: Array[V]) extends V
         |
         |object Test {
         |  var saved: AnyRef = _
         |
         |  @noinline def sink(x: AnyRef): Unit = { saved = x }
         |  @noinline def fail(l: V, r: V): Int = -1
         |
         |  @noinline def pad(x: Int): Int = {
         |    var acc = x
         |    acc = acc * 31 + 1
         |    acc = acc * 31 + 2
         |    acc = acc * 31 + 3
         |    acc = acc * 31 + 4
         |    acc = acc * 31 + 5
         |    acc
         |  }
         |
         |  // Non-escaping tuple match in a caller over maxCallerSize.
         |  @noinline def nonEscapingMatch(l: V, r: V, n: Int): Int = {
         |    var h = n
         |    // Branch so prior blocks finalize before the Tuple2 operation
         |    // and MergeProcessor.currentSize() exceeds maxCallerSize.
         |    if ((n & 1) != 0) h += pad(h + 1) else h += pad(h + 2)
         |    if ((n & 2) != 0) h += pad(h + 3) else h += pad(h + 4)
         |    if ((n & 4) != 0) h += pad(h + 5) else h += pad(h + 6)
         |    if ((n & 8) != 0) h += pad(h + 7) else h += pad(h + 8)
         |    val res = (l, r) match {
         |      case (Num(a), Num(b)) => if (a < b) 1 else 0
         |      case (Str(a), Str(b)) => a.compareTo(b)
         |      case (Arr(a), Arr(b)) => a.length - b.length
         |      case _                => fail(l, r)
         |    }
         |    res + (h & 0)
         |  }
         |
         |  @noinline def nonEscapingApplyMatch(l: V, r: V, n: Int): Int = {
         |    var h = n
         |    // Branch so prior blocks finalize before the Tuple2 operation
         |    // and MergeProcessor.currentSize() exceeds maxCallerSize.
         |    if ((n & 1) != 0) h += pad(h + 1) else h += pad(h + 2)
         |    if ((n & 2) != 0) h += pad(h + 3) else h += pad(h + 4)
         |    if ((n & 4) != 0) h += pad(h + 5) else h += pad(h + 6)
         |    if ((n & 8) != 0) h += pad(h + 7) else h += pad(h + 8)
         |    val t = Tuple2.apply(l, r)
         |    val res = t._1 match {
         |      case Num(a) =>
         |        t._2 match {
         |          case Num(b) => if (a < b) 1 else 0
         |          case _      => fail(l, r)
         |        }
         |      case Str(a) =>
         |        t._2 match {
         |          case Str(b) => a.compareTo(b)
         |          case _      => fail(l, r)
         |        }
         |      case _ => fail(l, r)
         |    }
         |    res + (h & 0)
         |  }
         |
         |  @noinline def escapeToField(l: V, r: V): Unit = {
         |    saved = (l, r)
         |  }
         |
         |  @noinline def escapeByReturn(l: V, r: V): (V, V) =
         |    (l, r)
         |
         |  @noinline def escapeToCall(l: V, r: V): Unit =
         |    sink((l, r))
         |
         |  @noinline def escapeViaProduct(l: V, r: V): Any = {
         |    val p: Product = (l, r)
         |    p.productElement(0)
         |  }
         |
         |  @noinline def escapeViaHashCode(l: V, r: V): Int = {
         |    val t = (l, r)
         |    t.hashCode()
         |  }
         |
         |  @noinline def mergeDistinctTuples(
         |      flag: Boolean,
         |      a: V,
         |      b: V,
         |      c: V,
         |      d: V
         |  ): Boolean = {
         |    val t = if (flag) (a, b) else (c, d)
         |    t._1 eq a
         |  }
         |
         |  @noinline def eqWithExternal(l: V, r: V, ext: AnyRef): Boolean = {
         |    val t = (l, r)
         |    t eq ext
         |  }
         |
         |  @noinline def eqAfterEscape(l: V, r: V, ext: AnyRef): Boolean = {
         |    val t = (l, r)
         |    sink(t)
         |    t eq ext
         |  }
         |
         |  @noinline def escapeInCatch(l: V, r: V, thr: Boolean): AnyRef = {
         |    val t = (l, r)
         |    try {
         |      if (thr) throw new RuntimeException("boom")
         |      t._1
         |    } catch {
         |      case _: RuntimeException => t
         |    }
         |  }
         |
         |  def main(args: Array[String]): Unit = {
         |    val a: V = Num(args.length.toDouble)
         |    val b: V = Str("x")
         |    val c: V = Arr(Array(a))
         |    println(nonEscapingMatch(a, b, args.length))
         |    println(nonEscapingApplyMatch(a, b, args.length))
         |    escapeToField(a, b)
         |    println(escapeByReturn(a, b))
         |    escapeToCall(a, b)
         |    println(escapeViaProduct(a, b))
         |    println(escapeViaHashCode(a, b))
         |    println(mergeDistinctTuples(args.length > 0, a, b, c, a))
         |    println(eqWithExternal(a, b, saved))
         |    println(eqAfterEscape(a, b, saved))
         |    println(escapeInCatch(a, b, args.length > 1))
         |  }
         |}
         |""".stripMargin
  )

  private def runSuite(mode: Mode)(
      check: Map[String, nir.Defn.Define] => Unit
  ): Unit = {
    optimize(
      entry = "Test",
      setupConfig = withSmallCallerBudget(mode),
      sources = sources
    ) {
      case (_, result) =>
        val methods = result.defns
          .collect {
            case d: nir.Defn.Define =>
              d.name match {
                case nir.Global.Member(nir.Global.Top("Test$"), sig) =>
                  val base = sig.unmangled match {
                    case nir.Sig.Duplicate(inner, _) => inner.unmangled
                    case other                       => other
                  }
                  base match {
                    case nir.Sig.Method(name, _, _) => Some(name -> d)
                    case _                          => None
                  }
                case _ => None
              }
          }
          .flatten
          .toMap
        check(methods)
    }
  }

  @Test def tuple2SraInReleaseFast(): Unit = runSuite(Mode.releaseFast) { m =>
    assertEquals(
      "non-escaping (l, r) match must eliminate Tuple2 above maxCallerSize",
      0,
      tuple2Allocs(m("nonEscapingMatch")).size
    )
    assertEquals(
      "non-escaping (l, r) match must not retain Tuple2$.apply call",
      0,
      tuple2ApplyCalls(m("nonEscapingMatch")).size
    )
    assertEquals(
      "non-escaping Tuple2.apply must eliminate Tuple2 above maxCallerSize",
      0,
      tuple2Allocs(m("nonEscapingApplyMatch")).size
    )
    assertEquals(
      "non-escaping Tuple2.apply must not retain Tuple2$.apply call",
      0,
      tuple2ApplyCalls(m("nonEscapingApplyMatch")).size
    )
    assertTrue(
      "storing Tuple2 in heap field must retain allocation",
      tuple2Allocs(m("escapeToField")).nonEmpty
    )
    assertTrue(
      "returning Tuple2 must retain allocation",
      tuple2Allocs(m("escapeByReturn")).nonEmpty
    )
    assertTrue(
      "passing Tuple2 to uninlined call must retain allocation",
      tuple2Allocs(m("escapeToCall")).nonEmpty
    )
    assertTrue(
      "generic Product call on Tuple2 must retain allocation",
      tuple2Allocs(m("escapeViaProduct")).nonEmpty
    )
    assertTrue(
      "hashCode call on Tuple2 must retain allocation",
      tuple2Allocs(m("escapeViaHashCode")).nonEmpty
    )
    assertTrue(
      "merging distinct Tuple2 allocations must retain allocation",
      tuple2Allocs(m("mergeDistinctTuples")).nonEmpty
    )
    assertEquals(
      "eq with external ref on non-escaping Tuple2 folds without allocation",
      0,
      tuple2Allocs(m("eqWithExternal")).size
    )
    assertEquals(
      "eq with external ref must not retain Tuple2$.apply call",
      0,
      tuple2ApplyCalls(m("eqWithExternal")).size
    )
    assertTrue(
      "eq after escape must retain allocation",
      tuple2Allocs(m("eqAfterEscape")).nonEmpty
    )
    assertTrue(
      "Tuple2 escaping via catch handler must retain allocation",
      tuple2Allocs(m("escapeInCatch")).nonEmpty
    )
  }

  @Test def tuple2SraInReleaseFull(): Unit = runSuite(Mode.releaseFull) { m =>
    assertEquals(
      "non-escaping (l, r) match must eliminate Tuple2 above maxCallerSize",
      0,
      tuple2Allocs(m("nonEscapingMatch")).size
    )
    assertEquals(
      "non-escaping (l, r) match must not retain Tuple2$.apply call",
      0,
      tuple2ApplyCalls(m("nonEscapingMatch")).size
    )
    assertEquals(
      "non-escaping Tuple2.apply must eliminate Tuple2 above maxCallerSize",
      0,
      tuple2Allocs(m("nonEscapingApplyMatch")).size
    )
    assertEquals(
      "non-escaping Tuple2.apply must not retain Tuple2$.apply call",
      0,
      tuple2ApplyCalls(m("nonEscapingApplyMatch")).size
    )
    assertTrue(
      "storing Tuple2 in heap field must retain allocation",
      tuple2Allocs(m("escapeToField")).nonEmpty
    )
    assertTrue(
      "returning Tuple2 must retain allocation",
      tuple2Allocs(m("escapeByReturn")).nonEmpty
    )
    assertTrue(
      "passing Tuple2 to uninlined call must retain allocation",
      tuple2Allocs(m("escapeToCall")).nonEmpty
    )
    assertTrue(
      "Tuple2 escaping via catch handler must retain allocation",
      tuple2Allocs(m("escapeInCatch")).nonEmpty
    )
  }
}
