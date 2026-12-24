package scala

import java.util.concurrent.atomic.AtomicInteger
import java.util.function._

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper.assumeMultithreadingIsEnabled

object LambdaTest {
  final class Meters(val value: Double) extends AnyVal

  trait Greeter {
    def name: String
    def greeting: () => String = () => s"hello $name"
  }

  trait IntToString { def convert(x: Int): String }

  class Counter(start: Int) {
    var count: Int = start
    def adder: Int => Int = x => { count += x; count }
  }

  @noinline def applyInt(f: Int => Int, x: Int): Int = f(x)
  @noinline def applyAny[A, B](f: A => B, x: A): B = f(x)
  @noinline def nonCapturing(): Int => Int = x => x * 2
  @noinline def keep[T](value: T): T = value
}

class LambdaTest {
  import LambdaTest._

  @Test def capturesOfAllPrimitiveTypes(): Unit = {
    val z = keep(true)
    val b = keep(1.toByte)
    val s = keep(2.toShort)
    val c = keep('c')
    val i = keep(3)
    val l = keep(4L)
    val f = keep(5.5f)
    val d = keep(6.25)
    val ref = keep("ref")
    val fn = () => s"$z $b $s $c $i $l $f $d $ref"
    assertEquals("true 1 2 c 3 4 5.5 6.25 ref", keep(fn)())
  }

  @Test def manyCaptures(): Unit = {
    val (a, b, c, d, e) = (keep(1), keep(2L), keep("3"), keep(4.0), keep('5'))
    val (f, g, h, i, j) = (keep(6), keep(7L), keep("8"), keep(9.0), keep('0'))
    val fn: Int => String = x => s"$x$a$b$c$d$e$f$g$h$i$j"
    assertEquals(s"0${1}${2L}3${4.0}5${6}${7L}8${9.0}0", keep(fn)(0))
  }

  @Test def capturedVarIsShared(): Unit = {
    var acc = 0
    val add: Int => Unit = x => acc += x
    List(1, 2, 3).foreach(add)
    keep(add)(10)
    assertEquals(16, acc)
  }

  @Test def capturesThis(): Unit = {
    val counter = new Counter(5)
    val f = counter.adder
    assertEquals(8, applyInt(f, 3))
    assertEquals(10, applyInt(f, 2))
    assertEquals(10, counter.count)
  }

  @Test def lambdaInTrait(): Unit = {
    val g = new Greeter { def name = "scala" }
    assertEquals("hello scala", keep(g.greeting)())
  }

  @Test def nonCapturingLambdas(): Unit = {
    val f = nonCapturing()
    val g = nonCapturing()
    assertEquals(42, applyInt(f, 21))
    assertEquals(f(4), g(4))
    // Identity of non-capturing lambdas is unspecified, they might be shared
    assertTrue(f.isInstanceOf[Function1[_, _]])
  }

  @Test def specializedFunctions(): Unit = {
    val f2: (Int, Long) => Double = (a, b) => a + b + 0.5
    assertEquals(3.5, keep(f2)(1, 2L), 0.0)
    val pred: Int => Boolean = _ > 3
    assertTrue(keep(pred)(4))
    assertFalse(keep(pred)(3))
    val unit: Int => Unit = _ => ()
    assertEquals((), keep(unit)(1))
  }

  @Test def valueClassParamsAndResults(): Unit = {
    val k = keep(3.0)
    val double: Meters => Meters = m => new Meters(m.value * k)
    assertEquals(4.5, applyAny(double, new Meters(1.5)).value, 0.0)
  }

  @Test def javaFunctionalInterfaces(): Unit = {
    val k = keep(10)
    val sup: Supplier[String] = () => "s" + k
    val fn: Function[String, Integer] = s => s.length + k
    val bifn: BiFunction[Integer, Integer, Integer] = (a, b) => a * b + k
    val pred: Predicate[String] = s => s.length > k
    val cons = new AtomicInteger()
    val consumer: Consumer[Integer] = x => cons.addAndGet(x + k)
    val unary: IntUnaryOperator = x => x * k
    val cmp: java.util.Comparator[String] = (a, b) => b.compareTo(a)
    val runnable: Runnable = () => cons.addAndGet(k)

    assertEquals("s10", sup.get())
    assertEquals(13, fn.apply("abc").intValue)
    assertEquals(16, bifn.apply(2, 3).intValue)
    assertFalse(pred.test("short"))
    consumer.accept(5)
    runnable.run()
    assertEquals(25, cons.get())
    assertEquals(70, unary.applyAsInt(7))
    val arr = Array("a", "c", "b")
    java.util.Arrays.sort(arr, cmp)
    assertEquals(List("c", "b", "a"), arr.toList)
    assertEquals(140, unary.andThen(x => x * 2).applyAsInt(7))
  }

  @Test def customSam(): Unit = {
    val prefix = keep("n=")
    val conv: IntToString = x => prefix + x
    assertEquals("n=42", keep(conv).convert(42))
  }

  @Test def exceptionsPropagate(): Unit = {
    val msg = keep("boom")
    val f: Int => Int = x =>
      if (x < 0) throw new IllegalStateException(msg) else x
    assertEquals(1, applyInt(f, 1))
    val ex = assertThrows(classOf[IllegalStateException], () => applyInt(f, -1))
    assertEquals("boom", ex.getMessage)
  }

  @Test def recursiveLambda(): Unit = {
    lazy val fib: Int => Int = n => if (n < 2) n else fib(n - 1) + fib(n - 2)
    assertEquals(55, fib(10))
  }

  @Test def composition(): Unit = {
    val k = keep(3)
    val add: Int => Int = _ + k
    val mul: Int => Int = _ * k
    assertEquals(12, (add andThen mul)(1))
    assertEquals(6, (add compose mul)(1))
  }

  @Test def lambdasInLoopsAndCollections(): Unit = {
    val fs = (0 until 10).map(i => (x: Int) => x + i)
    assertEquals((0 until 10).map(_ + 1), fs.map(_(1)))
    var total = 0L
    var i = 0
    while (i < 1000) {
      val n = i
      total += applyInt(x => x + n, 1)
      i += 1
    }
    assertEquals((0 until 1000).map(_ + 1L).sum, total)
  }

  @Test def lambdasUsedFromThreads(): Unit = {
    assumeMultithreadingIsEnabled()
    val counter = new AtomicInteger()
    val threads = (1 to 4).map { i =>
      val task: Runnable = () => (1 to 1000).foreach(_ => counter.addAndGet(i))
      new Thread(task)
    }
    threads.foreach(_.start())
    threads.foreach(_.join())
    assertEquals(1000 * (1 + 2 + 3 + 4), counter.get())
  }

  @Test def lambdaClassName(): Unit = {
    val k = keep(1)
    val f: Int => Int = x => x + k
    assertTrue(f.getClass.getName, f.getClass.getName.contains("$$Lambda"))
  }
}
