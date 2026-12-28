// format: off
package scala.scalanative
package concurrent

import scala.language.implicitConversions

import scala.scalanative.annotation.alwaysinline
import scala.scalanative.runtime.{Intrinsics, RawPtr, RawSize}
import scala.scalanative.runtime.{fromRawPtr, fromRawSize, intrinsic, toRawPtr, toRawSize}
import scala.scalanative.unsafe.{Ptr, Size}
import scala.scalanative.unsigned._

/** Atomic operations on variables.
 *
 *  Each compiles to a single atomic instruction. The variable is a `var` of a
 *  class or an object, an element of an array or the value of a pointer:
 *  {{{
 *  import scala.scalanative.concurrent.atomic._
 *
 *  counter.value.atomic.fetchAdd(1)
 *  array(index).atomic.store(42, MemoryOrder.Release)
 *  (!ptr).atomic.compareAndSet(0, 1)
 *  }}}
 *  `variable.atomic` can be stored in a local `val`, passed to a method and
 *  returned, but not captured by a closure, stored in a field or boxed.
 *  Operations are sequentially consistent unless given a [[MemoryOrder]].
 */
object atomic {

  /** The order of an atomic operation, an LLVM atomic ordering. */
  type MemoryOrder = Int
  object MemoryOrder {
    // Known to the toolchain, as nir.MemoryOrder.Value
    final val Relaxed = 0
    final val Acquire = 2
    final val Release = 3
    final val AcqRel = 4
    final val SeqCst = 5
  }

  object Fence {
    /** Orders memory accesses of this thread, as seen by other threads. */
    @alwaysinline def thread(): Unit = thread(MemoryOrder.SeqCst)
    @alwaysinline def thread(order: MemoryOrder): Unit =
      Intrinsics.atomicThreadFence(order)

    /** Orders memory accesses as seen by a signal handler of this thread, a
     *  fence for the compiler only.
     */
    @alwaysinline def signal(): Unit = signal(MemoryOrder.SeqCst)
    @alwaysinline def signal(order: MemoryOrder): Unit =
      Intrinsics.atomicSignalFence(order)
  }

  // Resolved by the compiler plugin, which replaces the variable by its address

  implicit final class AtomicBooleanSyntax(private val variable: Boolean) extends AnyVal {
    def atomic: AtomicBoolean = intrinsic
  }
  implicit final class AtomicByteSyntax(private val variable: Byte) extends AnyVal {
    def atomic: AtomicByte = intrinsic
  }
  implicit final class AtomicShortSyntax(private val variable: Short) extends AnyVal {
    def atomic: AtomicShort = intrinsic
  }
  implicit final class AtomicCharSyntax(private val variable: Char) extends AnyVal {
    def atomic: AtomicChar = intrinsic
  }
  implicit final class AtomicIntSyntax(private val variable: Int) extends AnyVal {
    def atomic: AtomicInt = intrinsic
  }
  implicit final class AtomicLongSyntax(private val variable: Long) extends AnyVal {
    def atomic: AtomicLong = intrinsic
  }
  implicit final class AtomicSizeSyntax(private val variable: Size) extends AnyVal {
    def atomic: AtomicSize = intrinsic
  }
  implicit final class AtomicUByteSyntax(private val variable: UByte) extends AnyVal {
    def atomic: AtomicUByte = intrinsic
  }
  implicit final class AtomicUShortSyntax(private val variable: UShort) extends AnyVal {
    def atomic: AtomicUShort = intrinsic
  }
  implicit final class AtomicUIntSyntax(private val variable: UInt) extends AnyVal {
    def atomic: AtomicUInt = intrinsic
  }
  implicit final class AtomicULongSyntax(private val variable: ULong) extends AnyVal {
    def atomic: AtomicULong = intrinsic
  }
  implicit final class AtomicUSizeSyntax(private val variable: USize) extends AnyVal {
    def atomic: AtomicUSize = intrinsic
  }
  implicit final class AtomicRawPtrSyntax(private val variable: RawPtr) extends AnyVal {
    def atomic: AtomicRawPtr = intrinsic
  }
  implicit final class AtomicRawSizeSyntax(private val variable: RawSize) extends AnyVal {
    def atomic: AtomicRawSize = intrinsic
  }
  implicit final class AtomicPtrSyntax[T](private val variable: Ptr[T]) extends AnyVal {
    def atomic: AtomicPtr[T] = intrinsic
  }
  implicit final class AtomicRefSyntax[T <: AnyRef](private val variable: T) extends AnyVal {
    def atomic: AtomicRef[T] = intrinsic
  }
}

/** Operations of `variable.atomic`, see [[atomic]]. */
final class AtomicBoolean private[scalanative] (private val address: RawPtr) extends AnyVal {
  import atomic.MemoryOrder

  @alwaysinline def load(): Boolean = load(MemoryOrder.SeqCst)
  @alwaysinline def load(order: MemoryOrder): Boolean = Intrinsics.atomicLoadBoolean(address, order)

  @alwaysinline def store(value: Boolean): Unit = store(value, MemoryOrder.SeqCst)
  @alwaysinline def store(value: Boolean, order: MemoryOrder): Unit = Intrinsics.atomicStore(address, value, order)

  /** Stores `value`, returns the previous one. */
  @alwaysinline def exchange(value: Boolean): Boolean = exchange(value, MemoryOrder.SeqCst)
  @alwaysinline def exchange(value: Boolean, order: MemoryOrder): Boolean = Intrinsics.atomicExchange(address, value, order)

  /** Stores `value` if the current one is `expected`, returns whether it did. */
  @alwaysinline def compareAndSet(expected: Boolean, value: Boolean): Boolean = compareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndSet(expected: Boolean, value: Boolean, order: MemoryOrder): Boolean = compareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndSet(expected: Boolean, value: Boolean, success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicCompareAndSet(address, expected, value, success, failure)

  /** As [[compareAndSet]], but may fail spuriously. Cheaper in a loop on some CPUs. */
  @alwaysinline def weakCompareAndSet(expected: Boolean, value: Boolean): Boolean = weakCompareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def weakCompareAndSet(expected: Boolean, value: Boolean, order: MemoryOrder): Boolean = weakCompareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def weakCompareAndSet(expected: Boolean, value: Boolean, success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicWeakCompareAndSet(address, expected, value, success, failure)

  /** Stores `value` if the current one is `expected`, returns the one it found. */
  @alwaysinline def compareAndExchange(expected: Boolean, value: Boolean): Boolean = compareAndExchange(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndExchange(expected: Boolean, value: Boolean, order: MemoryOrder): Boolean = compareAndExchange(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndExchange(expected: Boolean, value: Boolean, success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicCompareAndExchange(address, expected, value, success, failure)

  /** Returns the previous value. */
  @alwaysinline def fetchAnd(value: Boolean): Boolean = fetchAnd(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchAnd(value: Boolean, order: MemoryOrder): Boolean = Intrinsics.atomicFetchAnd(address, value, order)

  /** Returns the previous value. */
  @alwaysinline def fetchOr(value: Boolean): Boolean = fetchOr(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchOr(value: Boolean, order: MemoryOrder): Boolean = Intrinsics.atomicFetchOr(address, value, order)

  /** Returns the previous value. */
  @alwaysinline def fetchXor(value: Boolean): Boolean = fetchXor(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchXor(value: Boolean, order: MemoryOrder): Boolean = Intrinsics.atomicFetchXor(address, value, order)

}

/** Operations of `variable.atomic`, see [[atomic]]. */
final class AtomicByte private[scalanative] (private val address: RawPtr) extends AnyVal {
  import atomic.MemoryOrder

  @alwaysinline def load(): Byte = load(MemoryOrder.SeqCst)
  @alwaysinline def load(order: MemoryOrder): Byte = Intrinsics.atomicLoadByte(address, order)

  @alwaysinline def store(value: Byte): Unit = store(value, MemoryOrder.SeqCst)
  @alwaysinline def store(value: Byte, order: MemoryOrder): Unit = Intrinsics.atomicStore(address, value, order)

  /** Stores `value`, returns the previous one. */
  @alwaysinline def exchange(value: Byte): Byte = exchange(value, MemoryOrder.SeqCst)
  @alwaysinline def exchange(value: Byte, order: MemoryOrder): Byte = Intrinsics.atomicExchange(address, value, order)

  /** Stores `value` if the current one is `expected`, returns whether it did. */
  @alwaysinline def compareAndSet(expected: Byte, value: Byte): Boolean = compareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndSet(expected: Byte, value: Byte, order: MemoryOrder): Boolean = compareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndSet(expected: Byte, value: Byte, success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicCompareAndSet(address, expected, value, success, failure)

  /** As [[compareAndSet]], but may fail spuriously. Cheaper in a loop on some CPUs. */
  @alwaysinline def weakCompareAndSet(expected: Byte, value: Byte): Boolean = weakCompareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def weakCompareAndSet(expected: Byte, value: Byte, order: MemoryOrder): Boolean = weakCompareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def weakCompareAndSet(expected: Byte, value: Byte, success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicWeakCompareAndSet(address, expected, value, success, failure)

  /** Stores `value` if the current one is `expected`, returns the one it found. */
  @alwaysinline def compareAndExchange(expected: Byte, value: Byte): Byte = compareAndExchange(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndExchange(expected: Byte, value: Byte, order: MemoryOrder): Byte = compareAndExchange(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndExchange(expected: Byte, value: Byte, success: MemoryOrder, failure: MemoryOrder): Byte =
    Intrinsics.atomicCompareAndExchange(address, expected, value, success, failure)

  /** Returns the previous value. */
  @alwaysinline def fetchAdd(value: Byte): Byte = fetchAdd(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchAdd(value: Byte, order: MemoryOrder): Byte = Intrinsics.atomicFetchAdd(address, value, order)

  /** Returns the previous value. */
  @alwaysinline def fetchSub(value: Byte): Byte = fetchSub(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchSub(value: Byte, order: MemoryOrder): Byte = Intrinsics.atomicFetchSub(address, value, order)

  /** Returns the previous value. */
  @alwaysinline def fetchAnd(value: Byte): Byte = fetchAnd(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchAnd(value: Byte, order: MemoryOrder): Byte = Intrinsics.atomicFetchAnd(address, value, order)

  /** Returns the previous value. */
  @alwaysinline def fetchOr(value: Byte): Byte = fetchOr(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchOr(value: Byte, order: MemoryOrder): Byte = Intrinsics.atomicFetchOr(address, value, order)

  /** Returns the previous value. */
  @alwaysinline def fetchXor(value: Byte): Byte = fetchXor(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchXor(value: Byte, order: MemoryOrder): Byte = Intrinsics.atomicFetchXor(address, value, order)

}

/** Operations of `variable.atomic`, see [[atomic]]. */
final class AtomicShort private[scalanative] (private val address: RawPtr) extends AnyVal {
  import atomic.MemoryOrder

  @alwaysinline def load(): Short = load(MemoryOrder.SeqCst)
  @alwaysinline def load(order: MemoryOrder): Short = Intrinsics.atomicLoadShort(address, order)

  @alwaysinline def store(value: Short): Unit = store(value, MemoryOrder.SeqCst)
  @alwaysinline def store(value: Short, order: MemoryOrder): Unit = Intrinsics.atomicStore(address, value, order)

  /** Stores `value`, returns the previous one. */
  @alwaysinline def exchange(value: Short): Short = exchange(value, MemoryOrder.SeqCst)
  @alwaysinline def exchange(value: Short, order: MemoryOrder): Short = Intrinsics.atomicExchange(address, value, order)

  /** Stores `value` if the current one is `expected`, returns whether it did. */
  @alwaysinline def compareAndSet(expected: Short, value: Short): Boolean = compareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndSet(expected: Short, value: Short, order: MemoryOrder): Boolean = compareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndSet(expected: Short, value: Short, success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicCompareAndSet(address, expected, value, success, failure)

  /** As [[compareAndSet]], but may fail spuriously. Cheaper in a loop on some CPUs. */
  @alwaysinline def weakCompareAndSet(expected: Short, value: Short): Boolean = weakCompareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def weakCompareAndSet(expected: Short, value: Short, order: MemoryOrder): Boolean = weakCompareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def weakCompareAndSet(expected: Short, value: Short, success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicWeakCompareAndSet(address, expected, value, success, failure)

  /** Stores `value` if the current one is `expected`, returns the one it found. */
  @alwaysinline def compareAndExchange(expected: Short, value: Short): Short = compareAndExchange(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndExchange(expected: Short, value: Short, order: MemoryOrder): Short = compareAndExchange(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndExchange(expected: Short, value: Short, success: MemoryOrder, failure: MemoryOrder): Short =
    Intrinsics.atomicCompareAndExchange(address, expected, value, success, failure)

  /** Returns the previous value. */
  @alwaysinline def fetchAdd(value: Short): Short = fetchAdd(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchAdd(value: Short, order: MemoryOrder): Short = Intrinsics.atomicFetchAdd(address, value, order)

  /** Returns the previous value. */
  @alwaysinline def fetchSub(value: Short): Short = fetchSub(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchSub(value: Short, order: MemoryOrder): Short = Intrinsics.atomicFetchSub(address, value, order)

  /** Returns the previous value. */
  @alwaysinline def fetchAnd(value: Short): Short = fetchAnd(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchAnd(value: Short, order: MemoryOrder): Short = Intrinsics.atomicFetchAnd(address, value, order)

  /** Returns the previous value. */
  @alwaysinline def fetchOr(value: Short): Short = fetchOr(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchOr(value: Short, order: MemoryOrder): Short = Intrinsics.atomicFetchOr(address, value, order)

  /** Returns the previous value. */
  @alwaysinline def fetchXor(value: Short): Short = fetchXor(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchXor(value: Short, order: MemoryOrder): Short = Intrinsics.atomicFetchXor(address, value, order)

}

/** Operations of `variable.atomic`, see [[atomic]]. */
final class AtomicChar private[scalanative] (private val address: RawPtr) extends AnyVal {
  import atomic.MemoryOrder

  @alwaysinline def load(): Char = load(MemoryOrder.SeqCst)
  @alwaysinline def load(order: MemoryOrder): Char = Intrinsics.atomicLoadChar(address, order)

  @alwaysinline def store(value: Char): Unit = store(value, MemoryOrder.SeqCst)
  @alwaysinline def store(value: Char, order: MemoryOrder): Unit = Intrinsics.atomicStore(address, value, order)

  /** Stores `value`, returns the previous one. */
  @alwaysinline def exchange(value: Char): Char = exchange(value, MemoryOrder.SeqCst)
  @alwaysinline def exchange(value: Char, order: MemoryOrder): Char = Intrinsics.atomicExchange(address, value, order)

  /** Stores `value` if the current one is `expected`, returns whether it did. */
  @alwaysinline def compareAndSet(expected: Char, value: Char): Boolean = compareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndSet(expected: Char, value: Char, order: MemoryOrder): Boolean = compareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndSet(expected: Char, value: Char, success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicCompareAndSet(address, expected, value, success, failure)

  /** As [[compareAndSet]], but may fail spuriously. Cheaper in a loop on some CPUs. */
  @alwaysinline def weakCompareAndSet(expected: Char, value: Char): Boolean = weakCompareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def weakCompareAndSet(expected: Char, value: Char, order: MemoryOrder): Boolean = weakCompareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def weakCompareAndSet(expected: Char, value: Char, success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicWeakCompareAndSet(address, expected, value, success, failure)

  /** Stores `value` if the current one is `expected`, returns the one it found. */
  @alwaysinline def compareAndExchange(expected: Char, value: Char): Char = compareAndExchange(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndExchange(expected: Char, value: Char, order: MemoryOrder): Char = compareAndExchange(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndExchange(expected: Char, value: Char, success: MemoryOrder, failure: MemoryOrder): Char =
    Intrinsics.atomicCompareAndExchange(address, expected, value, success, failure)

}

/** Operations of `variable.atomic`, see [[atomic]]. */
final class AtomicInt private[scalanative] (private val address: RawPtr) extends AnyVal {
  import atomic.MemoryOrder

  @alwaysinline def load(): Int = load(MemoryOrder.SeqCst)
  @alwaysinline def load(order: MemoryOrder): Int = Intrinsics.atomicLoadInt(address, order)

  @alwaysinline def store(value: Int): Unit = store(value, MemoryOrder.SeqCst)
  @alwaysinline def store(value: Int, order: MemoryOrder): Unit = Intrinsics.atomicStore(address, value, order)

  /** Stores `value`, returns the previous one. */
  @alwaysinline def exchange(value: Int): Int = exchange(value, MemoryOrder.SeqCst)
  @alwaysinline def exchange(value: Int, order: MemoryOrder): Int = Intrinsics.atomicExchange(address, value, order)

  /** Stores `value` if the current one is `expected`, returns whether it did. */
  @alwaysinline def compareAndSet(expected: Int, value: Int): Boolean = compareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndSet(expected: Int, value: Int, order: MemoryOrder): Boolean = compareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndSet(expected: Int, value: Int, success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicCompareAndSet(address, expected, value, success, failure)

  /** As [[compareAndSet]], but may fail spuriously. Cheaper in a loop on some CPUs. */
  @alwaysinline def weakCompareAndSet(expected: Int, value: Int): Boolean = weakCompareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def weakCompareAndSet(expected: Int, value: Int, order: MemoryOrder): Boolean = weakCompareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def weakCompareAndSet(expected: Int, value: Int, success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicWeakCompareAndSet(address, expected, value, success, failure)

  /** Stores `value` if the current one is `expected`, returns the one it found. */
  @alwaysinline def compareAndExchange(expected: Int, value: Int): Int = compareAndExchange(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndExchange(expected: Int, value: Int, order: MemoryOrder): Int = compareAndExchange(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndExchange(expected: Int, value: Int, success: MemoryOrder, failure: MemoryOrder): Int =
    Intrinsics.atomicCompareAndExchange(address, expected, value, success, failure)

  /** Returns the previous value. */
  @alwaysinline def fetchAdd(value: Int): Int = fetchAdd(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchAdd(value: Int, order: MemoryOrder): Int = Intrinsics.atomicFetchAdd(address, value, order)

  /** Returns the previous value. */
  @alwaysinline def fetchSub(value: Int): Int = fetchSub(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchSub(value: Int, order: MemoryOrder): Int = Intrinsics.atomicFetchSub(address, value, order)

  /** Returns the previous value. */
  @alwaysinline def fetchAnd(value: Int): Int = fetchAnd(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchAnd(value: Int, order: MemoryOrder): Int = Intrinsics.atomicFetchAnd(address, value, order)

  /** Returns the previous value. */
  @alwaysinline def fetchOr(value: Int): Int = fetchOr(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchOr(value: Int, order: MemoryOrder): Int = Intrinsics.atomicFetchOr(address, value, order)

  /** Returns the previous value. */
  @alwaysinline def fetchXor(value: Int): Int = fetchXor(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchXor(value: Int, order: MemoryOrder): Int = Intrinsics.atomicFetchXor(address, value, order)

}

/** Operations of `variable.atomic`, see [[atomic]]. */
final class AtomicLong private[scalanative] (private val address: RawPtr) extends AnyVal {
  import atomic.MemoryOrder

  @alwaysinline def load(): Long = load(MemoryOrder.SeqCst)
  @alwaysinline def load(order: MemoryOrder): Long = Intrinsics.atomicLoadLong(address, order)

  @alwaysinline def store(value: Long): Unit = store(value, MemoryOrder.SeqCst)
  @alwaysinline def store(value: Long, order: MemoryOrder): Unit = Intrinsics.atomicStore(address, value, order)

  /** Stores `value`, returns the previous one. */
  @alwaysinline def exchange(value: Long): Long = exchange(value, MemoryOrder.SeqCst)
  @alwaysinline def exchange(value: Long, order: MemoryOrder): Long = Intrinsics.atomicExchange(address, value, order)

  /** Stores `value` if the current one is `expected`, returns whether it did. */
  @alwaysinline def compareAndSet(expected: Long, value: Long): Boolean = compareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndSet(expected: Long, value: Long, order: MemoryOrder): Boolean = compareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndSet(expected: Long, value: Long, success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicCompareAndSet(address, expected, value, success, failure)

  /** As [[compareAndSet]], but may fail spuriously. Cheaper in a loop on some CPUs. */
  @alwaysinline def weakCompareAndSet(expected: Long, value: Long): Boolean = weakCompareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def weakCompareAndSet(expected: Long, value: Long, order: MemoryOrder): Boolean = weakCompareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def weakCompareAndSet(expected: Long, value: Long, success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicWeakCompareAndSet(address, expected, value, success, failure)

  /** Stores `value` if the current one is `expected`, returns the one it found. */
  @alwaysinline def compareAndExchange(expected: Long, value: Long): Long = compareAndExchange(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndExchange(expected: Long, value: Long, order: MemoryOrder): Long = compareAndExchange(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndExchange(expected: Long, value: Long, success: MemoryOrder, failure: MemoryOrder): Long =
    Intrinsics.atomicCompareAndExchange(address, expected, value, success, failure)

  /** Returns the previous value. */
  @alwaysinline def fetchAdd(value: Long): Long = fetchAdd(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchAdd(value: Long, order: MemoryOrder): Long = Intrinsics.atomicFetchAdd(address, value, order)

  /** Returns the previous value. */
  @alwaysinline def fetchSub(value: Long): Long = fetchSub(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchSub(value: Long, order: MemoryOrder): Long = Intrinsics.atomicFetchSub(address, value, order)

  /** Returns the previous value. */
  @alwaysinline def fetchAnd(value: Long): Long = fetchAnd(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchAnd(value: Long, order: MemoryOrder): Long = Intrinsics.atomicFetchAnd(address, value, order)

  /** Returns the previous value. */
  @alwaysinline def fetchOr(value: Long): Long = fetchOr(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchOr(value: Long, order: MemoryOrder): Long = Intrinsics.atomicFetchOr(address, value, order)

  /** Returns the previous value. */
  @alwaysinline def fetchXor(value: Long): Long = fetchXor(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchXor(value: Long, order: MemoryOrder): Long = Intrinsics.atomicFetchXor(address, value, order)

}

/** Operations of `variable.atomic`, see [[atomic]]. */
final class AtomicSize private[scalanative] (private val address: RawPtr) extends AnyVal {
  import atomic.MemoryOrder

  @alwaysinline def load(): Size = load(MemoryOrder.SeqCst)
  @alwaysinline def load(order: MemoryOrder): Size = fromRawSize(Intrinsics.atomicLoadRawSize(address, order))

  @alwaysinline def store(value: Size): Unit = store(value, MemoryOrder.SeqCst)
  @alwaysinline def store(value: Size, order: MemoryOrder): Unit = Intrinsics.atomicStore(address, toRawSize(value), order)

  /** Stores `value`, returns the previous one. */
  @alwaysinline def exchange(value: Size): Size = exchange(value, MemoryOrder.SeqCst)
  @alwaysinline def exchange(value: Size, order: MemoryOrder): Size = fromRawSize(Intrinsics.atomicExchange(address, toRawSize(value), order))

  /** Stores `value` if the current one is `expected`, returns whether it did. */
  @alwaysinline def compareAndSet(expected: Size, value: Size): Boolean = compareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndSet(expected: Size, value: Size, order: MemoryOrder): Boolean = compareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndSet(expected: Size, value: Size, success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicCompareAndSet(address, toRawSize(expected), toRawSize(value), success, failure)

  /** As [[compareAndSet]], but may fail spuriously. Cheaper in a loop on some CPUs. */
  @alwaysinline def weakCompareAndSet(expected: Size, value: Size): Boolean = weakCompareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def weakCompareAndSet(expected: Size, value: Size, order: MemoryOrder): Boolean = weakCompareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def weakCompareAndSet(expected: Size, value: Size, success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicWeakCompareAndSet(address, toRawSize(expected), toRawSize(value), success, failure)

  /** Stores `value` if the current one is `expected`, returns the one it found. */
  @alwaysinline def compareAndExchange(expected: Size, value: Size): Size = compareAndExchange(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndExchange(expected: Size, value: Size, order: MemoryOrder): Size = compareAndExchange(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndExchange(expected: Size, value: Size, success: MemoryOrder, failure: MemoryOrder): Size =
    fromRawSize(Intrinsics.atomicCompareAndExchange(address, toRawSize(expected), toRawSize(value), success, failure))

  /** Returns the previous value. */
  @alwaysinline def fetchAdd(value: Size): Size = fetchAdd(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchAdd(value: Size, order: MemoryOrder): Size = fromRawSize(Intrinsics.atomicFetchAdd(address, toRawSize(value), order))

  /** Returns the previous value. */
  @alwaysinline def fetchSub(value: Size): Size = fetchSub(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchSub(value: Size, order: MemoryOrder): Size = fromRawSize(Intrinsics.atomicFetchSub(address, toRawSize(value), order))

  /** Returns the previous value. */
  @alwaysinline def fetchAnd(value: Size): Size = fetchAnd(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchAnd(value: Size, order: MemoryOrder): Size = fromRawSize(Intrinsics.atomicFetchAnd(address, toRawSize(value), order))

  /** Returns the previous value. */
  @alwaysinline def fetchOr(value: Size): Size = fetchOr(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchOr(value: Size, order: MemoryOrder): Size = fromRawSize(Intrinsics.atomicFetchOr(address, toRawSize(value), order))

  /** Returns the previous value. */
  @alwaysinline def fetchXor(value: Size): Size = fetchXor(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchXor(value: Size, order: MemoryOrder): Size = fromRawSize(Intrinsics.atomicFetchXor(address, toRawSize(value), order))

}

/** Operations of `variable.atomic`, see [[atomic]]. */
final class AtomicUByte private[scalanative] (private val address: RawPtr) extends AnyVal {
  import atomic.MemoryOrder

  @alwaysinline def load(): UByte = load(MemoryOrder.SeqCst)
  @alwaysinline def load(order: MemoryOrder): UByte = Intrinsics.unsignedOf(Intrinsics.atomicLoadByte(address, order))

  @alwaysinline def store(value: UByte): Unit = store(value, MemoryOrder.SeqCst)
  @alwaysinline def store(value: UByte, order: MemoryOrder): Unit = Intrinsics.atomicStore(address, value.toByte, order)

  /** Stores `value`, returns the previous one. */
  @alwaysinline def exchange(value: UByte): UByte = exchange(value, MemoryOrder.SeqCst)
  @alwaysinline def exchange(value: UByte, order: MemoryOrder): UByte = Intrinsics.unsignedOf(Intrinsics.atomicExchange(address, value.toByte, order))

  /** Stores `value` if the current one is `expected`, returns whether it did. */
  @alwaysinline def compareAndSet(expected: UByte, value: UByte): Boolean = compareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndSet(expected: UByte, value: UByte, order: MemoryOrder): Boolean = compareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndSet(expected: UByte, value: UByte, success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicCompareAndSet(address, expected.toByte, value.toByte, success, failure)

  /** As [[compareAndSet]], but may fail spuriously. Cheaper in a loop on some CPUs. */
  @alwaysinline def weakCompareAndSet(expected: UByte, value: UByte): Boolean = weakCompareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def weakCompareAndSet(expected: UByte, value: UByte, order: MemoryOrder): Boolean = weakCompareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def weakCompareAndSet(expected: UByte, value: UByte, success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicWeakCompareAndSet(address, expected.toByte, value.toByte, success, failure)

  /** Stores `value` if the current one is `expected`, returns the one it found. */
  @alwaysinline def compareAndExchange(expected: UByte, value: UByte): UByte = compareAndExchange(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndExchange(expected: UByte, value: UByte, order: MemoryOrder): UByte = compareAndExchange(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndExchange(expected: UByte, value: UByte, success: MemoryOrder, failure: MemoryOrder): UByte =
    Intrinsics.unsignedOf(Intrinsics.atomicCompareAndExchange(address, expected.toByte, value.toByte, success, failure))

  /** Returns the previous value. */
  @alwaysinline def fetchAdd(value: UByte): UByte = fetchAdd(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchAdd(value: UByte, order: MemoryOrder): UByte = Intrinsics.unsignedOf(Intrinsics.atomicFetchAdd(address, value.toByte, order))

  /** Returns the previous value. */
  @alwaysinline def fetchSub(value: UByte): UByte = fetchSub(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchSub(value: UByte, order: MemoryOrder): UByte = Intrinsics.unsignedOf(Intrinsics.atomicFetchSub(address, value.toByte, order))

  /** Returns the previous value. */
  @alwaysinline def fetchAnd(value: UByte): UByte = fetchAnd(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchAnd(value: UByte, order: MemoryOrder): UByte = Intrinsics.unsignedOf(Intrinsics.atomicFetchAnd(address, value.toByte, order))

  /** Returns the previous value. */
  @alwaysinline def fetchOr(value: UByte): UByte = fetchOr(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchOr(value: UByte, order: MemoryOrder): UByte = Intrinsics.unsignedOf(Intrinsics.atomicFetchOr(address, value.toByte, order))

  /** Returns the previous value. */
  @alwaysinline def fetchXor(value: UByte): UByte = fetchXor(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchXor(value: UByte, order: MemoryOrder): UByte = Intrinsics.unsignedOf(Intrinsics.atomicFetchXor(address, value.toByte, order))

}

/** Operations of `variable.atomic`, see [[atomic]]. */
final class AtomicUShort private[scalanative] (private val address: RawPtr) extends AnyVal {
  import atomic.MemoryOrder

  @alwaysinline def load(): UShort = load(MemoryOrder.SeqCst)
  @alwaysinline def load(order: MemoryOrder): UShort = Intrinsics.unsignedOf(Intrinsics.atomicLoadShort(address, order))

  @alwaysinline def store(value: UShort): Unit = store(value, MemoryOrder.SeqCst)
  @alwaysinline def store(value: UShort, order: MemoryOrder): Unit = Intrinsics.atomicStore(address, value.toShort, order)

  /** Stores `value`, returns the previous one. */
  @alwaysinline def exchange(value: UShort): UShort = exchange(value, MemoryOrder.SeqCst)
  @alwaysinline def exchange(value: UShort, order: MemoryOrder): UShort = Intrinsics.unsignedOf(Intrinsics.atomicExchange(address, value.toShort, order))

  /** Stores `value` if the current one is `expected`, returns whether it did. */
  @alwaysinline def compareAndSet(expected: UShort, value: UShort): Boolean = compareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndSet(expected: UShort, value: UShort, order: MemoryOrder): Boolean = compareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndSet(expected: UShort, value: UShort, success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicCompareAndSet(address, expected.toShort, value.toShort, success, failure)

  /** As [[compareAndSet]], but may fail spuriously. Cheaper in a loop on some CPUs. */
  @alwaysinline def weakCompareAndSet(expected: UShort, value: UShort): Boolean = weakCompareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def weakCompareAndSet(expected: UShort, value: UShort, order: MemoryOrder): Boolean = weakCompareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def weakCompareAndSet(expected: UShort, value: UShort, success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicWeakCompareAndSet(address, expected.toShort, value.toShort, success, failure)

  /** Stores `value` if the current one is `expected`, returns the one it found. */
  @alwaysinline def compareAndExchange(expected: UShort, value: UShort): UShort = compareAndExchange(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndExchange(expected: UShort, value: UShort, order: MemoryOrder): UShort = compareAndExchange(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndExchange(expected: UShort, value: UShort, success: MemoryOrder, failure: MemoryOrder): UShort =
    Intrinsics.unsignedOf(Intrinsics.atomicCompareAndExchange(address, expected.toShort, value.toShort, success, failure))

  /** Returns the previous value. */
  @alwaysinline def fetchAdd(value: UShort): UShort = fetchAdd(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchAdd(value: UShort, order: MemoryOrder): UShort = Intrinsics.unsignedOf(Intrinsics.atomicFetchAdd(address, value.toShort, order))

  /** Returns the previous value. */
  @alwaysinline def fetchSub(value: UShort): UShort = fetchSub(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchSub(value: UShort, order: MemoryOrder): UShort = Intrinsics.unsignedOf(Intrinsics.atomicFetchSub(address, value.toShort, order))

  /** Returns the previous value. */
  @alwaysinline def fetchAnd(value: UShort): UShort = fetchAnd(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchAnd(value: UShort, order: MemoryOrder): UShort = Intrinsics.unsignedOf(Intrinsics.atomicFetchAnd(address, value.toShort, order))

  /** Returns the previous value. */
  @alwaysinline def fetchOr(value: UShort): UShort = fetchOr(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchOr(value: UShort, order: MemoryOrder): UShort = Intrinsics.unsignedOf(Intrinsics.atomicFetchOr(address, value.toShort, order))

  /** Returns the previous value. */
  @alwaysinline def fetchXor(value: UShort): UShort = fetchXor(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchXor(value: UShort, order: MemoryOrder): UShort = Intrinsics.unsignedOf(Intrinsics.atomicFetchXor(address, value.toShort, order))

}

/** Operations of `variable.atomic`, see [[atomic]]. */
final class AtomicUInt private[scalanative] (private val address: RawPtr) extends AnyVal {
  import atomic.MemoryOrder

  @alwaysinline def load(): UInt = load(MemoryOrder.SeqCst)
  @alwaysinline def load(order: MemoryOrder): UInt = Intrinsics.unsignedOf(Intrinsics.atomicLoadInt(address, order))

  @alwaysinline def store(value: UInt): Unit = store(value, MemoryOrder.SeqCst)
  @alwaysinline def store(value: UInt, order: MemoryOrder): Unit = Intrinsics.atomicStore(address, value.toInt, order)

  /** Stores `value`, returns the previous one. */
  @alwaysinline def exchange(value: UInt): UInt = exchange(value, MemoryOrder.SeqCst)
  @alwaysinline def exchange(value: UInt, order: MemoryOrder): UInt = Intrinsics.unsignedOf(Intrinsics.atomicExchange(address, value.toInt, order))

  /** Stores `value` if the current one is `expected`, returns whether it did. */
  @alwaysinline def compareAndSet(expected: UInt, value: UInt): Boolean = compareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndSet(expected: UInt, value: UInt, order: MemoryOrder): Boolean = compareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndSet(expected: UInt, value: UInt, success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicCompareAndSet(address, expected.toInt, value.toInt, success, failure)

  /** As [[compareAndSet]], but may fail spuriously. Cheaper in a loop on some CPUs. */
  @alwaysinline def weakCompareAndSet(expected: UInt, value: UInt): Boolean = weakCompareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def weakCompareAndSet(expected: UInt, value: UInt, order: MemoryOrder): Boolean = weakCompareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def weakCompareAndSet(expected: UInt, value: UInt, success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicWeakCompareAndSet(address, expected.toInt, value.toInt, success, failure)

  /** Stores `value` if the current one is `expected`, returns the one it found. */
  @alwaysinline def compareAndExchange(expected: UInt, value: UInt): UInt = compareAndExchange(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndExchange(expected: UInt, value: UInt, order: MemoryOrder): UInt = compareAndExchange(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndExchange(expected: UInt, value: UInt, success: MemoryOrder, failure: MemoryOrder): UInt =
    Intrinsics.unsignedOf(Intrinsics.atomicCompareAndExchange(address, expected.toInt, value.toInt, success, failure))

  /** Returns the previous value. */
  @alwaysinline def fetchAdd(value: UInt): UInt = fetchAdd(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchAdd(value: UInt, order: MemoryOrder): UInt = Intrinsics.unsignedOf(Intrinsics.atomicFetchAdd(address, value.toInt, order))

  /** Returns the previous value. */
  @alwaysinline def fetchSub(value: UInt): UInt = fetchSub(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchSub(value: UInt, order: MemoryOrder): UInt = Intrinsics.unsignedOf(Intrinsics.atomicFetchSub(address, value.toInt, order))

  /** Returns the previous value. */
  @alwaysinline def fetchAnd(value: UInt): UInt = fetchAnd(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchAnd(value: UInt, order: MemoryOrder): UInt = Intrinsics.unsignedOf(Intrinsics.atomicFetchAnd(address, value.toInt, order))

  /** Returns the previous value. */
  @alwaysinline def fetchOr(value: UInt): UInt = fetchOr(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchOr(value: UInt, order: MemoryOrder): UInt = Intrinsics.unsignedOf(Intrinsics.atomicFetchOr(address, value.toInt, order))

  /** Returns the previous value. */
  @alwaysinline def fetchXor(value: UInt): UInt = fetchXor(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchXor(value: UInt, order: MemoryOrder): UInt = Intrinsics.unsignedOf(Intrinsics.atomicFetchXor(address, value.toInt, order))

}

/** Operations of `variable.atomic`, see [[atomic]]. */
final class AtomicULong private[scalanative] (private val address: RawPtr) extends AnyVal {
  import atomic.MemoryOrder

  @alwaysinline def load(): ULong = load(MemoryOrder.SeqCst)
  @alwaysinline def load(order: MemoryOrder): ULong = Intrinsics.unsignedOf(Intrinsics.atomicLoadLong(address, order))

  @alwaysinline def store(value: ULong): Unit = store(value, MemoryOrder.SeqCst)
  @alwaysinline def store(value: ULong, order: MemoryOrder): Unit = Intrinsics.atomicStore(address, value.toLong, order)

  /** Stores `value`, returns the previous one. */
  @alwaysinline def exchange(value: ULong): ULong = exchange(value, MemoryOrder.SeqCst)
  @alwaysinline def exchange(value: ULong, order: MemoryOrder): ULong = Intrinsics.unsignedOf(Intrinsics.atomicExchange(address, value.toLong, order))

  /** Stores `value` if the current one is `expected`, returns whether it did. */
  @alwaysinline def compareAndSet(expected: ULong, value: ULong): Boolean = compareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndSet(expected: ULong, value: ULong, order: MemoryOrder): Boolean = compareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndSet(expected: ULong, value: ULong, success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicCompareAndSet(address, expected.toLong, value.toLong, success, failure)

  /** As [[compareAndSet]], but may fail spuriously. Cheaper in a loop on some CPUs. */
  @alwaysinline def weakCompareAndSet(expected: ULong, value: ULong): Boolean = weakCompareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def weakCompareAndSet(expected: ULong, value: ULong, order: MemoryOrder): Boolean = weakCompareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def weakCompareAndSet(expected: ULong, value: ULong, success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicWeakCompareAndSet(address, expected.toLong, value.toLong, success, failure)

  /** Stores `value` if the current one is `expected`, returns the one it found. */
  @alwaysinline def compareAndExchange(expected: ULong, value: ULong): ULong = compareAndExchange(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndExchange(expected: ULong, value: ULong, order: MemoryOrder): ULong = compareAndExchange(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndExchange(expected: ULong, value: ULong, success: MemoryOrder, failure: MemoryOrder): ULong =
    Intrinsics.unsignedOf(Intrinsics.atomicCompareAndExchange(address, expected.toLong, value.toLong, success, failure))

  /** Returns the previous value. */
  @alwaysinline def fetchAdd(value: ULong): ULong = fetchAdd(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchAdd(value: ULong, order: MemoryOrder): ULong = Intrinsics.unsignedOf(Intrinsics.atomicFetchAdd(address, value.toLong, order))

  /** Returns the previous value. */
  @alwaysinline def fetchSub(value: ULong): ULong = fetchSub(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchSub(value: ULong, order: MemoryOrder): ULong = Intrinsics.unsignedOf(Intrinsics.atomicFetchSub(address, value.toLong, order))

  /** Returns the previous value. */
  @alwaysinline def fetchAnd(value: ULong): ULong = fetchAnd(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchAnd(value: ULong, order: MemoryOrder): ULong = Intrinsics.unsignedOf(Intrinsics.atomicFetchAnd(address, value.toLong, order))

  /** Returns the previous value. */
  @alwaysinline def fetchOr(value: ULong): ULong = fetchOr(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchOr(value: ULong, order: MemoryOrder): ULong = Intrinsics.unsignedOf(Intrinsics.atomicFetchOr(address, value.toLong, order))

  /** Returns the previous value. */
  @alwaysinline def fetchXor(value: ULong): ULong = fetchXor(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchXor(value: ULong, order: MemoryOrder): ULong = Intrinsics.unsignedOf(Intrinsics.atomicFetchXor(address, value.toLong, order))

}

/** Operations of `variable.atomic`, see [[atomic]]. */
final class AtomicUSize private[scalanative] (private val address: RawPtr) extends AnyVal {
  import atomic.MemoryOrder

  @alwaysinline def load(): USize = load(MemoryOrder.SeqCst)
  @alwaysinline def load(order: MemoryOrder): USize = Intrinsics.unsignedOf(Intrinsics.atomicLoadRawSize(address, order))

  @alwaysinline def store(value: USize): Unit = store(value, MemoryOrder.SeqCst)
  @alwaysinline def store(value: USize, order: MemoryOrder): Unit = Intrinsics.atomicStore(address, toRawSize(value), order)

  /** Stores `value`, returns the previous one. */
  @alwaysinline def exchange(value: USize): USize = exchange(value, MemoryOrder.SeqCst)
  @alwaysinline def exchange(value: USize, order: MemoryOrder): USize = Intrinsics.unsignedOf(Intrinsics.atomicExchange(address, toRawSize(value), order))

  /** Stores `value` if the current one is `expected`, returns whether it did. */
  @alwaysinline def compareAndSet(expected: USize, value: USize): Boolean = compareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndSet(expected: USize, value: USize, order: MemoryOrder): Boolean = compareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndSet(expected: USize, value: USize, success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicCompareAndSet(address, toRawSize(expected), toRawSize(value), success, failure)

  /** As [[compareAndSet]], but may fail spuriously. Cheaper in a loop on some CPUs. */
  @alwaysinline def weakCompareAndSet(expected: USize, value: USize): Boolean = weakCompareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def weakCompareAndSet(expected: USize, value: USize, order: MemoryOrder): Boolean = weakCompareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def weakCompareAndSet(expected: USize, value: USize, success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicWeakCompareAndSet(address, toRawSize(expected), toRawSize(value), success, failure)

  /** Stores `value` if the current one is `expected`, returns the one it found. */
  @alwaysinline def compareAndExchange(expected: USize, value: USize): USize = compareAndExchange(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndExchange(expected: USize, value: USize, order: MemoryOrder): USize = compareAndExchange(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndExchange(expected: USize, value: USize, success: MemoryOrder, failure: MemoryOrder): USize =
    Intrinsics.unsignedOf(Intrinsics.atomicCompareAndExchange(address, toRawSize(expected), toRawSize(value), success, failure))

  /** Returns the previous value. */
  @alwaysinline def fetchAdd(value: USize): USize = fetchAdd(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchAdd(value: USize, order: MemoryOrder): USize = Intrinsics.unsignedOf(Intrinsics.atomicFetchAdd(address, toRawSize(value), order))

  /** Returns the previous value. */
  @alwaysinline def fetchSub(value: USize): USize = fetchSub(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchSub(value: USize, order: MemoryOrder): USize = Intrinsics.unsignedOf(Intrinsics.atomicFetchSub(address, toRawSize(value), order))

  /** Returns the previous value. */
  @alwaysinline def fetchAnd(value: USize): USize = fetchAnd(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchAnd(value: USize, order: MemoryOrder): USize = Intrinsics.unsignedOf(Intrinsics.atomicFetchAnd(address, toRawSize(value), order))

  /** Returns the previous value. */
  @alwaysinline def fetchOr(value: USize): USize = fetchOr(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchOr(value: USize, order: MemoryOrder): USize = Intrinsics.unsignedOf(Intrinsics.atomicFetchOr(address, toRawSize(value), order))

  /** Returns the previous value. */
  @alwaysinline def fetchXor(value: USize): USize = fetchXor(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchXor(value: USize, order: MemoryOrder): USize = Intrinsics.unsignedOf(Intrinsics.atomicFetchXor(address, toRawSize(value), order))

}

/** Operations of `variable.atomic`, see [[atomic]]. */
final class AtomicRawPtr private[scalanative] (private val address: RawPtr) extends AnyVal {
  import atomic.MemoryOrder

  @alwaysinline def load(): RawPtr = load(MemoryOrder.SeqCst)
  @alwaysinline def load(order: MemoryOrder): RawPtr = Intrinsics.atomicLoadRawPtr(address, order)

  @alwaysinline def store(value: RawPtr): Unit = store(value, MemoryOrder.SeqCst)
  @alwaysinline def store(value: RawPtr, order: MemoryOrder): Unit = Intrinsics.atomicStore(address, value, order)

  /** Stores `value`, returns the previous one. */
  @alwaysinline def exchange(value: RawPtr): RawPtr = exchange(value, MemoryOrder.SeqCst)
  @alwaysinline def exchange(value: RawPtr, order: MemoryOrder): RawPtr = Intrinsics.atomicExchange(address, value, order)

  /** Stores `value` if the current one is `expected`, returns whether it did. */
  @alwaysinline def compareAndSet(expected: RawPtr, value: RawPtr): Boolean = compareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndSet(expected: RawPtr, value: RawPtr, order: MemoryOrder): Boolean = compareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndSet(expected: RawPtr, value: RawPtr, success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicCompareAndSet(address, expected, value, success, failure)

  /** As [[compareAndSet]], but may fail spuriously. Cheaper in a loop on some CPUs. */
  @alwaysinline def weakCompareAndSet(expected: RawPtr, value: RawPtr): Boolean = weakCompareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def weakCompareAndSet(expected: RawPtr, value: RawPtr, order: MemoryOrder): Boolean = weakCompareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def weakCompareAndSet(expected: RawPtr, value: RawPtr, success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicWeakCompareAndSet(address, expected, value, success, failure)

  /** Stores `value` if the current one is `expected`, returns the one it found. */
  @alwaysinline def compareAndExchange(expected: RawPtr, value: RawPtr): RawPtr = compareAndExchange(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndExchange(expected: RawPtr, value: RawPtr, order: MemoryOrder): RawPtr = compareAndExchange(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndExchange(expected: RawPtr, value: RawPtr, success: MemoryOrder, failure: MemoryOrder): RawPtr =
    Intrinsics.atomicCompareAndExchange(address, expected, value, success, failure)

}

/** Operations of `variable.atomic`, see [[atomic]]. */
final class AtomicRawSize private[scalanative] (private val address: RawPtr) extends AnyVal {
  import atomic.MemoryOrder

  @alwaysinline def load(): RawSize = load(MemoryOrder.SeqCst)
  @alwaysinline def load(order: MemoryOrder): RawSize = Intrinsics.atomicLoadRawSize(address, order)

  @alwaysinline def store(value: RawSize): Unit = store(value, MemoryOrder.SeqCst)
  @alwaysinline def store(value: RawSize, order: MemoryOrder): Unit = Intrinsics.atomicStore(address, value, order)

  /** Stores `value`, returns the previous one. */
  @alwaysinline def exchange(value: RawSize): RawSize = exchange(value, MemoryOrder.SeqCst)
  @alwaysinline def exchange(value: RawSize, order: MemoryOrder): RawSize = Intrinsics.atomicExchange(address, value, order)

  /** Stores `value` if the current one is `expected`, returns whether it did. */
  @alwaysinline def compareAndSet(expected: RawSize, value: RawSize): Boolean = compareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndSet(expected: RawSize, value: RawSize, order: MemoryOrder): Boolean = compareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndSet(expected: RawSize, value: RawSize, success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicCompareAndSet(address, expected, value, success, failure)

  /** As [[compareAndSet]], but may fail spuriously. Cheaper in a loop on some CPUs. */
  @alwaysinline def weakCompareAndSet(expected: RawSize, value: RawSize): Boolean = weakCompareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def weakCompareAndSet(expected: RawSize, value: RawSize, order: MemoryOrder): Boolean = weakCompareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def weakCompareAndSet(expected: RawSize, value: RawSize, success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicWeakCompareAndSet(address, expected, value, success, failure)

  /** Stores `value` if the current one is `expected`, returns the one it found. */
  @alwaysinline def compareAndExchange(expected: RawSize, value: RawSize): RawSize = compareAndExchange(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndExchange(expected: RawSize, value: RawSize, order: MemoryOrder): RawSize = compareAndExchange(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndExchange(expected: RawSize, value: RawSize, success: MemoryOrder, failure: MemoryOrder): RawSize =
    Intrinsics.atomicCompareAndExchange(address, expected, value, success, failure)

  /** Returns the previous value. */
  @alwaysinline def fetchAdd(value: RawSize): RawSize = fetchAdd(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchAdd(value: RawSize, order: MemoryOrder): RawSize = Intrinsics.atomicFetchAdd(address, value, order)

  /** Returns the previous value. */
  @alwaysinline def fetchSub(value: RawSize): RawSize = fetchSub(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchSub(value: RawSize, order: MemoryOrder): RawSize = Intrinsics.atomicFetchSub(address, value, order)

  /** Returns the previous value. */
  @alwaysinline def fetchAnd(value: RawSize): RawSize = fetchAnd(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchAnd(value: RawSize, order: MemoryOrder): RawSize = Intrinsics.atomicFetchAnd(address, value, order)

  /** Returns the previous value. */
  @alwaysinline def fetchOr(value: RawSize): RawSize = fetchOr(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchOr(value: RawSize, order: MemoryOrder): RawSize = Intrinsics.atomicFetchOr(address, value, order)

  /** Returns the previous value. */
  @alwaysinline def fetchXor(value: RawSize): RawSize = fetchXor(value, MemoryOrder.SeqCst)
  @alwaysinline def fetchXor(value: RawSize, order: MemoryOrder): RawSize = Intrinsics.atomicFetchXor(address, value, order)

}

/** Operations of `variable.atomic`, see [[atomic]]. */
final class AtomicPtr[T] private[scalanative] (private val address: RawPtr) extends AnyVal {
  import atomic.MemoryOrder

  @alwaysinline def load(): Ptr[T] = load(MemoryOrder.SeqCst)
  @alwaysinline def load(order: MemoryOrder): Ptr[T] = fromRawPtr[T](Intrinsics.atomicLoadRawPtr(address, order))

  @alwaysinline def store(value: Ptr[T]): Unit = store(value, MemoryOrder.SeqCst)
  @alwaysinline def store(value: Ptr[T], order: MemoryOrder): Unit = Intrinsics.atomicStore(address, toRawPtr(value), order)

  /** Stores `value`, returns the previous one. */
  @alwaysinline def exchange(value: Ptr[T]): Ptr[T] = exchange(value, MemoryOrder.SeqCst)
  @alwaysinline def exchange(value: Ptr[T], order: MemoryOrder): Ptr[T] = fromRawPtr[T](Intrinsics.atomicExchange(address, toRawPtr(value), order))

  /** Stores `value` if the current one is `expected`, returns whether it did. */
  @alwaysinline def compareAndSet(expected: Ptr[T], value: Ptr[T]): Boolean = compareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndSet(expected: Ptr[T], value: Ptr[T], order: MemoryOrder): Boolean = compareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndSet(expected: Ptr[T], value: Ptr[T], success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicCompareAndSet(address, toRawPtr(expected), toRawPtr(value), success, failure)

  /** As [[compareAndSet]], but may fail spuriously. Cheaper in a loop on some CPUs. */
  @alwaysinline def weakCompareAndSet(expected: Ptr[T], value: Ptr[T]): Boolean = weakCompareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def weakCompareAndSet(expected: Ptr[T], value: Ptr[T], order: MemoryOrder): Boolean = weakCompareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def weakCompareAndSet(expected: Ptr[T], value: Ptr[T], success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicWeakCompareAndSet(address, toRawPtr(expected), toRawPtr(value), success, failure)

  /** Stores `value` if the current one is `expected`, returns the one it found. */
  @alwaysinline def compareAndExchange(expected: Ptr[T], value: Ptr[T]): Ptr[T] = compareAndExchange(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndExchange(expected: Ptr[T], value: Ptr[T], order: MemoryOrder): Ptr[T] = compareAndExchange(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndExchange(expected: Ptr[T], value: Ptr[T], success: MemoryOrder, failure: MemoryOrder): Ptr[T] =
    fromRawPtr[T](Intrinsics.atomicCompareAndExchange(address, toRawPtr(expected), toRawPtr(value), success, failure))

}

/** Operations of `variable.atomic`, see [[atomic]]. */
final class AtomicRef[T <: AnyRef] private[scalanative] (private val address: RawPtr) extends AnyVal {
  import atomic.MemoryOrder

  @alwaysinline def load(): T = load(MemoryOrder.SeqCst)
  @alwaysinline def load(order: MemoryOrder): T = Intrinsics.atomicLoadObject(address, order).asInstanceOf[T]

  @alwaysinline def store(value: T): Unit = store(value, MemoryOrder.SeqCst)
  @alwaysinline def store(value: T, order: MemoryOrder): Unit = Intrinsics.atomicStore(address, value, order)

  /** Stores `value`, returns the previous one. */
  @alwaysinline def exchange(value: T): T = exchange(value, MemoryOrder.SeqCst)
  @alwaysinline def exchange(value: T, order: MemoryOrder): T = Intrinsics.atomicExchange(address, value, order).asInstanceOf[T]

  /** Stores `value` if the current one is `expected`, returns whether it did. */
  @alwaysinline def compareAndSet(expected: T, value: T): Boolean = compareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndSet(expected: T, value: T, order: MemoryOrder): Boolean = compareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndSet(expected: T, value: T, success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicCompareAndSet(address, expected, value, success, failure)

  /** As [[compareAndSet]], but may fail spuriously. Cheaper in a loop on some CPUs. */
  @alwaysinline def weakCompareAndSet(expected: T, value: T): Boolean = weakCompareAndSet(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def weakCompareAndSet(expected: T, value: T, order: MemoryOrder): Boolean = weakCompareAndSet(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def weakCompareAndSet(expected: T, value: T, success: MemoryOrder, failure: MemoryOrder): Boolean =
    Intrinsics.atomicWeakCompareAndSet(address, expected, value, success, failure)

  /** Stores `value` if the current one is `expected`, returns the one it found. */
  @alwaysinline def compareAndExchange(expected: T, value: T): T = compareAndExchange(expected, value, MemoryOrder.SeqCst, MemoryOrder.SeqCst)
  @alwaysinline def compareAndExchange(expected: T, value: T, order: MemoryOrder): T = compareAndExchange(expected, value, order, order)
  /** `failure` is the order of the load when nothing is stored. */
  @alwaysinline def compareAndExchange(expected: T, value: T, success: MemoryOrder, failure: MemoryOrder): T =
    Intrinsics.atomicCompareAndExchange(address, expected, value, success, failure).asInstanceOf[T]

}

