/*
 * Written by Doug Lea and Martin Buchholz with assistance from
 * members of JCP JSR-166 Expert Group and released to the public
 * domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

// Ported from JSR-166 CVS CompletableFutureTest.java r1.226.
package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.{CompletableFuture, ForkJoinTask}

import org.junit.Assert._
import org.junit.Test

class CompletableFutureNormalCompositionTckTest
    extends JSR166Test
    with CompletableFutureOutcomeChecks {
  import CompletableFutureTest.{
    CompletableFutureInc, ExecutionMode, IncFunction, Noop, NoopConsumer,
    SubtractFunction, inc, subtract
  }
  import CompletableFutureTestFixtures.CheckedAction
  import JSR166Test._

  private def forEachExecutionMode(
      test: (ExecutionMode, () => Unit) => Unit
  ): Unit = {
    for (mode <- ExecutionMode.values) {
      if (mode eq ExecutionMode.SYNC) {
        // The Native runner can already be on a ForkJoinPool worker. Use a
        // regular thread for the original non-pool synchronous callback check.
        awaitTermination(newStartedThread(new CheckedRunnable {
          def realRun(): Unit = {
            val caller = Thread.currentThread()
            assertNull(ForkJoinTask.getPool())
            test(
              mode,
              () => {
                assertNull(ForkJoinTask.getPool())
                assertSame(caller, Thread.currentThread())
              }
            )
          }
        }))
      } else {
        test(mode, () => ())
      }
    }
  }

  private def assertInvokedInSync(
      mode: ExecutionMode,
      callbacks: CheckedAction*
  ): Unit =
    if (mode eq ExecutionMode.SYNC) callbacks.foreach(_.assertinvoked())

  /** thenCombine result completes normally after normal completion of sources
   */
  @Test def testThenCombine_normalCompletion(): Unit = {
    forEachExecutionMode { (m, checkCaller) =>
      val synchronous = m eq ExecutionMode.SYNC
      for (fFirst <- Array[Boolean](true, false)) {
        for (v1 <- Array[Item](one, null)) {
          for (v2 <- Array[Item](two, null)) {
            val f = new CompletableFuture[Item]
            val g = new CompletableFuture[Item]
            val rs = new Array[SubtractFunction](6)
            for (i <- 0 until rs.length) {
              rs(i) = new SubtractFunction(m) {
                override def apply(x: Item, y: Item): Item = {
                  checkCaller()
                  super.apply(x, y)
                }
              }
            }
            val fst =
              if (fFirst) f
              else g
            val snd =
              if (!fFirst) f
              else g
            val w1 =
              if (fFirst) v1
              else v2
            val w2 =
              if (!fFirst) v1
              else v2
            val h0 = m.thenCombine(f, g, rs(0))
            val h1 = m.thenCombine(fst, fst, rs(1))
            assertTrue(fst.complete(w1))
            if (synchronous) rs(1).assertinvoked()
            val h2 = m.thenCombine(f, g, rs(2))
            val h3 = m.thenCombine(fst, fst, rs(3))
            if (synchronous) rs(3).assertinvoked()
            checkIncomplete(h0)
            rs(0).assertNotinvoked()
            checkIncomplete(h2)
            rs(2).assertNotinvoked()
            checkCompletedNormally(h1, subtract(w1, w1))
            checkCompletedNormally(h3, subtract(w1, w1))
            rs(1).assertValue(subtract(w1, w1))
            rs(3).assertValue(subtract(w1, w1))
            assertTrue(snd.complete(w2))
            if (synchronous) {
              rs(0).assertinvoked()
              rs(2).assertinvoked()
            }
            val h4 = m.thenCombine(f, g, rs(4))
            if (synchronous) rs(4).assertinvoked()
            checkCompletedNormally(h0, subtract(v1, v2))
            checkCompletedNormally(h2, subtract(v1, v2))
            checkCompletedNormally(h4, subtract(v1, v2))
            rs(0).assertValue(subtract(v1, v2))
            rs(2).assertValue(subtract(v1, v2))
            rs(4).assertValue(subtract(v1, v2))
            checkCompletedNormally(f, v1)
            checkCompletedNormally(g, v2)
          }
        }
      }
    }
  }

  /** thenCompose result completes normally after normal completion of source
   */
  @Test def testThenCompose_normalCompletion(): Unit = {
    forEachExecutionMode { (m, checkCaller) =>
      for (createIncomplete <- Array[Boolean](true, false)) {
        for (v1 <- Array[Item](one, null)) {
          val f = new CompletableFuture[Item]
          val r = new CompletableFutureInc(m) {
            override def apply(x: Item): CompletableFuture[Item] = {
              checkCaller()
              super.apply(x)
            }
          }
          if (!createIncomplete) assertTrue(f.complete(v1))
          val g = m.thenCompose(f, r)
          if (createIncomplete) assertTrue(f.complete(v1))
          if (m eq ExecutionMode.SYNC) r.assertinvoked()
          checkCompletedNormally(g, inc(v1))
          checkCompletedNormally(f, v1)
          r.assertValue(v1)
        }
      }
    }
  }

  /** whenComplete action executes on normal completion, propagating source
   *  result.
   */
  @Test def testWhenComplete_normalCompletion(): Unit = {
    forEachExecutionMode { (m, checkCaller) =>
      for (createIncomplete <- Array[Boolean](true, false)) {
        for (v1 <- Array[Item](one, null)) {
          val ran = new AtomicInteger(0)
          val f = new CompletableFuture[Item]
          if (!createIncomplete) assertTrue(f.complete(v1))
          val g = m.whenComplete(
            f,
            (result: Item, t: Throwable) => {
              checkCaller()
              m.checkExecutionMode()
              assertSame(result, v1)
              assertNull(t)
              ran.getAndIncrement()

            }
          )
          if (createIncomplete) assertTrue(f.complete(v1))
          if (m eq ExecutionMode.SYNC) assertEquals(1, ran.get())
          checkCompletedNormally(g, v1)
          checkCompletedNormally(f, v1)
          assertEquals(1, ran.get())
        }
      }
    }
  }

  /** handle action completes normally with function value on normal completion
   *  of source
   */
  @Test def testHandle_normalCompletion(): Unit = {
    forEachExecutionMode { (m, checkCaller) =>
      for (createIncomplete <- Array[Boolean](true, false)) {
        for (v1 <- Array[Item](one, null)) {
          val f = new CompletableFuture[Item]
          val ran = new AtomicInteger(0)
          if (!createIncomplete) assertTrue(f.complete(v1))
          val g = m.handle(
            f,
            (result: Item, t: Throwable) => {
              checkCaller()
              m.checkExecutionMode()
              assertSame(result, v1)
              assertNull(t)
              ran.getAndIncrement()
              inc(v1)
            }
          )
          if (createIncomplete) assertTrue(f.complete(v1))
          if (m eq ExecutionMode.SYNC) assertEquals(1, ran.get())
          checkCompletedNormally(g, inc(v1))
          checkCompletedNormally(f, v1)
          assertEquals(1, ran.get())
        }
      }
    }
  }

  /** thenRun result completes normally after normal completion of source
   */
  // seq completion methods
  @Test def testThenRun_normalCompletion(): Unit = {
    forEachExecutionMode { (m, checkCaller) =>
      for (v1 <- Array[Item](one, null)) {
        val f = new CompletableFuture[Item]
        val rs = new Array[Noop](6)
        for (i <- 0 until rs.length) {
          rs(i) = new Noop(m) {
            override def run(): Unit = {
              checkCaller()
              super.run()
            }
          }
        }
        val h0 = m.thenRun(f, rs(0))
        val h1 = m.runAfterBoth(f, f, rs(1))
        val h2 = m.runAfterEither(f, f, rs(2))
        checkIncomplete(h0)
        checkIncomplete(h1)
        checkIncomplete(h2)
        assertTrue(f.complete(v1))
        assertInvokedInSync(m, rs(0), rs(1), rs(2))
        val h3 = m.thenRun(f, rs(3))
        assertInvokedInSync(m, rs(3))
        val h4 = m.runAfterBoth(f, f, rs(4))
        assertInvokedInSync(m, rs(4))
        val h5 = m.runAfterEither(f, f, rs(5))
        assertInvokedInSync(m, rs(5))
        checkCompletedNormally(h0, null)
        checkCompletedNormally(h1, null)
        checkCompletedNormally(h2, null)
        checkCompletedNormally(h3, null)
        checkCompletedNormally(h4, null)
        checkCompletedNormally(h5, null)
        checkCompletedNormally(f, v1)
        for (r <- rs) {
          r.assertinvoked()
        }
      }
    }
  }

  /** thenApply result completes normally after normal completion of source
   */
  @Test def testThenApply_normalCompletion(): Unit = {
    forEachExecutionMode { (m, checkCaller) =>
      for (v1 <- Array[Item](one, null)) {
        val f = new CompletableFuture[Item]
        val rs = new Array[IncFunction](4)
        for (i <- 0 until rs.length) {
          rs(i) = new IncFunction(m) {
            override def apply(x: Item): Item = {
              checkCaller()
              super.apply(x)
            }
          }
        }
        val h0 = m.thenApply(f, rs(0))
        val h1 = m.applyToEither(f, f, rs(1))
        checkIncomplete(h0)
        checkIncomplete(h1)
        assertTrue(f.complete(v1))
        assertInvokedInSync(m, rs(0), rs(1))
        val h2 = m.thenApply(f, rs(2))
        assertInvokedInSync(m, rs(2))
        val h3 = m.applyToEither(f, f, rs(3))
        assertInvokedInSync(m, rs(3))
        checkCompletedNormally(h0, inc(v1))
        checkCompletedNormally(h1, inc(v1))
        checkCompletedNormally(h2, inc(v1))
        checkCompletedNormally(h3, inc(v1))
        checkCompletedNormally(f, v1)
        for (r <- rs) {
          r.assertValue(inc(v1))
        }
      }
    }
  }

  /** thenAccept result completes normally after normal completion of source
   */
  @Test def testThenAccept_normalCompletion(): Unit = {
    forEachExecutionMode { (m, checkCaller) =>
      for (v1 <- Array[Item](one, null)) {
        val f = new CompletableFuture[Item]
        val rs = new Array[NoopConsumer](4)
        for (i <- 0 until rs.length) {
          rs(i) = new NoopConsumer(m) {
            override def accept(x: Item): Unit = {
              checkCaller()
              super.accept(x)
            }
          }
        }
        val h0 = m.thenAccept(f, rs(0))
        val h1 = m.acceptEither(f, f, rs(1))
        checkIncomplete(h0)
        checkIncomplete(h1)
        assertTrue(f.complete(v1))
        assertInvokedInSync(m, rs(0), rs(1))
        val h2 = m.thenAccept(f, rs(2))
        assertInvokedInSync(m, rs(2))
        val h3 = m.acceptEither(f, f, rs(3))
        assertInvokedInSync(m, rs(3))
        checkCompletedNormally(h0, null)
        checkCompletedNormally(h1, null)
        checkCompletedNormally(h2, null)
        checkCompletedNormally(h3, null)
        checkCompletedNormally(f, v1)
        for (r <- rs) {
          r.assertValue(v1)
        }
      }
    }
  }
}
