package scala.scalanative.concurrent

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

import scala.scalanative.concurrent.atomic._
import scala.scalanative.meta.LinktimeInfo.isMultithreadingEnabled
import scala.scalanative.runtime.Intrinsics.{castRawPtrToLong, classFieldRawPtr}
import scala.scalanative.runtime.{RawPtr, toRawPtr}
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

object AtomicVariableTest {
  class Base[T <: AnyRef](init: T) { @volatile var ref: T = init }
  class Shadowed { private var state = 1; def base = state.atomic.load() }

  class Fields extends Shadowed {
    var bool = false
    var byte: Byte = 1
    var short: Short = 1
    var char = 'a'
    var int = 1
    var long = 1L
    // Only used by atomic operations
    private var hidden = 5
    private var state = 7L
    def nextHidden() = hidden.atomic.fetchAdd(1)
    def nextState() = this.state.atomic.fetchAdd(1L)
    class Inner { def nextHidden() = hidden.atomic.fetchAdd(1) }
  }

  class Mixed {
    var int = 1
    var long = 1L
    var byte: Byte = 1
    var double = 1.0
    var last = 1L
  }

  object Global { var count = 0 }
}

class AtomicVariableTest {
  import AtomicVariableTest._

  @Test def fields(): Unit = {
    val f = new Fields
    assertFalse(f.bool.atomic.exchange(true))
    assertTrue(f.bool.atomic.fetchAnd(false))
    assertFalse(f.bool)

    assertEquals(1, f.byte.atomic.fetchAdd(127))
    assertEquals(Byte.MinValue, f.byte)
    assertEquals(1, f.short.atomic.fetchSub(3))
    assertEquals(-2, f.short)
    assertEquals('a', f.char.atomic.compareAndExchange('a', '\uffff'))
    assertEquals('\uffff', f.char.atomic.load())

    assertTrue(f.int.atomic.compareAndSet(1, 2))
    assertFalse(f.int.atomic.compareAndSet(1, 3, MemoryOrder.AcqRel))
    assertEquals(2, f.int.atomic.compareAndExchange(1, 3))
    assertEquals(2, f.int.atomic.fetchOr(5))
    assertEquals(7, f.int.atomic.fetchXor(1, MemoryOrder.Relaxed))
    assertEquals(6, f.int)

    f.long.atomic.store(1L << 40, MemoryOrder.Release)
    assertEquals(1L << 40, f.long.atomic.load(MemoryOrder.Acquire))
    while (!f.long.atomic.weakCompareAndSet(1L << 40, 2L)) ()
    assertEquals(2L, f.long)
  }

  @Test def privateFields(): Unit = {
    val f = new Fields
    assertEquals(5, f.nextHidden())
    val inner = new f.Inner
    assertEquals(6, inner.nextHidden())
    assertEquals(7, f.nextHidden())
    assertEquals(7L, f.nextState())
    assertEquals(8L, f.nextState())
    assertEquals(1, f.base)
  }

  @Test def alignmentOf64BitValues(): Unit = {
    def check(name: String, address: RawPtr) =
      assertEquals(name, 0L, castRawPtrToLong(address) & 7)
    val m = new Mixed
    m.int += 1
    m.byte = 2
    m.double += m.int + m.byte
    assertEquals(1L, m.long.atomic.fetchAdd(1L))
    assertEquals(1L, m.last.atomic.fetchAdd(1L))
    check("long", classFieldRawPtr(m, "long"))
    check("double", classFieldRawPtr(m, "double"))
    check("last", classFieldRawPtr(m, "last"))

    val longs = new Array[Long](3)
    val doubles = Array(1.0, 2.0)
    assertEquals(0L, longs(1).atomic.fetchAdd(1L))
    assertEquals(1L, longs(1))
    check("Array[Long]", toRawPtr(longs.at(1)))
    check("Array[Double]", toRawPtr(doubles.at(1)))

    val slot = stackalloc[Long]()
    assertEquals(0L, (!slot).atomic.fetchAdd(1L))
    check("stackalloc", toRawPtr(slot))
  }

  @Test def castArray(): Unit = {
    val bytes = new Array[Byte](8)
    assertThrows(
      classOf[ClassCastException],
      bytes.asInstanceOf[Array[Long]](0).atomic.store(-1L)
    )
    assertTrue(bytes.forall(_ == 0))
  }

  @Test def references(): Unit = {
    val a = new String("a")
    val b = new String("b")
    val f = new Base[String](a)
    assertFalse(f.ref.atomic.compareAndSet(new String("a"), b))
    assertSame(a, f.ref.atomic.compareAndExchange(a, b))
    assertSame(b, f.ref.atomic.exchange(null))
    assertNull(f.ref.atomic.load())
  }

  @Test def objects(): Unit = {
    Global.count.atomic.store(3)
    assertEquals(3, Global.count.atomic.fetchAdd(1))
    assertEquals(4, Global.count)
  }

  @Test def arrays(): Unit = {
    val ints = Array(1, 2, 3)
    assertEquals(2, ints(1).atomic.fetchAdd(10))
    assertArrayEquals(Array(1, 12, 3), ints)
    val bytes = Array[Byte](1, 2, 3)
    bytes(2).atomic.store(-1)
    assertArrayEquals(Array[Byte](1, 2, -1), bytes)
    val strings = Array("a", "b")
    val old = strings(0)
    assertTrue(strings(0).atomic.compareAndSet(old, "c"))
    assertEquals("c", strings(0))
    def generic[T <: AnyRef](array: Array[T], value: T): T =
      array(1).atomic.exchange(value)
    assertEquals("b", generic(strings, "d"))
    assertEquals("d", strings(1))
  }

  @Test def pointers(): Unit = {
    val int = stackalloc[Int](2)
    int(1) = 5
    assertEquals(5, (!(int + 1)).atomic.fetchAdd(1))
    assertEquals(6, int(1))

    val uint = stackalloc[UInt]()
    !uint = 0.toUInt
    assertEquals(0.toUInt, (!uint).atomic.fetchSub(1.toUInt))
    assertEquals(UInt.MaxValue, (!uint).atomic.load())
    assertTrue((!uint).atomic.compareAndSet(UInt.MaxValue, 7.toUInt))
    assertEquals(7.toUInt, !uint)

    val size = stackalloc[CSize]()
    !size = 1.toUSize
    assertEquals(1.toUSize, (!size).atomic.fetchAdd(2.toUSize))
    assertEquals(3.toUSize, !size)

    val ptr = stackalloc[Ptr[Int]]()
    !ptr = int
    assertEquals(int, (!ptr).atomic.compareAndExchange(int, null))
    assertNull((!ptr).atomic.load())
  }

  @Test def locations(): Unit = {
    def location(array: Array[Int], index: Int) = array(index).atomic
    def update(a: AtomicInt)(f: Int => Int): Unit = {
      var value = a.load()
      while (!a.weakCompareAndSet(value, f(value))) value = a.load()
    }
    val ints = Array(1, 2)
    val last = location(ints, 1)
    update(last)(_ * 10)
    assertEquals(20, last.fetchAdd(1))
    assertEquals(21, ints(1))
    val f = new Fields
    update(f.int.atomic)(_ + 1)
    assertEquals(2, f.int)
    assertThrows(
      classOf[ArrayIndexOutOfBoundsException],
      location(ints, 2).load()
    )
  }

  @Test def variableEvaluatedOnce(): Unit = {
    var count = 0
    val fields = new Fields
    val ints = new Array[Int](2)
    def target() = { count += 1; fields }
    def index() = { count += 1; 1 }
    assertEquals(1, target().int.atomic.fetchAdd(1))
    assertEquals(1, count)
    ints(index()).atomic.store(9)
    assertEquals(2, count)
    assertEquals(9, ints(1))
  }

  @Test def invalidVariables(): Unit = {
    val ints = new Array[Int](2)
    assertThrows(
      classOf[ArrayIndexOutOfBoundsException],
      ints(2).atomic.store(1)
    )
    assertThrows(
      classOf[ArrayIndexOutOfBoundsException],
      ints(-1).atomic.load()
    )
    def nullFields: Fields = null
    assertThrows(classOf[NullPointerException], nullFields.int.atomic.load())
    def nullInts: Array[Int] = null
    assertThrows(classOf[NullPointerException], nullInts(0).atomic.load())
  }

  @Test def concurrentUpdates(): Unit = if (isMultithreadingEnabled) {
    val f = new Fields
    val ints = new Array[Int](1)
    val threads = Seq.fill(4)(new Thread(() => {
      var i = 0
      while (i < 10000) {
        f.int.atomic.fetchAdd(1)
        var seen = ints(0).atomic.load(MemoryOrder.Relaxed)
        while (!ints(0).atomic.weakCompareAndSet(seen, seen + 1))
          seen = ints(0).atomic.load(MemoryOrder.Relaxed)
        i += 1
      }
    }))
    threads.foreach(_.start())
    threads.foreach(_.join())
    Fence.thread()
    assertEquals(40001, f.int)
    assertEquals(40000, ints(0))
  }
}
