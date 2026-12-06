import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.{AtomicBoolean, AtomicLong}
import java.{util => ju}

import scala.collection.mutable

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

object Registry {
  var counter: Int = 42
  val label: String = "registry"
}

object Test {
  @noinline def sink(values: Any*): Unit = if (values.isEmpty) println("empty")
  // Where the debugger stops: every local variable of the caller is defined
  @noinline def pause(): Unit = ()

  def main(args: Array[String]): Unit = {
    primitives(args.length)
    objects(args.length)
    collections(args.length)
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
  // the system runs. Virtual threads need Scala 3.
  @noinline def virtualThreads(n: Int): Unit = {
    val latch = new CountDownLatch(1)
    val threads =
      try
        Seq("virtual-a", "virtual-b").map { name =>
          Thread.ofVirtual().name(name).start(() => sink(parkedDeep(latch, n)))
        }
      catch { case _: UnsupportedOperationException => Nil }
    while (threads.exists(_.getState() != Thread.State.WAITING)) Thread.sleep(1)
    pause() // break: virtual
    latch.countDown()
    threads.foreach(_.join())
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
    val threads = (0 until 4).map { i =>
      val thread = new Thread(
        () =>
          while (running.get()) {
            sink(new Array[Byte](1024 + i))
            allocated.incrementAndGet()
          },
        s"allocator-$i"
      )
      thread.start()
      thread
    }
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
    try thrower(n)
    catch { case _: IllegalArgumentException => -1 }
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
      builder
    )
    pause() // break: objects
  }

  @noinline def collections(n: Int): Unit = {
    val ints = Array(1 + n, 2, 3)
    val strs = Array("a", "b")
    val objs: Array[Any] = Array(1 + n, "two", Point(3, 4))
    val bytes = Array[Byte](1, 2, 3)
    val manyInts = Array.tabulate(100)(_ + n)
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
