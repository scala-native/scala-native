/*
 * Written by Doug Lea and Martin Buchholz with assistance from
 * members of JCP JSR-166 Expert Group and released to the public
 * domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

package org.scalanative.testsuite.javalib.util.concurrent

import java.util.concurrent._
import java.util.{ArrayList, Collection, Comparator, List, Set}

import org.junit.Assert._
import org.junit.Test

class ExecutorCompletionService9Test extends JSR166Test {
  @throws[InterruptedException]
  @throws[ExecutionException]
  def solveAll(e: Executor, solvers: Collection[Callable[Integer]]): Unit = {
    val cs = new ExecutorCompletionService[Integer](e)
    solvers.forEach(cs.submit(_))
    for (i <- solvers.size until 0 by -1) {
      val r = cs.take.get
      if (r != null) use(r)
    }
  }
  @throws[InterruptedException]
  def solveAny(e: Executor, solvers: Collection[Callable[Integer]]): Unit = {
    val cs =
      new ExecutorCompletionService[Integer](e)
    val n = solvers.size
    val futures = new ArrayList[Future[Integer]](n)
    var result: Integer = null
    try {
      solvers.forEach((solver: Callable[Integer]) =>
        futures.add(cs.submit(solver))
      )
      import scala.util.control.Breaks._
      breakable {
        for (i <- n until 0 by -1) {
          try {
            val r = cs.take.get
            if (r != null) {
              result = r
              break()
            }
          } catch { case ignore: ExecutionException => () }
        }
      }
    } finally futures.forEach((future: Future[Integer]) => future.cancel(true))
    if (result != null) use(result)
  }
  var results: ArrayList[Integer] = null
  def use(x: Integer): Unit = {
    if (results == null) results = new ArrayList[Integer]()
    results.add(x)
  }

  /** The first "solvers" sample code in the class javadoc works.
   */
  @throws[InterruptedException]
  @throws[ExecutionException]
  @Test def testSolveAll(): Unit = {
    results = null
    val solvers = Set.of[Callable[Integer]](
      () => null,
      () => Integer.valueOf(1),
      () => Integer.valueOf(2),
      () => Integer.valueOf(3),
      () => null
    )
    solveAll(cachedThreadPool, solvers)
    results.sort(Comparator.naturalOrder[Integer]())
    assertEquals(List.of[Integer](1, 2, 3), results)
  }

  /** The second "solvers" sample code in the class javadoc works.
   */
  @throws[InterruptedException]
  @Test def testSolveAny(): Unit = {
    results = null
    val solvers = Set.of[Callable[Integer]](
      () => throw new ArithmeticException,
      () => null,
      () => Integer.valueOf(1),
      () => Integer.valueOf(2)
    )
    solveAny(cachedThreadPool, solvers)
    assertEquals(1, results.size)
    val elt = results.get(0)
    assertTrue(elt.equals(Integer.valueOf(1)) || elt.equals(Integer.valueOf(2)))
  }
}
