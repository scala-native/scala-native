/*
 * Written by Doug Lea and Martin Buchholz with assistance from
 * members of JCP JSR-166 Expert Group and released to the public
 * domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

// Ported from JSR-166 CVS CompletableFutureTest.java r1.226.
package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent.CompletableFuture

import org.junit.Test

class CompletableFutureRecursiveChainsTest extends JSR166Test {
  import CompletableFutureTest.ExecutionMode
  import JSR166Test._

  /** Test long recursive chains of CompletableFutures with cascading
   *  completions
   */
  @SuppressWarnings(Array("FutureReturnValueIgnored"))
  @throws[Throwable]
  @Test def testRecursiveChains(): Unit = {
    for (m <- ExecutionMode.values) {
      for (addDeadEnds <- Array[Boolean](true, false)) {
        val `val` = 42
        val n =
          if (expensiveTests) 1000
          else 2
        val head = new CompletableFuture[Item]
        var tail = head
        for (i <- 0 until n) {
          if (addDeadEnds) m.thenApply(tail, (v: Item) => new Item(v.value + 1))
          tail = m.thenApply(tail, (v: Item) => new Item(v.value + 1))
          if (addDeadEnds)
            m.applyToEither(tail, tail, (v: Item) => new Item(v.value + 1))
          tail = m.applyToEither(tail, tail, (v: Item) => new Item(v.value + 1))
          if (addDeadEnds)
            m.thenCombine(
              tail,
              tail,
              (v: Item, w: Item) => new Item(v.value + 1)
            )
          tail = m.thenCombine(
            tail,
            tail,
            (v: Item, w: Item) => new Item(v.value + 1)
          )
        }
        head.complete(itemFor(`val`))
        mustEqual(`val` + 3 * n, tail.join())
      }
    }
  }
}
