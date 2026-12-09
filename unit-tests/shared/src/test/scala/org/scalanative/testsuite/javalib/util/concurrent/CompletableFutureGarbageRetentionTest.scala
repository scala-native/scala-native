/*
 * Written by Doug Lea and Martin Buchholz with assistance from
 * members of JCP JSR-166 Expert Group and released to the public
 * domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

// Ported from JSR-166 CVS CompletableFutureTest.java r1.226.
package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.CompletableFuture

import org.junit.Assert._
import org.junit.Test

class CompletableFutureGarbageRetentionTest
    extends JSR166Test
    with CompletableFutureOutcomeChecks {
  import JSR166Test._

  /** ant -Dvmoptions=-Xmx8m -Djsr166.expensiveTests=true
   *  -Djsr166.tckTestClass=CompletableFutureTest tck
   */
  @SuppressWarnings(Array("FutureReturnValueIgnored"))
  @throws[Throwable]
  @Test def testCoCompletionGarbageRetention(): Unit = {
    val n =
      if (expensiveTests) 1000000
      else 10
    val incomplete = new CompletableFuture[Item]
    var f: CompletableFuture[Item] = null
    for (i <- 0 until n) {
      f = new CompletableFuture[Item]
      f.runAfterEither(incomplete, () => {})
      f.complete(null)
      f = new CompletableFuture[Item]
      f.acceptEither(incomplete, (x: Item) => {})
      f.complete(null)
      f = new CompletableFuture[Item]
      f.applyToEither(incomplete, (x: Item) => x)
      f.complete(null)
      f = new CompletableFuture[Item]
      CompletableFuture.anyOf(f, incomplete)
      f.complete(null)
    }
    for (i <- 0 until n) {
      f = new CompletableFuture[Item]
      incomplete.runAfterEither(f, () => {})
      f.complete(null)
      f = new CompletableFuture[Item]
      incomplete.acceptEither(f, (x: Item) => {})
      f.complete(null)
      f = new CompletableFuture[Item]
      incomplete.applyToEither(f, (x: Item) => x)
      f.complete(null)
      f = new CompletableFuture[Item]
      CompletableFuture.anyOf(incomplete, f)
      f.complete(null)
    }
  }

  /** Reproduction recipe for: 8160402: Garbage retention with
   *  CompletableFuture.anyOf cvs update -D '2016-05-01'
   *  ./src/main/java/util/concurrent/CompletableFuture.java && ant
   *  -Dvmoptions=-Xmx8m -Djsr166.expensiveTests=true
   *  -Djsr166.tckTestClass=CompletableFutureTest
   *  -Djsr166.methodFilter=testAnyOfGarbageRetention tck; cvs update -A
   */
  @throws[Throwable]
  @Test def testAnyOfGarbageRetention(): Unit = {
    for (v <- Array[Item](one, null)) {
      val n =
        if (expensiveTests) 100000
        else 10
      @SuppressWarnings(Array("unchecked")) val fs =
        new Array[CompletableFuture[_ <: AnyRef]](100)
          .asInstanceOf[Array[CompletableFuture[Item]]]
      for (i <- 0 until fs.length) {
        fs(i) = new CompletableFuture[Item]
      }
      fs(fs.length - 1).complete(v)
      for (i <- 0 until n) {
        checkCompletedNormally(CompletableFuture.anyOf(fs: _*), v)
      }
    }
  }

  /** Checks for garbage retention with allOf.
   *
   *  As of 2016-07, fails with OOME: ant -Dvmoptions=-Xmx8m
   *  -Djsr166.expensiveTests=true -Djsr166.tckTestClass=CompletableFutureTest
   *  -Djsr166.methodFilter=testCancelledAllOfGarbageRetention tck
   */
  @throws[Throwable]
  @Test def testCancelledAllOfGarbageRetention(): Unit = {
    val n =
      if (expensiveTests) 100000
      else 10
    @SuppressWarnings(Array("unchecked")) val fs =
      new Array[CompletableFuture[_ <: AnyRef]](100)
        .asInstanceOf[Array[CompletableFuture[Item]]]
    for (i <- 0 until fs.length) {
      fs(i) = new CompletableFuture[Item]
    }
    for (i <- 0 until n) {
      assertTrue(CompletableFuture.allOf(fs: _*).cancel(false))
    }
  }

  /** Checks for garbage retention when a dependent future is cancelled and
   *  garbage-collected. 8161600: Garbage retention when source
   *  CompletableFutures are never completed
   *
   *  As of 2016-07, fails with OOME: ant -Dvmoptions=-Xmx8m
   *  -Djsr166.expensiveTests=true -Djsr166.tckTestClass=CompletableFutureTest
   *  -Djsr166.methodFilter=testCancelledGarbageRetention tck
   */
  @throws[Throwable]
  @Test def testCancelledGarbageRetention(): Unit = {
    val n =
      if (expensiveTests) 100000
      else 10
    val neverCompleted = new CompletableFuture[Item]
    for (i <- 0 until n) {
      assertTrue(neverCompleted.thenRun(() => {}).cancel(true))
    }
  }
}
