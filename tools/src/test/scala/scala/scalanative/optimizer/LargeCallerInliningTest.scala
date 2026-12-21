package scala.scalanative
package optimizer

import org.junit.Assert._
import org.junit._

import scala.scalanative.OptimizerSpec
import scala.scalanative.build.Mode

/** A caller over `maxCallerSize` inlines call-sized callees only. */
class LargeCallerInliningTest extends OptimizerSpec {

  private def methodName(sig: nir.Sig): String =
    sig.unmangled match {
      case nir.Sig.Duplicate(of, _)   => methodName(of)
      case nir.Sig.Method(name, _, _) => name
      case other                      => other.mangle
    }

  private def allocs(defn: nir.Defn.Define): Seq[String] =
    defn.insts.collect {
      case nir.Inst.Let(_, nir.Op.Classalloc(nir.Global.Top(id), _), _) => id
    }

  private def calls(defn: nir.Defn.Define): Seq[String] =
    defn.insts.collect {
      case nir.Inst.Let(
            _,
            nir.Op.Call(
              _,
              nir.Val.Global(nir.Global.Member(nir.Global.Top(id), sig), _),
              _
            ),
            _
          ) =>
        s"$id.${methodName(sig)}"
    }

  private val sources = Map(
    "Test.scala" ->
      """|sealed trait V
         |final case class Num(d: Double) extends V
         |final case class Str(s: String) extends V
         |final case class Pair(l: V, r: V)
         |final class Cell(private var v: Int) {
         |  def get: Int = v
         |  def set(x: Int): Unit = v = x
         |}
         |
         |// Only finished blocks count for the limit, hence the branch on `n`
         |object Test {
         |  var saved: AnyRef = _
         |
         |  @noinline def sink(x: AnyRef): Unit = { saved = x }
         |  @noinline def fail(l: V, r: V): Int = -1
         |
         |  @noinline def pad(x: Int): Int = x * 31
         |
         |  // Small, yet bigger than a call
         |  def mix(x: Int): Int =
         |    ((x * 31 + 7) ^ (x >>> 3)) * 17 + ((x << 2) | 5)
         |
         |  @noinline def tuple2Match(l: V, r: V, n: Int): Int = {
         |    val h = if ((n & 1) != 0) pad(n + 1) else pad(n + 2)
         |    val res = (l, r) match {
         |      case (Num(a), Num(b)) => if (a < b) 1 else 0
         |      case (Str(a), Str(b)) => a.compareTo(b)
         |      case _                => fail(l, r)
         |    }
         |    res + (h & 1)
         |  }
         |
         |  @noinline def tuple3Match(l: V, r: V, s: String, n: Int): Int = {
         |    val h = if ((n & 1) != 0) pad(n + 1) else pad(n + 2)
         |    val t = Tuple3(l, r, s)
         |    val res = t._1 match {
         |      case Num(a) => if (a < t._3.length) 1 else 0
         |      case _      => fail(t._1, t._2)
         |    }
         |    res + (h & 1)
         |  }
         |
         |  @noinline def intTuple(a: Int, b: Int, n: Int): Int = {
         |    val h = if ((n & 1) != 0) pad(n + 1) else pad(n + 2)
         |    val t = (a, b)
         |    val res = if (t._1 > t._2) t._1 - t._2 else t._2 - t._1
         |    res + (h & 1)
         |  }
         |
         |  @noinline def caseClass(l: V, r: V, n: Int): Int = {
         |    val h = if ((n & 1) != 0) pad(n + 1) else pad(n + 2)
         |    val res = Pair(l, r) match {
         |      case Pair(Num(a), Num(b)) => if (a < b) 1 else 0
         |      case Pair(Str(a), Str(b)) => a.compareTo(b)
         |      case _                    => fail(l, r)
         |    }
         |    res + (h & 1)
         |  }
         |
         |  @noinline def option(l: V, n: Int): Int = {
         |    val h = if ((n & 1) != 0) pad(n + 1) else pad(n + 2)
         |    val o: Option[V] = Some(l)
         |    val res = o match {
         |      case Some(Num(a)) => if (a < 0) 1 else 0
         |      case _            => fail(l, l)
         |    }
         |    res + (h & 1)
         |  }
         |
         |  @noinline def getters(c: Cell, n: Int): Int = {
         |    val h = if ((n & 1) != 0) pad(n + 1) else pad(n + 2)
         |    c.set(c.get + 1)
         |    c.get + (h & 1)
         |  }
         |
         |  @noinline def biggerCallee(x: Int, n: Int): Int = {
         |    val h = if ((n & 1) != 0) pad(n + 1) else pad(n + 2)
         |    mix(x) + (h & 1)
         |  }
         |
         |  // As small as a call, but what it calls could be inlined in turn
         |  def forward(c: Cell, x: Int): Int = work(c, x)
         |  def work(c: Cell, x: Int): Int = {
         |    c.set(c.get * 31 + x)
         |    c.set(c.get ^ (c.get >>> 3))
         |    c.set(c.get * 17 + (x << 2))
         |    c.set(c.get ^ (c.get >>> 5))
         |    c.get
         |  }
         |
         |  @noinline def forwarder(x: Int, n: Int): Int = {
         |    val h = if ((n & 1) != 0) pad(n + 1) else pad(n + 2)
         |    forward(new Cell(x), x) + (h & 1)
         |  }
         |
         |  @noinline def biggerCalleeSmallCaller(x: Int): Int =
         |    mix(x) + 1
         |
         |  @noinline def escapeToField(l: V, r: V, n: Int): Int = {
         |    val h = if ((n & 1) != 0) pad(n + 1) else pad(n + 2)
         |    saved = (l, r)
         |    h
         |  }
         |
         |  @noinline def escapeToCall(l: V, r: V, n: Int): Int = {
         |    val h = if ((n & 1) != 0) pad(n + 1) else pad(n + 2)
         |    sink(Pair(l, r))
         |    h
         |  }
         |
         |  def main(args: Array[String]): Unit = {
         |    val n = args.length
         |    val a: V = Num(n.toDouble)
         |    val b: V = Str("x")
         |    println(tuple2Match(a, b, n))
         |    println(tuple3Match(a, b, "s", n))
         |    println(intTuple(n, n + 1, n))
         |    println(caseClass(a, b, n))
         |    println(option(a, n))
         |    println(getters(new Cell(n), n))
         |    println(biggerCallee(n, n))
         |    println(forwarder(n, n))
         |    println(biggerCalleeSmallCaller(n))
         |    println(escapeToField(a, b, n))
         |    println(escapeToCall(a, b, n))
         |  }
         |}
         |""".stripMargin
  )

  private def check(mode: Mode): Unit =
    optimize(
      entry = "Test",
      setupConfig = _.withMode(mode).withOptimizerConfig(
        _.withMaxCallerSize(4)
      ),
      sources = sources
    ) {
      case (_, result) =>
        def method(name: String) = optimizedMethod(result.defns, "Test$", name)
        def callsOf(name: String) = calls(method(name))

        val expectedCalls =
          Set("Test$.pad", "Test$.fail", "java.lang.String.compareTo")
        Seq(
          "tuple2Match",
          "tuple3Match",
          "intTuple",
          "caseClass",
          "option",
          "getters"
        ).foreach { name =>
          assertEquals(s"allocations of $name", Nil, allocs(method(name)))
          assertEquals(
            s"calls of $name",
            Nil,
            callsOf(name).filterNot(expectedCalls)
          )
        }

        // The limit holds for a callee that would grow the caller
        assertContains("over the limit", "Test$.mix", callsOf("biggerCallee"))
        assertContains("forwarder", "Test$.forward", callsOf("forwarder"))
        assertFalse(
          "mix is inlined into a caller under the limit",
          callsOf("biggerCalleeSmallCaller").contains("Test$.mix")
        )

        assertEquals(
          "a stored tuple is allocated",
          Seq("scala.Tuple2"),
          allocs(method("escapeToField"))
        )
        assertEquals(
          "an object passed to a call is allocated",
          Seq("Pair"),
          allocs(method("escapeToCall"))
        )
    }

  @Test def releaseFast(): Unit = check(Mode.releaseFast)
  @Test def releaseFull(): Unit = check(Mode.releaseFull)
  @Test def releaseSize(): Unit = check(Mode.releaseSize)
}
