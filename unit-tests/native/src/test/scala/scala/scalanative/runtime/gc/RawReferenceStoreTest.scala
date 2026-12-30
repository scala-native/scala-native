package scala.scalanative.runtime.gc

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import scala.scalanative.annotation.nooptimize
import scala.scalanative.concurrent.atomic.MemoryOrder.SeqCst
import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.runtime.{GC, Intrinsics, ObjectArray, RawPtr}

object RawReferenceStoreTest {
  final class Payload(val x: Long, val y: Long)
  final class Junk(val a: Long)

  // The slot and the value come from the caller: the compiler knows neither
  // the object written into nor that the value is a reference.
  @noinline @nooptimize def put(slot: RawPtr, value: RawPtr): Unit =
    Intrinsics.storeRawPtr(slot, value)

  // Each operation that may store a reference; the slot holds `current`
  val AtomicStores: Seq[String] =
    Seq("store", "raw store", "exchange", "compareAndSet", "compareAndExchange")

  @noinline @nooptimize
  def store(op: String, slot: RawPtr, current: AnyRef, value: AnyRef): Unit = {
    import Intrinsics._
    op match {
      case "raw"       => put(slot, castObjectToRawPtr(value))
      case "store"     => atomicStore(slot, value, SeqCst)
      case "raw store" =>
        atomicStore(slot, castObjectToRawPtr(value), SeqCst)
      case "exchange" =>
        assertSame(current, atomicExchange(slot, value, SeqCst))
      case "compareAndSet" =>
        assertTrue(atomicCompareAndSet(slot, current, value, SeqCst, SeqCst))
      case "compareAndExchange" =>
        assertSame(
          current,
          atomicCompareAndExchange(slot, current, value, SeqCst, SeqCst)
        )
    }
  }

  @noinline @nooptimize
  def fill(op: String, array: Array[AnyRef], i: Int, v: Int): Unit =
    store(
      op,
      array.asInstanceOf[ObjectArray].atRaw(i),
      array(i),
      new Payload(v, ~v.toLong)
    )

  @noinline @nooptimize def churn(count: Int): Long = {
    var sum = 0L
    var i = 0
    while (i < count) { sum += new Junk(i).a; i += 1 }
    sum
  }

  // Allocates until the GC has collected twice; false when the heap is so
  // large that it does not within the bound.
  def churnUntilCollected(): Boolean = {
    def collections = GC.getStatsCollectionTotal().toLong
    val before = collections
    var batches = 0
    while (collections < before + 2 && batches < 256) {
      churn(250000)
      batches += 1
    }
    collections >= before + 2
  }
}

class RawReferenceStoreTest {
  import RawReferenceStoreTest._

  /* A generational collector has to learn about a reference stored into an
   * object that survived earlier collections, also when the store is a raw
   * one.
   */
  @Test def referencesStoredThroughRawPointersSurvive(): Unit =
    storesSurvive("raw", length = 512)

  // Spans several heap blocks: its start is not in the block of most slots
  @Test def referencesStoredIntoLargeArraySurvive(): Unit =
    storesSurvive("raw", length = 20000)

  @Test def referencesStoredAtomicallySurvive(): Unit =
    AtomicStores.foreach(storesSurvive(_, length = 512))

  private def storesSurvive(op: String, length: Int): Unit = {
    assumeFalse("requires a collecting GC", LinktimeInfo.gc.isNone)
    val array = new Array[AnyRef](length)
    System.gc()
    System.gc()
    var round = 0
    while (round < 4) {
      var i = 0
      while (i < array.length) { fill(op, array, i, i + round); i += 1 }
      assumeTrue(
        "no collection after the stores, the heap is too large",
        churnUntilCollected()
      )
      i = 0
      while (i < array.length) {
        val expected = i + round
        array(i) match {
          case p: Payload =>
            assertEquals(s"$op round=$round i=$i", expected.toLong, p.x)
            assertEquals(s"$op round=$round i=$i", ~expected.toLong, p.y)
          case other => fail(s"$op round=$round i=$i: $other")
        }
        i += 1
      }
      round += 1
    }
  }
}
