// Uncontended monitor microbenchmark. Copy over sandbox/src/main/scala/Test.scala and run
//   SCALANATIVE_MODE=release-fast sbt sandbox3/run
// Single thread; prints the best of 7 runs per case, in ns per iteration.
object Test {
  final class Counter { var value = 0L }

  @noinline def single(lock: AnyRef, c: Counter, n: Int): Unit = {
    var i = 0
    while (i < n) { lock.synchronized { c.value += 1 }; i += 1 }
  }
  @noinline def nested(a: AnyRef, b: AnyRef, c: Counter, n: Int): Unit = {
    var i = 0
    while (i < n) { a.synchronized { b.synchronized { c.value += 1 } }; i += 1 }
  }
  @noinline def recursive(lock: AnyRef, c: Counter, n: Int): Unit = {
    var i = 0
    while (i < n) {
      lock.synchronized { lock.synchronized { c.value += 1 } }; i += 1
    }
  }
  @noinline def noLock(c: Counter, n: Int): Unit = {
    var i = 0
    while (i < n) { c.value += opaque(i); i += 1 }
  }
  @noinline def opaque(i: Int): Int = 1

  def bench(name: String, n: Int)(body: => Unit): Unit = {
    var best = Long.MaxValue
    var run = 0
    while (run < 7) {
      val start = System.nanoTime()
      body
      val took = System.nanoTime() - start
      if (took < best) best = took
      run += 1
    }
    println(f"$name%-34s ${best.toDouble / n}%7.2f ns/iter")
  }

  def main(args: Array[String]): Unit = {
    val n = 20000000
    val c = new Counter
    val a, b = new Object
    val inflated = new Object
    inflated.synchronized(inflated.wait(1))
    // A second thread makes sure the runtime is really multithreaded
    val t = new Thread(() => ()); t.start(); t.join()
    bench("loop with a call, no lock", n)(noLock(c, n))
    bench("lightweight enter+exit", n)(single(a, c, n))
    bench("two nested lightweight locks", n)(nested(a, b, c, n))
    bench("recursive lightweight (depth 2)", n)(recursive(a, c, n))
    bench("inflated monitor enter+exit", n)(single(inflated, c, n))
    println(c.value)
  }
}
