import java.util.concurrent.atomic.{AtomicBoolean, AtomicLong}
import java.util.concurrent.{ConcurrentHashMap, CountDownLatch, TimeUnit}
import java.{util => ju}

import scala.collection.mutable

import scala.scalanative.unsafe.{extern, name}
import scala.scalanative.unsigned._

// The program inspected by lldb_checks.py. A line marked `// break: <name>`
// is where the checks of that name run.

case class Point(x: Int, y: Int)
case class Person(name: String, age: Int, nick: Option[String])

trait Shape { def area: Double }
final class Circle(val radius: Double) extends Shape {
  def area: Double = math.Pi * radius * radius
}

class Animal(val name: String, var legs: Int)
class Dog(name: String, val breed: String) extends Animal(name, 4)

// Fields whose static type says little about the object they refer to
class Holder(val any: Any, val shape: Shape, val missing: String)

// Keys that all land in one bucket of a hash trie
final case class Colliding(id: Int) {
  override def hashCode(): Int = 42
}

object Registry {
  var counter: Int = 42
  val label: String = "registry"
}

// See src/main/resources/scala-native/unrelated_fault.c
@extern object UnrelatedFault {
  @name("lldb_fixture_unrelated_fault") def raise(): Unit = extern
}

object Test {
  @noinline def sink(values: Any*): Unit = if (values.isEmpty) println("empty")
  // Where the debugger stops: every local variable of the caller is defined
  @noinline def pause(): Unit = ()

  def main(args: Array[String]): Unit = {
    // Run on its own, by `lldbCheck unrelated-fault`: the program crashes
    if (args.contains("unrelated-fault")) UnrelatedFault.raise()
    primitives(args.length)
    objects(args.length)
    collections(args.length)
    handlers(args.length)
    lambdas(args.length)
    outer(args.length)
    breakTarget(args.length)
    stepping(args.length)
    exceptions(args.length)
    safepoints(args.length)
    threads(args.length)
    deadlock(args.length)
    virtualThreads(args.length)
    println("done")
  }

  @noinline def parkedDeep(latch: CountDownLatch, depth: Int): Int = {
    val marker = 40 + depth
    // Not a tail call: three frames
    if (depth < 2) parkedDeep(latch, depth + 1) + marker
    else {
      latch.await()
      marker
    }
  }

  // An unmounted virtual thread has its frames on a stack that no thread of
  // the system runs. There are none with Scala 2.
  @noinline def virtualThreads(n: Int): Unit = {
    val latch = new CountDownLatch(1)
    val suspendedLock, mountedLock = new Object
    val threads = VirtualThreads.start(latch, suspendedLock, n)
    while (threads.exists(_.getState() != Thread.State.WAITING)) Thread.sleep(1)
    val mounted = VirtualThreads.startMounted(latch, mountedLock)
    pause() // break: virtual
    latch.countDown()
    (threads ++ mounted).foreach(_.join())
  }

  @noinline def threads(n: Int): Unit = {
    val lock = new Object
    val latch = new CountDownLatch(1)
    val parked = new Thread(() => latch.await(), "parked-worker")
    val blocked = new Thread(() => lock.synchronized(sink(n)), "blocked-worker")
    val waiting =
      new Thread(() => latch.synchronized(latch.wait()), "waiting-worker")
    waiting.setDaemon(true)
    lock.synchronized {
      Seq(parked, blocked, waiting).foreach(_.start())
      while (parked.getState() != Thread.State.WAITING ||
          blocked.getState() != Thread.State.BLOCKED ||
          waiting.getState() != Thread.State.WAITING) Thread.sleep(1)
      pause() // break: threads
    }
    latch.countDown()
    latch.synchronized(latch.notifyAll())
    Seq(parked, blocked, waiting).foreach(_.join())
  }

  // Two daemon threads that take the same locks in opposite order; they
  // never finish, which the program does not wait for.
  @noinline def deadlock(n: Int): Unit = {
    val first, second = new Object
    val bothLocked = new CountDownLatch(2)
    def worker(name: String, outer: Object, inner: Object) = {
      val thread = new Thread(
        () =>
          outer.synchronized {
            bothLocked.countDown()
            bothLocked.await()
            inner.synchronized(sink(n))
          },
        name
      )
      thread.setDaemon(true)
      thread.start()
      thread
    }
    val threads =
      Seq(
        worker("deadlock-a", first, second),
        worker("deadlock-b", second, first)
      )
    while (threads.exists(_.getState() != Thread.State.BLOCKED)) Thread.sleep(1)
    pause() // break: deadlock
  }

  // With trap-based yieldpoints the GC stops these threads by making them
  // fault, which a debugger would report as a crash of each of them.
  @noinline def safepoints(n: Int): Long = {
    val running = new AtomicBoolean(true)
    val allocated = new AtomicLong(0)
    val started = new CountDownLatch(4)
    val threads = (0 until 4).map { i =>
      val thread = new Thread(
        () => {
          started.countDown()
          while (running.get()) {
            sink(new Array[Byte](1024 + i))
            allocated.incrementAndGet()
          }
        },
        s"allocator-$i"
      )
      thread.start()
      thread
    }
    // The collector only stops the threads that are already running
    started.await()
    var collections = n
    while (collections < 20) {
      System.gc()
      collections += 1
    }
    running.set(false)
    threads.foreach(_.join())
    pause() // break: safepoints
    allocated.get()
  }

  // Lambdas as values, and the frame of a lambda's body
  @noinline def lambdas(n: Int): Int = {
    val offset = 40 + n
    val label = "sum"
    val nonCapturing: Int => Int = x => x + 1
    val capturing: Int => Int = x => x + offset
    val inBody: Int => String = { x =>
      val sum = x + offset
      pause() // break: lambda body
      label + sum
    }
    sink(nonCapturing, capturing, inBody)
    pause() // break: lambdas
    val result = inBody(2) // break: lambda call
    val specialized = capturing(1) // break: specialized lambda call
    result.length + specialized + nonCapturing(1)
  }

  @noinline def outer(n: Int): Int = inner(n + 1, "deep")
  @noinline def inner(n: Int, label: String): Int = {
    val result = n * label.length
    pause() // break: frames
    result
  }

  // Stopped at with `sn break`
  @noinline def breakTarget(n: Int): Int = n + 1

  @noinline def stepTarget(value: Any): Int = value.hashCode()
  @noinline def stepping(n: Int): Int = {
    // Boxes the argument first: `step` must not stop in the runtime
    val stepped = stepTarget(n + 1) // break: stepping
    stepped
  }

  @noinline def thrower(n: Int): Int =
    if (n >= 0) throw new IllegalArgumentException("not negative")
    else n
  @noinline def exceptions(n: Int): Int = {
    pause() // break: exceptions
    val first =
      try thrower(n)
      catch { case _: IllegalArgumentException => -1 }
    pause() // break: thrown again
    try thrower(n)
    catch { case _: IllegalArgumentException => first }
  }

  @noinline def primitives(n: Int): Unit = {
    val int = 42 + n
    val long = 1234567890123L + n
    val double = 1.5 + n
    val float = 2.5f + n
    val bool = n == 0
    val char = ('x' + n).toChar
    val byte = (7 + n).toByte
    val short = (300 + n).toShort
    val str = "Hello, World!"
    val sub = str.substring(7)
    val empty = ""
    val unicode = "zażółć 🙂"
    val escaped = "tab\there \"quoted\""
    val nullStr: String = null
    val unused = n * 2
    // The constants they start from are not variables of their own
    var counter = 0
    counter += n + 5
    var label = "init"
    label = label + "!"
    sink(
      int,
      long,
      double,
      float,
      bool,
      char,
      byte,
      short,
      str,
      sub,
      empty,
      unicode,
      escaped,
      nullStr,
      counter,
      label
    )
    pause() // break: primitives
  }

  @noinline def objects(n: Int): Unit = {
    val boxedInt: Any = 1000 + n
    val boxedLong: Any = 42L + n
    val boxedDouble: Any = 1.5 + n
    val boxedBool: Any = n == 0
    val boxedChar: Any = ('x' + n).toChar
    val uint = (3000000000L + n).toUInt
    val some: Option[Int] = Some(1 + n)
    val someStr: Option[String] = Some("x")
    val none: Option[String] = None
    val tuple = (1 + n, "two")
    val triple = (1 + n, 2.0, "three")
    val point = Point(1 + n, 2)
    val person = Person("Ada", 36 + n, Some("ada"))
    val shape: Shape = new Circle(2.0 + n)
    val any: Any = new Dog("Rex", "collie")
    val holder = new Holder(Point(5 + n, 6), new Circle(1.0), null)
    val module = Registry
    val cls: Class[_] = classOf[String]
    val ex = new IllegalStateException("boom")
    val either: Either[String, Int] = Right(1 + n)
    val left: Either[String, Int] = Left("nope")
    val builder = new java.lang.StringBuilder("abc")
    val wideBuilder = new java.lang.StringBuilder("a\u0105c")
    sink(
      boxedInt,
      boxedLong,
      boxedDouble,
      boxedBool,
      boxedChar,
      uint,
      some,
      someStr,
      none,
      tuple,
      triple,
      point,
      person,
      shape,
      any,
      holder,
      module,
      cls,
      ex,
      either,
      left,
      builder,
      wideBuilder
    )
    pause() // break: objects
  }

  // The classes the script has a summary of its own for that the other
  // functions do not use: lldb_checks.py fails when one of them has no value
  // anywhere in this program.
  @noinline def handlers(n: Int): Unit = {
    val boxedShort: Any = (300 + n).toShort
    val boxedByte: Any = (7 + n).toByte
    val boxedFloat: Any = 2.5f + n
    val ubyte = (200 + n).toUByte
    val ushort = (60000 + n).toUShort
    val ulong = (-1L - n).toULong
    val usize = (5 + n).toUSize
    val unitHolder = new Holder((), null, null)
    val intPair = (1 + n, 2)
    val wide = (1 + n, "b", 'c', 4.0, 5L)
    val exclusive = 0 until (10 + n)
    val stepped = 1 to (9 + n) by 2
    val deepVector = (1 to 2000).toVector
    val emptySet = Set.empty[Int]
    val arraySeq = mutable.ArraySeq(1 + n, 2, 3)
    val indexed = Array("x", "y").toIndexedSeq
    val wrapped = Predef.wrapRefArray(Array("p", "q"))
    val concurrent = new ConcurrentHashMap[String, Integer]()
    concurrent.put("c", 3)
    // More keys in one bucket than it keeps in a list
    val treeBins = new ConcurrentHashMap[Colliding, Integer](128)
    (1 to 12).foreach(i => treeBins.put(Colliding(i), i))
    // Keys of different classes that are shown alike
    val alikeKeys = new ju.HashMap[Any, String]()
    alikeKeys.put(Integer.valueOf(1 + n), "int")
    alikeKeys.put(java.lang.Long.valueOf(1L + n), "long")
    val scalaBuilder = new mutable.StringBuilder("xyz")
    val thread = Thread.currentThread()
    val enumValue = TimeUnit.SECONDS
    val collidingMap = (1 to 5).map(i => Colliding(i) -> i).toMap
    val collidingSet = (1 to 5).map(i => Colliding(i)).toSet
    val bools = Array(n == 0, n != 0)
    val chars = Array('a', '\n', '\'')
    val shorts = Array[Short](1, 2)
    val longs = Array(1L + n, 2L)
    val floats = Array(0.1f + n, 1.0f)
    val doubles = Array(Double.NaN, Double.PositiveInfinity, -0.5 - n)
    val longString = "ab" * 1000
    sink(
      boxedShort,
      boxedByte,
      boxedFloat,
      ubyte,
      ushort,
      ulong,
      usize,
      unitHolder,
      intPair,
      wide,
      exclusive,
      stepped,
      deepVector,
      emptySet,
      arraySeq,
      indexed,
      wrapped,
      concurrent,
      treeBins,
      alikeKeys,
      scalaBuilder,
      thread,
      enumValue,
      collidingMap,
      collidingSet,
      bools,
      chars,
      shorts,
      longs,
      floats,
      doubles,
      longString
    )
    pause() // break: handlers
  }

  @noinline def collections(n: Int): Unit = {
    val ints = Array(1 + n, 2, 3)
    val strs = Array("a", "b")
    val objs: Array[Any] = Array(1 + n, "two", Point(3, 4))
    val bytes = Array[Byte](1, 2, 3)
    val manyInts = Array.tabulate(100)(_ + n)
    val rows = Array(Array(1 + n, 2), Array(3))
    val list = List(1 + n, 2, 3)
    val listStr = List("a", "b")
    val nil = List.empty[String]
    val longList = (1 to 1000).toList
    val nested = List(Some(1 + n), None)
    val buf = mutable.ArrayBuffer("a", "b", "c")
    val vector = Vector(1 + n, 2, 3)
    val wideVector = (1 to 100).toVector
    val smallMap = Map("a" -> 1, "b" -> 2)
    val bigMap = (1 to 10).map(i => i -> i.toString).toMap
    val emptyMap = Map.empty[String, Int]
    val set = Set(1 + n, 2, 3)
    val bigSet = (1 to 10).toSet
    val mmap = mutable.HashMap("a" -> 1, "b" -> 2)
    val mset = mutable.HashSet(1 + n, 2)
    val jlist = new ju.ArrayList[String]()
    jlist.add("x")
    jlist.add("y")
    val jmap = new ju.HashMap[String, Integer]()
    jmap.put("k", 1)
    val range = 1 to 10
    sink(
      ints,
      strs,
      objs,
      bytes,
      manyInts,
      rows,
      list,
      listStr,
      nil,
      longList,
      nested,
      buf,
      vector,
      wideVector,
      smallMap,
      bigMap,
      emptyMap,
      set,
      bigSet,
      mmap,
      mset,
      jlist,
      jmap,
      range
    )
    pause() // break: collections
  }
}
