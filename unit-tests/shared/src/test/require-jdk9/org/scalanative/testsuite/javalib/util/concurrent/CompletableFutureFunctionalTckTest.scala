/*
 * Written by Doug Lea and Martin Buchholz with assistance from
 * members of JCP JSR-166 Expert Group and released to the public
 * domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

// Ported from JSR-166 CVS CompletableFutureTest.java r1.226.
package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.CompletableFuture.{completedFuture, failedFuture}
import java.util.concurrent.atomic.{AtomicInteger, AtomicReference}
import java.util.concurrent.{
  CompletableFuture, CompletionException, ExecutionException
}
import java.util.function.{BiConsumer, Function}

import org.junit.Assert._
import org.junit.Test

class CompletableFutureFunctionalTckTest extends JSR166Test {
  import JSR166Test._

  object Monad {
    class ZeroException extends RuntimeException("monadic zero") {}

    // "return", "unit"
    def unit[T](value: T): CompletableFuture[T] = completedFuture(value)

    // monadic zero ?
    def zero[T](): CompletableFuture[T] = failedFuture(new Monad.ZeroException)

    // >=>
    def compose[T, U, V](
        f: Function[T, CompletableFuture[U]],
        g: Function[U, CompletableFuture[V]]
    ): Function[T, CompletableFuture[V]] = (x: T) => f.apply(x).thenCompose(g)

    def assertZero[T](f: CompletableFuture[T]): Unit = {
      try {
        val res = f.getNow(null.asInstanceOf[AnyRef].asInstanceOf[T])
        throw new AssertionError("should throw, got: " + f)
      } catch {
        case success: CompletionException =>
          assertTrue(success.getCause().isInstanceOf[Monad.ZeroException])
      }
    }

    def assertFutureEquals[T](
        f: CompletableFuture[T],
        g: CompletableFuture[T]
    ): Unit = {
      var fval: T = null.asInstanceOf[T]
      var gval: T = null.asInstanceOf[T]
      var fex: Throwable = null
      var gex: Throwable = null
      try fval = f.get()
      catch {
        case ex: ExecutionException =>
          fex = ex.getCause()
        case ex: Throwable =>
          fex = ex
      }
      try gval = g.get()
      catch {
        case ex: ExecutionException =>
          gex = ex.getCause()
        case ex: Throwable =>
          gex = ex
      }
      if (fex != null || gex != null) assertSame(fex.getClass(), gex.getClass())
      else assertEquals(fval, gval)
    }

    class PlusFuture[T <: AnyRef] extends CompletableFuture[T] {
      val firstFailure = new AtomicReference[Throwable](null)
    }

    /** Implements "monadic plus". */
    def plus[T <: AnyRef](
        f: CompletableFuture[_ <: T],
        g: CompletableFuture[_ <: T]
    ): CompletableFuture[T] = {
      val plus = new Monad.PlusFuture[T]
      val action: BiConsumer[T, Throwable] = (result: T, ex: Throwable) => {
        try
          if (ex == null) {
            if (plus.complete(result))
              if (plus.firstFailure.get() != null)
                plus.firstFailure.set(null)
          } else if (plus.firstFailure.compareAndSet(null, ex)) {
            if (plus.isDone)
              plus.firstFailure.set(null)
          } else {
            // first failure has precedence
            val first = plus.firstFailure.getAndSet(null)
            // may fail with "Self-suppression not permitted"
            try first.addSuppressed(ex)
            catch { case ignored: Exception => }
            plus.completeExceptionally(first)
          }
        catch {
          case unexpected: Throwable => plus.completeExceptionally(unexpected)
        }
      }
      f.whenComplete(action)
      g.whenComplete(action)
      plus
    }
  }

  /** CompletableFuture is an additive monad - sort of.
   *  https://en.wikipedia.org/wiki/Monad_(functional_programming)#Additive_monads
   */
  @throws[Throwable]
  @Test def testAdditiveMonad(): Unit = {
    import java.lang.{Long => jlLong}
    val unit: Function[jlLong, CompletableFuture[jlLong]] = Monad.unit
    val zero: CompletableFuture[jlLong] = Monad.zero()
    // Some mutually non-commutative functions
    val triple: Function[jlLong, CompletableFuture[jlLong]] = (x: jlLong) =>
      Monad.unit(3 * x)
    val inc: Function[jlLong, CompletableFuture[jlLong]] = (x: jlLong) =>
      Monad.unit(x + 1)
    // unit is a right identity: m >>= unit === m
    Monad.assertFutureEquals(
      inc.apply(5L: jlLong).thenCompose(unit),
      inc.apply(5L: jlLong)
    )
    // unit is a left identity: (unit x) >>= f === f x
    Monad.assertFutureEquals(
      unit.apply(5L: jlLong).thenCompose(inc),
      inc.apply(5L: jlLong)
    )
    // associativity: (m >>= f) >>= g === m >>= ( \x -> (f x >>= g) )
    Monad.assertFutureEquals(
      unit.apply(5L: jlLong).thenCompose(inc).thenCompose(triple),
      unit
        .apply(5L: jlLong)
        .thenCompose((x: jlLong) => inc.apply(x).thenCompose(triple))
    )
    // The case for CompletableFuture as an additive monad is weaker...
    // zero is a monadic zero
    Monad.assertZero(zero)
    // left zero: zero >>= f === zero
    Monad.assertZero(zero.thenCompose(inc))
    // right zero: f >>= (\x -> zero) === zero
    Monad.assertZero(inc.apply(5L).thenCompose((x: jlLong) => zero))
    // f plus zero === f
    Monad.assertFutureEquals(
      Monad.unit(5L: jlLong),
      Monad.plus(Monad.unit(5L: jlLong), zero)
    )
    // zero plus f === f
    Monad.assertFutureEquals(
      Monad.unit(5L: jlLong),
      Monad.plus(zero, Monad.unit(5L: jlLong))
    )
    // zero plus zero === zero
    Monad.assertZero(Monad.plus(zero, zero))
    val f = Monad.plus(Monad.unit(5L: jlLong), Monad.unit(8L: jlLong))
    // non-determinism
    assertTrue(f.get().longValue() == 5L || f.get().longValue() == 8L)

    val godot = new CompletableFuture[jlLong]
    // f plus godot === f (doesn't wait for godot)
    Monad.assertFutureEquals(
      Monad.unit(5L: jlLong),
      Monad.plus(Monad.unit(5L: jlLong), godot)
    )
    // godot plus f === f (doesn't wait for godot)
    Monad.assertFutureEquals(
      Monad.unit(5L: jlLong),
      Monad.plus(godot, Monad.unit(5L: jlLong))
    )
  }

  /** A single CompletableFuture with many dependents. A demo of scalability -
   *  runtime is O(n).
   */
  @SuppressWarnings(Array("FutureReturnValueIgnored"))
  @throws[Throwable]
  @Test def testManyDependents(): Unit = {
    val n =
      if (expensiveTests) 1000000
      else 10
    val head = new CompletableFuture[Void]
    val complete = CompletableFuture.completedFuture(null.asInstanceOf[Void])
    val count = new AtomicInteger(0)
    for (i <- 0 until n) {
      head.thenRun(() => count.getAndIncrement())
      head.thenAccept((x: Void) => count.getAndIncrement())
      head.thenApply[Integer]((x: Void) =>
        Integer.valueOf(count.getAndIncrement())
      )
      head.runAfterBoth(complete, () => count.getAndIncrement())
      head.thenAcceptBoth(
        complete,
        (x: Void, y: Void) => count.getAndIncrement()
      )
      head.thenCombine[Void, Integer](
        complete,
        (x: Void, y: Void) => Integer.valueOf(count.getAndIncrement())
      )
      complete.runAfterBoth(head, () => count.getAndIncrement())
      complete.thenAcceptBoth(
        head,
        (x: Void, y: Void) => count.getAndIncrement()
      )
      complete.thenCombine[Void, Integer](
        head,
        (x: Void, y: Void) => Integer.valueOf(count.getAndIncrement())
      )
      head.runAfterEither(
        new CompletableFuture[Void],
        () => count.getAndIncrement()
      )
      head.acceptEither(
        new CompletableFuture[Void],
        (x: Void) => count.getAndIncrement()
      )
      head.applyToEither[Integer](
        new CompletableFuture[Void],
        (x: Void) => Integer.valueOf(count.getAndIncrement())
      )
      new CompletableFuture[Void]()
        .runAfterEither(head, () => count.getAndIncrement())
      new CompletableFuture[Void]()
        .acceptEither(head, (x: Void) => count.getAndIncrement())
      new CompletableFuture[Void]()
        .applyToEither[Integer](
          head,
          (x: Void) => Integer.valueOf(count.getAndIncrement())
        )
    }
    head.complete(null)
    assertEquals(5 * 3 * n, count.get())
  }
}
