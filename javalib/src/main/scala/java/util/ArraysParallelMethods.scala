package java.util

/* This code is generated from ArraysParallelMethods.scala.gyb.
 * Any edits here and not in the .gyb will be lost when this file is next
 * generated.
 */

// format: off

import java.util.concurrent.{
  CountedCompleter,
  ForkJoinPool,
  ForkJoinTask,
  RecursiveAction
}
import java.util.function._
import java.{lang => jl}

import scala.scalanative.meta.LinktimeInfo.isMultithreadingEnabled

/* Per element type helpers behind `Arrays.parallelPrefix`,
 * `Arrays.parallelSetAll` and `Arrays.parallelSort`.
 *
 * They run in the common `ForkJoinPool` only when multithreading is enabled,
 * the pool has more than one worker and the range is large enough to pay for
 * the tasks. Otherwise they use the sequential algorithms. The multithreading
 * check must stay a link-time `if` in each method, so that single-threaded
 * builds do not reach the pool.
 */
private[util] trait ArraysParallelMethods { self: Arrays.type =>
  import ArraysParallelMethods._

  final private[util] def parallelPrefixImpl(
      a: Array[scala.Double],
      fromIndex: Int,
      toIndex: Int,
      op: DoubleBinaryOperator
  ): Unit = {
    if (isMultithreadingEnabled) {
      val n = toIndex - fromIndex
      if (useCommonPool(n, MinParallelPrefixSize)) {
        val p = n / (ForkJoinPool.getCommonPoolParallelism() << 3)
        val threshold = if (p <= MinPrefixPartition) MinPrefixPartition else p
        new DoubleCumulateTask(
          null, op, a, fromIndex, toIndex, threshold, fromIndex, toIndex
        ).invoke()
      } else {
        sequentialPrefix(a, fromIndex, toIndex, op)
      }
    } else {
      sequentialPrefix(a, fromIndex, toIndex, op)
    }
  }

  private def sequentialPrefix(
      a: Array[scala.Double],
      fromIndex: Int,
      toIndex: Int,
      op: DoubleBinaryOperator
  ): Unit = {
    if (toIndex - fromIndex > 1) {
      var sum = a(fromIndex)
      var i = fromIndex + 1
      while (i < toIndex) {
        sum = op.applyAsDouble(sum, a(i))
        a(i) = sum
        i += 1
      }
    }
  }

  final private[util] def parallelSetAllImpl(
      a: Array[scala.Double],
      generator: IntToDoubleFunction
  ): Unit = {
    if (isMultithreadingEnabled) {
      val n = a.length
      if (useCommonPool(n, MinParallelSetAllSize)) {
        val p = n / (ForkJoinPool.getCommonPoolParallelism() << 3)
        val threshold = if (p <= MinSetAllPartition) MinSetAllPartition else p
        new DoubleSetAllTask(null, a, generator, 0, n, threshold).invoke()
      } else {
        sequentialSetAll(a, generator)
      }
    } else {
      sequentialSetAll(a, generator)
    }
  }

  private def sequentialSetAll(a: Array[scala.Double], generator: IntToDoubleFunction): Unit = {
    var i = 0
    while (i < a.length) {
      a(i) = generator.applyAsDouble(i)
      i += 1
    }
  }

  final private[util] def parallelPrefixImpl(
      a: Array[scala.Int],
      fromIndex: Int,
      toIndex: Int,
      op: IntBinaryOperator
  ): Unit = {
    if (isMultithreadingEnabled) {
      val n = toIndex - fromIndex
      if (useCommonPool(n, MinParallelPrefixSize)) {
        val p = n / (ForkJoinPool.getCommonPoolParallelism() << 3)
        val threshold = if (p <= MinPrefixPartition) MinPrefixPartition else p
        new IntCumulateTask(
          null, op, a, fromIndex, toIndex, threshold, fromIndex, toIndex
        ).invoke()
      } else {
        sequentialPrefix(a, fromIndex, toIndex, op)
      }
    } else {
      sequentialPrefix(a, fromIndex, toIndex, op)
    }
  }

  private def sequentialPrefix(
      a: Array[scala.Int],
      fromIndex: Int,
      toIndex: Int,
      op: IntBinaryOperator
  ): Unit = {
    if (toIndex - fromIndex > 1) {
      var sum = a(fromIndex)
      var i = fromIndex + 1
      while (i < toIndex) {
        sum = op.applyAsInt(sum, a(i))
        a(i) = sum
        i += 1
      }
    }
  }

  final private[util] def parallelSetAllImpl(
      a: Array[scala.Int],
      generator: IntUnaryOperator
  ): Unit = {
    if (isMultithreadingEnabled) {
      val n = a.length
      if (useCommonPool(n, MinParallelSetAllSize)) {
        val p = n / (ForkJoinPool.getCommonPoolParallelism() << 3)
        val threshold = if (p <= MinSetAllPartition) MinSetAllPartition else p
        new IntSetAllTask(null, a, generator, 0, n, threshold).invoke()
      } else {
        sequentialSetAll(a, generator)
      }
    } else {
      sequentialSetAll(a, generator)
    }
  }

  private def sequentialSetAll(a: Array[scala.Int], generator: IntUnaryOperator): Unit = {
    var i = 0
    while (i < a.length) {
      a(i) = generator.applyAsInt(i)
      i += 1
    }
  }

  final private[util] def parallelPrefixImpl(
      a: Array[scala.Long],
      fromIndex: Int,
      toIndex: Int,
      op: LongBinaryOperator
  ): Unit = {
    if (isMultithreadingEnabled) {
      val n = toIndex - fromIndex
      if (useCommonPool(n, MinParallelPrefixSize)) {
        val p = n / (ForkJoinPool.getCommonPoolParallelism() << 3)
        val threshold = if (p <= MinPrefixPartition) MinPrefixPartition else p
        new LongCumulateTask(
          null, op, a, fromIndex, toIndex, threshold, fromIndex, toIndex
        ).invoke()
      } else {
        sequentialPrefix(a, fromIndex, toIndex, op)
      }
    } else {
      sequentialPrefix(a, fromIndex, toIndex, op)
    }
  }

  private def sequentialPrefix(
      a: Array[scala.Long],
      fromIndex: Int,
      toIndex: Int,
      op: LongBinaryOperator
  ): Unit = {
    if (toIndex - fromIndex > 1) {
      var sum = a(fromIndex)
      var i = fromIndex + 1
      while (i < toIndex) {
        sum = op.applyAsLong(sum, a(i))
        a(i) = sum
        i += 1
      }
    }
  }

  final private[util] def parallelSetAllImpl(
      a: Array[scala.Long],
      generator: IntToLongFunction
  ): Unit = {
    if (isMultithreadingEnabled) {
      val n = a.length
      if (useCommonPool(n, MinParallelSetAllSize)) {
        val p = n / (ForkJoinPool.getCommonPoolParallelism() << 3)
        val threshold = if (p <= MinSetAllPartition) MinSetAllPartition else p
        new LongSetAllTask(null, a, generator, 0, n, threshold).invoke()
      } else {
        sequentialSetAll(a, generator)
      }
    } else {
      sequentialSetAll(a, generator)
    }
  }

  private def sequentialSetAll(a: Array[scala.Long], generator: IntToLongFunction): Unit = {
    var i = 0
    while (i < a.length) {
      a(i) = generator.applyAsLong(i)
      i += 1
    }
  }

  final private[util] def parallelPrefixImpl(
      a: Array[scala.AnyRef],
      fromIndex: Int,
      toIndex: Int,
      op: BinaryOperator[AnyRef]
  ): Unit = {
    if (isMultithreadingEnabled) {
      val n = toIndex - fromIndex
      if (useCommonPool(n, MinParallelPrefixSize)) {
        val p = n / (ForkJoinPool.getCommonPoolParallelism() << 3)
        val threshold = if (p <= MinPrefixPartition) MinPrefixPartition else p
        new AnyRefCumulateTask(
          null, op, a, fromIndex, toIndex, threshold, fromIndex, toIndex
        ).invoke()
      } else {
        sequentialPrefix(a, fromIndex, toIndex, op)
      }
    } else {
      sequentialPrefix(a, fromIndex, toIndex, op)
    }
  }

  private def sequentialPrefix(
      a: Array[scala.AnyRef],
      fromIndex: Int,
      toIndex: Int,
      op: BinaryOperator[AnyRef]
  ): Unit = {
    if (toIndex - fromIndex > 1) {
      var sum = a(fromIndex)
      var i = fromIndex + 1
      while (i < toIndex) {
        sum = op.apply(sum, a(i))
        a(i) = sum
        i += 1
      }
    }
  }

  final private[util] def parallelSetAllImpl(
      a: Array[scala.AnyRef],
      generator: IntFunction[AnyRef]
  ): Unit = {
    if (isMultithreadingEnabled) {
      val n = a.length
      if (useCommonPool(n, MinParallelSetAllSize)) {
        val p = n / (ForkJoinPool.getCommonPoolParallelism() << 3)
        val threshold = if (p <= MinSetAllPartition) MinSetAllPartition else p
        new AnyRefSetAllTask(null, a, generator, 0, n, threshold).invoke()
      } else {
        sequentialSetAll(a, generator)
      }
    } else {
      sequentialSetAll(a, generator)
    }
  }

  private def sequentialSetAll(a: Array[scala.AnyRef], generator: IntFunction[AnyRef]): Unit = {
    var i = 0
    while (i < a.length) {
      a(i) = generator.apply(i)
      i += 1
    }
  }

  final private[util] def parallelSortImpl(
      a: Array[scala.Byte],
      fromIndex: Int,
      toIndex: Int
  ): Unit = {
    if (isMultithreadingEnabled) {
      val n = toIndex - fromIndex
      if (useCommonPool(n, MinParallelSortSize)) {
        val p = n / (ForkJoinPool.getCommonPoolParallelism() << 2)
        val granularity = if (p <= MinSortPartition) MinSortPartition else p
        val buffer = new Array[scala.Byte](a.length)
        new ByteSortTask(
          a, buffer, fromIndex, toIndex, false, granularity
        ).invoke()
      } else {
        sortImpl(a, fromIndex, toIndex)
      }
    } else {
      sortImpl(a, fromIndex, toIndex)
    }
  }

  final private[util] def parallelSortImpl(
      a: Array[scala.Char],
      fromIndex: Int,
      toIndex: Int
  ): Unit = {
    if (isMultithreadingEnabled) {
      val n = toIndex - fromIndex
      if (useCommonPool(n, MinParallelSortSize)) {
        val p = n / (ForkJoinPool.getCommonPoolParallelism() << 2)
        val granularity = if (p <= MinSortPartition) MinSortPartition else p
        val buffer = new Array[scala.Char](a.length)
        new CharSortTask(
          a, buffer, fromIndex, toIndex, false, granularity
        ).invoke()
      } else {
        sortImpl(a, fromIndex, toIndex)
      }
    } else {
      sortImpl(a, fromIndex, toIndex)
    }
  }

  final private[util] def parallelSortImpl(
      a: Array[scala.Double],
      fromIndex: Int,
      toIndex: Int
  ): Unit = {
    if (isMultithreadingEnabled) {
      val n = toIndex - fromIndex
      if (useCommonPool(n, MinParallelSortSize)) {
        val p = n / (ForkJoinPool.getCommonPoolParallelism() << 2)
        val granularity = if (p <= MinSortPartition) MinSortPartition else p
        val buffer = new Array[scala.Double](a.length)
        new DoubleSortTask(
          a, buffer, fromIndex, toIndex, false, granularity
        ).invoke()
      } else {
        sortImpl(a, fromIndex, toIndex)
      }
    } else {
      sortImpl(a, fromIndex, toIndex)
    }
  }

  final private[util] def parallelSortImpl(
      a: Array[scala.Float],
      fromIndex: Int,
      toIndex: Int
  ): Unit = {
    if (isMultithreadingEnabled) {
      val n = toIndex - fromIndex
      if (useCommonPool(n, MinParallelSortSize)) {
        val p = n / (ForkJoinPool.getCommonPoolParallelism() << 2)
        val granularity = if (p <= MinSortPartition) MinSortPartition else p
        val buffer = new Array[scala.Float](a.length)
        new FloatSortTask(
          a, buffer, fromIndex, toIndex, false, granularity
        ).invoke()
      } else {
        sortImpl(a, fromIndex, toIndex)
      }
    } else {
      sortImpl(a, fromIndex, toIndex)
    }
  }

  final private[util] def parallelSortImpl(
      a: Array[scala.Int],
      fromIndex: Int,
      toIndex: Int
  ): Unit = {
    if (isMultithreadingEnabled) {
      val n = toIndex - fromIndex
      if (useCommonPool(n, MinParallelSortSize)) {
        val p = n / (ForkJoinPool.getCommonPoolParallelism() << 2)
        val granularity = if (p <= MinSortPartition) MinSortPartition else p
        val buffer = new Array[scala.Int](a.length)
        new IntSortTask(
          a, buffer, fromIndex, toIndex, false, granularity
        ).invoke()
      } else {
        sortImpl(a, fromIndex, toIndex)
      }
    } else {
      sortImpl(a, fromIndex, toIndex)
    }
  }

  final private[util] def parallelSortImpl(
      a: Array[scala.Long],
      fromIndex: Int,
      toIndex: Int
  ): Unit = {
    if (isMultithreadingEnabled) {
      val n = toIndex - fromIndex
      if (useCommonPool(n, MinParallelSortSize)) {
        val p = n / (ForkJoinPool.getCommonPoolParallelism() << 2)
        val granularity = if (p <= MinSortPartition) MinSortPartition else p
        val buffer = new Array[scala.Long](a.length)
        new LongSortTask(
          a, buffer, fromIndex, toIndex, false, granularity
        ).invoke()
      } else {
        sortImpl(a, fromIndex, toIndex)
      }
    } else {
      sortImpl(a, fromIndex, toIndex)
    }
  }

  final private[util] def parallelSortImpl(
      a: Array[scala.Short],
      fromIndex: Int,
      toIndex: Int
  ): Unit = {
    if (isMultithreadingEnabled) {
      val n = toIndex - fromIndex
      if (useCommonPool(n, MinParallelSortSize)) {
        val p = n / (ForkJoinPool.getCommonPoolParallelism() << 2)
        val granularity = if (p <= MinSortPartition) MinSortPartition else p
        val buffer = new Array[scala.Short](a.length)
        new ShortSortTask(
          a, buffer, fromIndex, toIndex, false, granularity
        ).invoke()
      } else {
        sortImpl(a, fromIndex, toIndex)
      }
    } else {
      sortImpl(a, fromIndex, toIndex)
    }
  }

  final private[util] def parallelSortImpl(
      a: Array[scala.AnyRef],
      fromIndex: Int,
      toIndex: Int,
      cmp: Comparator[AnyRef]
  ): Unit = {
    if (isMultithreadingEnabled) {
      val n = toIndex - fromIndex
      if (useCommonPool(n, MinParallelSortSize)) {
        val p = n / (ForkJoinPool.getCommonPoolParallelism() << 2)
        val granularity = if (p <= MinSortPartition) MinSortPartition else p
        val buffer = new Array[scala.AnyRef](a.length)
        new AnyRefSortTask(
          a, buffer, fromIndex, toIndex, false, granularity, cmp
        ).invoke()
      } else {
        sortImpl(a, fromIndex, toIndex, cmp)
      }
    } else {
      sortImpl(a, fromIndex, toIndex, cmp)
    }
  }
}

private[util] object ArraysParallelMethods {

  /** Ranges up to this size are scanned sequentially. */
  final val MinParallelPrefixSize = 1 << 12

  /** Smallest segment of a parallel scan. */
  final val MinPrefixPartition = 16

  /** Arrays up to this size are filled sequentially. */
  final val MinParallelSetAllSize = 1 << 12

  /** Smallest segment of a parallel fill. */
  final val MinSetAllPartition = 1 << 9

  /** Ranges up to this size are sorted sequentially. */
  final val MinParallelSortSize = 1 << 13

  /** Smallest segment sorted or merged sequentially by a parallel sort. */
  final val MinSortPartition = 1 << 12

  /** Whether `n` elements are worth splitting into tasks. Only call it under
   *  `if (isMultithreadingEnabled)`, so single-threaded builds do not link
   *  the pool.
   */
  @inline
  def useCommonPool(n: Int, minSize: Int): Boolean =
    n > minSize && ForkJoinPool.getCommonPoolParallelism() > 1

  /* Parallel prefix ----------------------------------------------------------
   *
   * The `CumulateTask`s are ported from JSR-166 `ArrayPrefixHelpers.java`,
   * revision 1.13, written by Doug Lea with assistance from members of JCP
   * JSR-166 Expert Group and released to the public domain, as explained at
   * http://creativecommons.org/publicdomain/zero/1.0/
   *
   * Parallel prefix (aka cumulate, scan) task classes are based loosely on
   * Guy Blelloch's original algorithm
   * (http://www.cs.cmu.edu/~scandal/alg/scan.html):
   *  Keep dividing by two to threshold segment size, and then:
   *   Pass 1: Create tree of partial sums for each segment
   *   Pass 2: For each segment, cumulate with offset of left sibling
   *
   * This version improves performance within FJ framework mainly by allowing
   * the second pass of ready left-hand sides to proceed even if some
   * right-hand side first passes are still executing. It also combines first
   * and second pass for leftmost segment, and skips the first pass for
   * rightmost segment (whose result is not needed for second pass). It
   * similarly manages to avoid requiring that users supply an identity basis
   * for accumulations by tracking those segments/subtasks for which the first
   * existing element is used as base.
   *
   * Managing this relies on ORing some bits in the pendingCount for
   * phases/states: CUMULATE, SUMMED, and FINISHED. CUMULATE is the main phase
   * bit. When false, segments compute only their sum. When true, they
   * cumulate array elements. CUMULATE is set at root at beginning of second
   * pass and then propagated down. But it may also be set earlier for
   * subtrees with lo==0 (the left spine of tree). SUMMED is a one bit join
   * count. For leafs, it is set when summed. For internal nodes, it becomes
   * true when one child is summed. When the second child finishes summing, we
   * then moves up tree to trigger the cumulate phase. FINISHED is also a one
   * bit join count. For leafs, it is set when cumulated. For internal nodes,
   * it becomes true when one child is cumulated. When the second child
   * finishes cumulating, it then moves up tree, completing at the root.
   *
   * To better exploit locality and reduce overhead, the compute method loops
   * starting with the current task, moving if possible to one of its subtasks
   * rather than forking.
   */

  final val CUMULATE = 1
  final val SUMMED = 2
  final val FINISHED = 4

  final class DoubleCumulateTask(
      parent: DoubleCumulateTask,
      function: DoubleBinaryOperator,
      array: Array[scala.Double],
      origin: Int,
      fence: Int,
      threshold: Int,
      val lo: Int,
      val hi: Int
  ) extends CountedCompleter[Void](parent) {
    var left: DoubleCumulateTask = _
    var right: DoubleCumulateTask = _
    var in: scala.Double = _
    var out: scala.Double = _

    def compute(): Unit = {
      val fn = function
      val a = array
      if (fn == null || a == null)
        throw new NullPointerException() // hoist checks
      val th = threshold
      val org = origin
      val fnc = fence
      var t: DoubleCumulateTask = this
      var done = false
      while (!done && t.lo >= 0 && t.hi <= a.length) {
        val l = t.lo
        val h = t.hi
        if (h - l > th) {
          var lt = t.left
          var rt = t.right
          var f: DoubleCumulateTask = null
          if (lt == null) { // first pass
            val mid = (l + h) >>> 1
            rt = new DoubleCumulateTask(t, fn, a, org, fnc, th, mid, h)
            t.right = rt
            f = rt
            lt = new DoubleCumulateTask(t, fn, a, org, fnc, th, l, mid)
            t.left = lt
            t = lt
          } else { // possibly refork
            val pin = t.in
            lt.in = pin
            t = null
            if (rt != null) {
              val lout = lt.out
              rt.in = if (l == org) lout else fn.applyAsDouble(pin, lout)
              var spin = true
              while (spin) {
                val c = rt.getPendingCount()
                if ((c & CUMULATE) != 0)
                  spin = false
                else if (rt.compareAndSetPendingCount(c, c | CUMULATE)) {
                  t = rt
                  spin = false
                }
              }
            }
            var spin = true
            while (spin) {
              val c = lt.getPendingCount()
              if ((c & CUMULATE) != 0)
                spin = false
              else if (lt.compareAndSetPendingCount(c, c | CUMULATE)) {
                if (t != null)
                  f = t
                t = lt
                spin = false
              }
            }
            if (t == null)
              done = true
          }
          if (f != null)
            f.fork()
        } else {
          done = true
          // Transition to sum, cumulate, or both
          var state = 0
          var alreadyDone = false
          var spin = true
          while (spin) {
            val b = t.getPendingCount()
            if ((b & FINISHED) != 0) {
              alreadyDone = true
              spin = false
            } else {
              state =
                if ((b & CUMULATE) != 0) FINISHED
                else if (l > org) SUMMED
                else SUMMED | FINISHED
              if (t.compareAndSetPendingCount(b, b | state))
                spin = false
            }
          }

          if (!alreadyDone) {
            var sum: scala.Double = 0.0
            if (state != SUMMED) {
              var i = 0
              if (l == org) { // leftmost; no in
                sum = a(org)
                i = org + 1
              } else {
                sum = t.in
                i = l
              }
              while (i < h) { // cumulate
                sum = fn.applyAsDouble(sum, a(i))
                a(i) = sum
                i += 1
              }
            } else if (h < fnc) { // skip rightmost
              sum = a(l)
              var i = l + 1
              while (i < h) { // sum only
                sum = fn.applyAsDouble(sum, a(i))
                i += 1
              }
            } else {
              sum = t.in
            }
            t.out = sum

            var propagating = true
            while (propagating) { // propagate
              val par = t.getCompleter().asInstanceOf[DoubleCumulateTask]
              if (par == null) {
                if ((state & FINISHED) != 0) // enable join
                  t.quietlyComplete()
                propagating = false
              } else {
                val b = par.getPendingCount()
                if ((b & state & FINISHED) != 0) {
                  t = par // both done
                } else if ((b & state & SUMMED) != 0) { // both summed
                  val plt = par.left
                  val prt = par.right
                  if (plt != null && prt != null) {
                    val lout = plt.out
                    par.out =
                      if (prt.hi == fnc) lout
                      else fn.applyAsDouble(lout, prt.out)
                  }
                  val refork =
                    if ((b & CUMULATE) == 0 && par.lo == org) CUMULATE
                    else 0
                  val nextState = b | state | refork
                  if (nextState == b ||
                      par.compareAndSetPendingCount(b, nextState)) {
                    state = SUMMED // drop finished
                    t = par
                    if (refork != 0)
                      par.fork()
                  }
                } else if (par.compareAndSetPendingCount(b, b | state)) {
                  propagating = false // sib not ready
                }
              }
            }
          }
        }
      }
    }
  }

  final class IntCumulateTask(
      parent: IntCumulateTask,
      function: IntBinaryOperator,
      array: Array[scala.Int],
      origin: Int,
      fence: Int,
      threshold: Int,
      val lo: Int,
      val hi: Int
  ) extends CountedCompleter[Void](parent) {
    var left: IntCumulateTask = _
    var right: IntCumulateTask = _
    var in: scala.Int = _
    var out: scala.Int = _

    def compute(): Unit = {
      val fn = function
      val a = array
      if (fn == null || a == null)
        throw new NullPointerException() // hoist checks
      val th = threshold
      val org = origin
      val fnc = fence
      var t: IntCumulateTask = this
      var done = false
      while (!done && t.lo >= 0 && t.hi <= a.length) {
        val l = t.lo
        val h = t.hi
        if (h - l > th) {
          var lt = t.left
          var rt = t.right
          var f: IntCumulateTask = null
          if (lt == null) { // first pass
            val mid = (l + h) >>> 1
            rt = new IntCumulateTask(t, fn, a, org, fnc, th, mid, h)
            t.right = rt
            f = rt
            lt = new IntCumulateTask(t, fn, a, org, fnc, th, l, mid)
            t.left = lt
            t = lt
          } else { // possibly refork
            val pin = t.in
            lt.in = pin
            t = null
            if (rt != null) {
              val lout = lt.out
              rt.in = if (l == org) lout else fn.applyAsInt(pin, lout)
              var spin = true
              while (spin) {
                val c = rt.getPendingCount()
                if ((c & CUMULATE) != 0)
                  spin = false
                else if (rt.compareAndSetPendingCount(c, c | CUMULATE)) {
                  t = rt
                  spin = false
                }
              }
            }
            var spin = true
            while (spin) {
              val c = lt.getPendingCount()
              if ((c & CUMULATE) != 0)
                spin = false
              else if (lt.compareAndSetPendingCount(c, c | CUMULATE)) {
                if (t != null)
                  f = t
                t = lt
                spin = false
              }
            }
            if (t == null)
              done = true
          }
          if (f != null)
            f.fork()
        } else {
          done = true
          // Transition to sum, cumulate, or both
          var state = 0
          var alreadyDone = false
          var spin = true
          while (spin) {
            val b = t.getPendingCount()
            if ((b & FINISHED) != 0) {
              alreadyDone = true
              spin = false
            } else {
              state =
                if ((b & CUMULATE) != 0) FINISHED
                else if (l > org) SUMMED
                else SUMMED | FINISHED
              if (t.compareAndSetPendingCount(b, b | state))
                spin = false
            }
          }

          if (!alreadyDone) {
            var sum: scala.Int = 0
            if (state != SUMMED) {
              var i = 0
              if (l == org) { // leftmost; no in
                sum = a(org)
                i = org + 1
              } else {
                sum = t.in
                i = l
              }
              while (i < h) { // cumulate
                sum = fn.applyAsInt(sum, a(i))
                a(i) = sum
                i += 1
              }
            } else if (h < fnc) { // skip rightmost
              sum = a(l)
              var i = l + 1
              while (i < h) { // sum only
                sum = fn.applyAsInt(sum, a(i))
                i += 1
              }
            } else {
              sum = t.in
            }
            t.out = sum

            var propagating = true
            while (propagating) { // propagate
              val par = t.getCompleter().asInstanceOf[IntCumulateTask]
              if (par == null) {
                if ((state & FINISHED) != 0) // enable join
                  t.quietlyComplete()
                propagating = false
              } else {
                val b = par.getPendingCount()
                if ((b & state & FINISHED) != 0) {
                  t = par // both done
                } else if ((b & state & SUMMED) != 0) { // both summed
                  val plt = par.left
                  val prt = par.right
                  if (plt != null && prt != null) {
                    val lout = plt.out
                    par.out =
                      if (prt.hi == fnc) lout
                      else fn.applyAsInt(lout, prt.out)
                  }
                  val refork =
                    if ((b & CUMULATE) == 0 && par.lo == org) CUMULATE
                    else 0
                  val nextState = b | state | refork
                  if (nextState == b ||
                      par.compareAndSetPendingCount(b, nextState)) {
                    state = SUMMED // drop finished
                    t = par
                    if (refork != 0)
                      par.fork()
                  }
                } else if (par.compareAndSetPendingCount(b, b | state)) {
                  propagating = false // sib not ready
                }
              }
            }
          }
        }
      }
    }
  }

  final class LongCumulateTask(
      parent: LongCumulateTask,
      function: LongBinaryOperator,
      array: Array[scala.Long],
      origin: Int,
      fence: Int,
      threshold: Int,
      val lo: Int,
      val hi: Int
  ) extends CountedCompleter[Void](parent) {
    var left: LongCumulateTask = _
    var right: LongCumulateTask = _
    var in: scala.Long = _
    var out: scala.Long = _

    def compute(): Unit = {
      val fn = function
      val a = array
      if (fn == null || a == null)
        throw new NullPointerException() // hoist checks
      val th = threshold
      val org = origin
      val fnc = fence
      var t: LongCumulateTask = this
      var done = false
      while (!done && t.lo >= 0 && t.hi <= a.length) {
        val l = t.lo
        val h = t.hi
        if (h - l > th) {
          var lt = t.left
          var rt = t.right
          var f: LongCumulateTask = null
          if (lt == null) { // first pass
            val mid = (l + h) >>> 1
            rt = new LongCumulateTask(t, fn, a, org, fnc, th, mid, h)
            t.right = rt
            f = rt
            lt = new LongCumulateTask(t, fn, a, org, fnc, th, l, mid)
            t.left = lt
            t = lt
          } else { // possibly refork
            val pin = t.in
            lt.in = pin
            t = null
            if (rt != null) {
              val lout = lt.out
              rt.in = if (l == org) lout else fn.applyAsLong(pin, lout)
              var spin = true
              while (spin) {
                val c = rt.getPendingCount()
                if ((c & CUMULATE) != 0)
                  spin = false
                else if (rt.compareAndSetPendingCount(c, c | CUMULATE)) {
                  t = rt
                  spin = false
                }
              }
            }
            var spin = true
            while (spin) {
              val c = lt.getPendingCount()
              if ((c & CUMULATE) != 0)
                spin = false
              else if (lt.compareAndSetPendingCount(c, c | CUMULATE)) {
                if (t != null)
                  f = t
                t = lt
                spin = false
              }
            }
            if (t == null)
              done = true
          }
          if (f != null)
            f.fork()
        } else {
          done = true
          // Transition to sum, cumulate, or both
          var state = 0
          var alreadyDone = false
          var spin = true
          while (spin) {
            val b = t.getPendingCount()
            if ((b & FINISHED) != 0) {
              alreadyDone = true
              spin = false
            } else {
              state =
                if ((b & CUMULATE) != 0) FINISHED
                else if (l > org) SUMMED
                else SUMMED | FINISHED
              if (t.compareAndSetPendingCount(b, b | state))
                spin = false
            }
          }

          if (!alreadyDone) {
            var sum: scala.Long = 0L
            if (state != SUMMED) {
              var i = 0
              if (l == org) { // leftmost; no in
                sum = a(org)
                i = org + 1
              } else {
                sum = t.in
                i = l
              }
              while (i < h) { // cumulate
                sum = fn.applyAsLong(sum, a(i))
                a(i) = sum
                i += 1
              }
            } else if (h < fnc) { // skip rightmost
              sum = a(l)
              var i = l + 1
              while (i < h) { // sum only
                sum = fn.applyAsLong(sum, a(i))
                i += 1
              }
            } else {
              sum = t.in
            }
            t.out = sum

            var propagating = true
            while (propagating) { // propagate
              val par = t.getCompleter().asInstanceOf[LongCumulateTask]
              if (par == null) {
                if ((state & FINISHED) != 0) // enable join
                  t.quietlyComplete()
                propagating = false
              } else {
                val b = par.getPendingCount()
                if ((b & state & FINISHED) != 0) {
                  t = par // both done
                } else if ((b & state & SUMMED) != 0) { // both summed
                  val plt = par.left
                  val prt = par.right
                  if (plt != null && prt != null) {
                    val lout = plt.out
                    par.out =
                      if (prt.hi == fnc) lout
                      else fn.applyAsLong(lout, prt.out)
                  }
                  val refork =
                    if ((b & CUMULATE) == 0 && par.lo == org) CUMULATE
                    else 0
                  val nextState = b | state | refork
                  if (nextState == b ||
                      par.compareAndSetPendingCount(b, nextState)) {
                    state = SUMMED // drop finished
                    t = par
                    if (refork != 0)
                      par.fork()
                  }
                } else if (par.compareAndSetPendingCount(b, b | state)) {
                  propagating = false // sib not ready
                }
              }
            }
          }
        }
      }
    }
  }

  final class AnyRefCumulateTask(
      parent: AnyRefCumulateTask,
      function: BinaryOperator[AnyRef],
      array: Array[scala.AnyRef],
      origin: Int,
      fence: Int,
      threshold: Int,
      val lo: Int,
      val hi: Int
  ) extends CountedCompleter[Void](parent) {
    var left: AnyRefCumulateTask = _
    var right: AnyRefCumulateTask = _
    var in: scala.AnyRef = _
    var out: scala.AnyRef = _

    def compute(): Unit = {
      val fn = function
      val a = array
      if (fn == null || a == null)
        throw new NullPointerException() // hoist checks
      val th = threshold
      val org = origin
      val fnc = fence
      var t: AnyRefCumulateTask = this
      var done = false
      while (!done && t.lo >= 0 && t.hi <= a.length) {
        val l = t.lo
        val h = t.hi
        if (h - l > th) {
          var lt = t.left
          var rt = t.right
          var f: AnyRefCumulateTask = null
          if (lt == null) { // first pass
            val mid = (l + h) >>> 1
            rt = new AnyRefCumulateTask(t, fn, a, org, fnc, th, mid, h)
            t.right = rt
            f = rt
            lt = new AnyRefCumulateTask(t, fn, a, org, fnc, th, l, mid)
            t.left = lt
            t = lt
          } else { // possibly refork
            val pin = t.in
            lt.in = pin
            t = null
            if (rt != null) {
              val lout = lt.out
              rt.in = if (l == org) lout else fn.apply(pin, lout)
              var spin = true
              while (spin) {
                val c = rt.getPendingCount()
                if ((c & CUMULATE) != 0)
                  spin = false
                else if (rt.compareAndSetPendingCount(c, c | CUMULATE)) {
                  t = rt
                  spin = false
                }
              }
            }
            var spin = true
            while (spin) {
              val c = lt.getPendingCount()
              if ((c & CUMULATE) != 0)
                spin = false
              else if (lt.compareAndSetPendingCount(c, c | CUMULATE)) {
                if (t != null)
                  f = t
                t = lt
                spin = false
              }
            }
            if (t == null)
              done = true
          }
          if (f != null)
            f.fork()
        } else {
          done = true
          // Transition to sum, cumulate, or both
          var state = 0
          var alreadyDone = false
          var spin = true
          while (spin) {
            val b = t.getPendingCount()
            if ((b & FINISHED) != 0) {
              alreadyDone = true
              spin = false
            } else {
              state =
                if ((b & CUMULATE) != 0) FINISHED
                else if (l > org) SUMMED
                else SUMMED | FINISHED
              if (t.compareAndSetPendingCount(b, b | state))
                spin = false
            }
          }

          if (!alreadyDone) {
            var sum: scala.AnyRef = null
            if (state != SUMMED) {
              var i = 0
              if (l == org) { // leftmost; no in
                sum = a(org)
                i = org + 1
              } else {
                sum = t.in
                i = l
              }
              while (i < h) { // cumulate
                sum = fn.apply(sum, a(i))
                a(i) = sum
                i += 1
              }
            } else if (h < fnc) { // skip rightmost
              sum = a(l)
              var i = l + 1
              while (i < h) { // sum only
                sum = fn.apply(sum, a(i))
                i += 1
              }
            } else {
              sum = t.in
            }
            t.out = sum

            var propagating = true
            while (propagating) { // propagate
              val par = t.getCompleter().asInstanceOf[AnyRefCumulateTask]
              if (par == null) {
                if ((state & FINISHED) != 0) // enable join
                  t.quietlyComplete()
                propagating = false
              } else {
                val b = par.getPendingCount()
                if ((b & state & FINISHED) != 0) {
                  t = par // both done
                } else if ((b & state & SUMMED) != 0) { // both summed
                  val plt = par.left
                  val prt = par.right
                  if (plt != null && prt != null) {
                    val lout = plt.out
                    par.out =
                      if (prt.hi == fnc) lout
                      else fn.apply(lout, prt.out)
                  }
                  val refork =
                    if ((b & CUMULATE) == 0 && par.lo == org) CUMULATE
                    else 0
                  val nextState = b | state | refork
                  if (nextState == b ||
                      par.compareAndSetPendingCount(b, nextState)) {
                    state = SUMMED // drop finished
                    t = par
                    if (refork != 0)
                      par.fork()
                  }
                } else if (par.compareAndSetPendingCount(b, b | state)) {
                  propagating = false // sib not ready
                }
              }
            }
          }
        }
      }
    }
  }

  /* Parallel setAll ----------------------------------------------------------
   *
   * Splits the range in halves, forking the right half, until it is at most
   * `threshold` long, then fills the remaining left part in place. Each task
   * completes once all the tasks it forked have completed.
   */

  final class DoubleSetAllTask(
      parent: DoubleSetAllTask,
      array: Array[scala.Double],
      generator: IntToDoubleFunction,
      lo: Int,
      hi: Int,
      threshold: Int
  ) extends CountedCompleter[Void](parent) {
    def compute(): Unit = {
      val a = array
      val gen = generator
      var h = hi
      while (h - lo > threshold) {
        val mid = (lo + h) >>> 1
        addToPendingCount(1)
        new DoubleSetAllTask(this, a, gen, mid, h, threshold).fork()
        h = mid
      }
      var i = lo
      while (i < h) {
        a(i) = gen.applyAsDouble(i)
        i += 1
      }
      propagateCompletion()
    }
  }

  final class IntSetAllTask(
      parent: IntSetAllTask,
      array: Array[scala.Int],
      generator: IntUnaryOperator,
      lo: Int,
      hi: Int,
      threshold: Int
  ) extends CountedCompleter[Void](parent) {
    def compute(): Unit = {
      val a = array
      val gen = generator
      var h = hi
      while (h - lo > threshold) {
        val mid = (lo + h) >>> 1
        addToPendingCount(1)
        new IntSetAllTask(this, a, gen, mid, h, threshold).fork()
        h = mid
      }
      var i = lo
      while (i < h) {
        a(i) = gen.applyAsInt(i)
        i += 1
      }
      propagateCompletion()
    }
  }

  final class LongSetAllTask(
      parent: LongSetAllTask,
      array: Array[scala.Long],
      generator: IntToLongFunction,
      lo: Int,
      hi: Int,
      threshold: Int
  ) extends CountedCompleter[Void](parent) {
    def compute(): Unit = {
      val a = array
      val gen = generator
      var h = hi
      while (h - lo > threshold) {
        val mid = (lo + h) >>> 1
        addToPendingCount(1)
        new LongSetAllTask(this, a, gen, mid, h, threshold).fork()
        h = mid
      }
      var i = lo
      while (i < h) {
        a(i) = gen.applyAsLong(i)
        i += 1
      }
      propagateCompletion()
    }
  }

  final class AnyRefSetAllTask(
      parent: AnyRefSetAllTask,
      array: Array[scala.AnyRef],
      generator: IntFunction[AnyRef],
      lo: Int,
      hi: Int,
      threshold: Int
  ) extends CountedCompleter[Void](parent) {
    def compute(): Unit = {
      val a = array
      val gen = generator
      var h = hi
      while (h - lo > threshold) {
        val mid = (lo + h) >>> 1
        addToPendingCount(1)
        new AnyRefSetAllTask(this, a, gen, mid, h, threshold).fork()
        h = mid
      }
      var i = lo
      while (i < h) {
        a(i) = gen.apply(i)
        i += 1
      }
      propagateCompletion()
    }
  }

  /* Parallel sort ------------------------------------------------------------
   *
   * A stable merge sort over the array and a buffer of the same length. A
   * `SortTask` sorts its range, leaving the result in the buffer when
   * `toBuffer` is set and in the array otherwise. Ranges up to the granularity are sorted
   * with the sequential sort. Longer ones are split in two halves that are
   * sorted in parallel into the other storage, then merged from there into
   * the requested one, so no level copies its result back.
   *
   * A `MergeTask` merges two sorted runs of `src` into `dst`. When the runs
   * are long, it splits the longer run at its middle element and the other
   * run at the matching position found by binary search, then merges the two
   * pairs of halves in parallel. Equal elements of the left run are kept
   * before those of the right run: when the left run is split, the right run
   * is split before its first element not less than the pivot, and when the
   * right run is split, the left run is split after its last element not
   * greater than the pivot.
   */

  final class ByteSortTask(
      array: Array[scala.Byte],
      buffer: Array[scala.Byte],
      lo: Int,
      hi: Int,
      toBuffer: Boolean,
      granularity: Int
  ) extends RecursiveAction {
    protected def compute(): Unit = {
      val a = array
      val w = buffer
      if (hi - lo <= granularity) {
        Arrays.stableSplitMerge(a, w, lo, hi)
        if (toBuffer)
          System.arraycopy(a, lo, w, lo, hi - lo)
      } else {
        val mid = (lo + hi) >>> 1
        val g = granularity
        ForkJoinTask.invokeAll(
          new ByteSortTask(a, w, lo, mid, !toBuffer, g),
          new ByteSortTask(a, w, mid, hi, !toBuffer, g)
        )
        if (toBuffer)
          new ByteMergeTask(a, w, lo, mid, mid, hi, lo, g).invoke()
        else
          new ByteMergeTask(w, a, lo, mid, mid, hi, lo, g).invoke()
      }
    }
  }

  final class ByteMergeTask(
      src: Array[scala.Byte],
      dst: Array[scala.Byte],
      leftLo: Int,
      leftHi: Int,
      rightLo: Int,
      rightHi: Int,
      dstLo: Int,
      granularity: Int
  ) extends RecursiveAction {
    protected def compute(): Unit = {
      val leftLength = leftHi - leftLo
      val rightLength = rightHi - rightLo
      if (leftLength + rightLength <= granularity) {
        mergeRuns(src, dst, leftLo, leftHi, rightLo, rightHi, dstLo)
      } else {
        var leftMid = 0
        var rightMid = 0
        if (leftLength >= rightLength) {
          leftMid = (leftLo + leftHi) >>> 1
          rightMid = firstNotLess(src, rightLo, rightHi, src(leftMid))
        } else {
          rightMid = (rightLo + rightHi) >>> 1
          leftMid = firstGreater(src, leftLo, leftHi, src(rightMid))
        }
        val dstMid = dstLo + (leftMid - leftLo) + (rightMid - rightLo)
        val g = granularity
        ForkJoinTask.invokeAll(
          new ByteMergeTask(
            src, dst, leftLo, leftMid, rightLo, rightMid, dstLo, g
          ),
          new ByteMergeTask(
            src, dst, leftMid, leftHi, rightMid, rightHi, dstMid, g
          )
        )
      }
    }
  }

  /** Index of the first element of `a(lo until hi)` not less than `key`. */
  private def firstNotLess(
      a: Array[scala.Byte],
      lo: Int,
      hi: Int,
      key: scala.Byte
  ): Int = {
    var l = lo
    var h = hi
    while (l < h) {
      val m = (l + h) >>> 1
      if (a(m) < key) l = m + 1
      else h = m
    }
    l
  }

  /** Index of the first element of `a(lo until hi)` greater than `key`. */
  private def firstGreater(
      a: Array[scala.Byte],
      lo: Int,
      hi: Int,
      key: scala.Byte
  ): Int = {
    var l = lo
    var h = hi
    while (l < h) {
      val m = (l + h) >>> 1
      if (key < a(m)) h = m
      else l = m + 1
    }
    l
  }

  private def mergeRuns(
      src: Array[scala.Byte],
      dst: Array[scala.Byte],
      leftLo: Int,
      leftHi: Int,
      rightLo: Int,
      rightHi: Int,
      dstLo: Int
  ): Unit = {
    var l = leftLo
    var r = rightLo
    var d = dstLo
    while (l < leftHi && r < rightHi) {
      val x = src(l)
      val y = src(r)
      if (x <= y) {
        dst(d) = x
        l += 1
      } else {
        dst(d) = y
        r += 1
      }
      d += 1
    }
    if (l < leftHi)
      System.arraycopy(src, l, dst, d, leftHi - l)
    else if (r < rightHi)
      System.arraycopy(src, r, dst, d, rightHi - r)
  }

  final class CharSortTask(
      array: Array[scala.Char],
      buffer: Array[scala.Char],
      lo: Int,
      hi: Int,
      toBuffer: Boolean,
      granularity: Int
  ) extends RecursiveAction {
    protected def compute(): Unit = {
      val a = array
      val w = buffer
      if (hi - lo <= granularity) {
        Arrays.stableSplitMerge(a, w, lo, hi)
        if (toBuffer)
          System.arraycopy(a, lo, w, lo, hi - lo)
      } else {
        val mid = (lo + hi) >>> 1
        val g = granularity
        ForkJoinTask.invokeAll(
          new CharSortTask(a, w, lo, mid, !toBuffer, g),
          new CharSortTask(a, w, mid, hi, !toBuffer, g)
        )
        if (toBuffer)
          new CharMergeTask(a, w, lo, mid, mid, hi, lo, g).invoke()
        else
          new CharMergeTask(w, a, lo, mid, mid, hi, lo, g).invoke()
      }
    }
  }

  final class CharMergeTask(
      src: Array[scala.Char],
      dst: Array[scala.Char],
      leftLo: Int,
      leftHi: Int,
      rightLo: Int,
      rightHi: Int,
      dstLo: Int,
      granularity: Int
  ) extends RecursiveAction {
    protected def compute(): Unit = {
      val leftLength = leftHi - leftLo
      val rightLength = rightHi - rightLo
      if (leftLength + rightLength <= granularity) {
        mergeRuns(src, dst, leftLo, leftHi, rightLo, rightHi, dstLo)
      } else {
        var leftMid = 0
        var rightMid = 0
        if (leftLength >= rightLength) {
          leftMid = (leftLo + leftHi) >>> 1
          rightMid = firstNotLess(src, rightLo, rightHi, src(leftMid))
        } else {
          rightMid = (rightLo + rightHi) >>> 1
          leftMid = firstGreater(src, leftLo, leftHi, src(rightMid))
        }
        val dstMid = dstLo + (leftMid - leftLo) + (rightMid - rightLo)
        val g = granularity
        ForkJoinTask.invokeAll(
          new CharMergeTask(
            src, dst, leftLo, leftMid, rightLo, rightMid, dstLo, g
          ),
          new CharMergeTask(
            src, dst, leftMid, leftHi, rightMid, rightHi, dstMid, g
          )
        )
      }
    }
  }

  /** Index of the first element of `a(lo until hi)` not less than `key`. */
  private def firstNotLess(
      a: Array[scala.Char],
      lo: Int,
      hi: Int,
      key: scala.Char
  ): Int = {
    var l = lo
    var h = hi
    while (l < h) {
      val m = (l + h) >>> 1
      if (a(m) < key) l = m + 1
      else h = m
    }
    l
  }

  /** Index of the first element of `a(lo until hi)` greater than `key`. */
  private def firstGreater(
      a: Array[scala.Char],
      lo: Int,
      hi: Int,
      key: scala.Char
  ): Int = {
    var l = lo
    var h = hi
    while (l < h) {
      val m = (l + h) >>> 1
      if (key < a(m)) h = m
      else l = m + 1
    }
    l
  }

  private def mergeRuns(
      src: Array[scala.Char],
      dst: Array[scala.Char],
      leftLo: Int,
      leftHi: Int,
      rightLo: Int,
      rightHi: Int,
      dstLo: Int
  ): Unit = {
    var l = leftLo
    var r = rightLo
    var d = dstLo
    while (l < leftHi && r < rightHi) {
      val x = src(l)
      val y = src(r)
      if (x <= y) {
        dst(d) = x
        l += 1
      } else {
        dst(d) = y
        r += 1
      }
      d += 1
    }
    if (l < leftHi)
      System.arraycopy(src, l, dst, d, leftHi - l)
    else if (r < rightHi)
      System.arraycopy(src, r, dst, d, rightHi - r)
  }

  final class DoubleSortTask(
      array: Array[scala.Double],
      buffer: Array[scala.Double],
      lo: Int,
      hi: Int,
      toBuffer: Boolean,
      granularity: Int
  ) extends RecursiveAction {
    protected def compute(): Unit = {
      val a = array
      val w = buffer
      if (hi - lo <= granularity) {
        Arrays.stableSplitMerge(a, w, lo, hi)
        if (toBuffer)
          System.arraycopy(a, lo, w, lo, hi - lo)
      } else {
        val mid = (lo + hi) >>> 1
        val g = granularity
        ForkJoinTask.invokeAll(
          new DoubleSortTask(a, w, lo, mid, !toBuffer, g),
          new DoubleSortTask(a, w, mid, hi, !toBuffer, g)
        )
        if (toBuffer)
          new DoubleMergeTask(a, w, lo, mid, mid, hi, lo, g).invoke()
        else
          new DoubleMergeTask(w, a, lo, mid, mid, hi, lo, g).invoke()
      }
    }
  }

  final class DoubleMergeTask(
      src: Array[scala.Double],
      dst: Array[scala.Double],
      leftLo: Int,
      leftHi: Int,
      rightLo: Int,
      rightHi: Int,
      dstLo: Int,
      granularity: Int
  ) extends RecursiveAction {
    protected def compute(): Unit = {
      val leftLength = leftHi - leftLo
      val rightLength = rightHi - rightLo
      if (leftLength + rightLength <= granularity) {
        mergeRuns(src, dst, leftLo, leftHi, rightLo, rightHi, dstLo)
      } else {
        var leftMid = 0
        var rightMid = 0
        if (leftLength >= rightLength) {
          leftMid = (leftLo + leftHi) >>> 1
          rightMid = firstNotLess(src, rightLo, rightHi, src(leftMid))
        } else {
          rightMid = (rightLo + rightHi) >>> 1
          leftMid = firstGreater(src, leftLo, leftHi, src(rightMid))
        }
        val dstMid = dstLo + (leftMid - leftLo) + (rightMid - rightLo)
        val g = granularity
        ForkJoinTask.invokeAll(
          new DoubleMergeTask(
            src, dst, leftLo, leftMid, rightLo, rightMid, dstLo, g
          ),
          new DoubleMergeTask(
            src, dst, leftMid, leftHi, rightMid, rightHi, dstMid, g
          )
        )
      }
    }
  }

  /** Index of the first element of `a(lo until hi)` not less than `key`. */
  private def firstNotLess(
      a: Array[scala.Double],
      lo: Int,
      hi: Int,
      key: scala.Double
  ): Int = {
    var l = lo
    var h = hi
    while (l < h) {
      val m = (l + h) >>> 1
      if (jl.Double.compare(a(m), key) < 0) l = m + 1
      else h = m
    }
    l
  }

  /** Index of the first element of `a(lo until hi)` greater than `key`. */
  private def firstGreater(
      a: Array[scala.Double],
      lo: Int,
      hi: Int,
      key: scala.Double
  ): Int = {
    var l = lo
    var h = hi
    while (l < h) {
      val m = (l + h) >>> 1
      if (jl.Double.compare(key, a(m)) < 0) h = m
      else l = m + 1
    }
    l
  }

  private def mergeRuns(
      src: Array[scala.Double],
      dst: Array[scala.Double],
      leftLo: Int,
      leftHi: Int,
      rightLo: Int,
      rightHi: Int,
      dstLo: Int
  ): Unit = {
    var l = leftLo
    var r = rightLo
    var d = dstLo
    while (l < leftHi && r < rightHi) {
      val x = src(l)
      val y = src(r)
      if (jl.Double.compare(x, y) <= 0) {
        dst(d) = x
        l += 1
      } else {
        dst(d) = y
        r += 1
      }
      d += 1
    }
    if (l < leftHi)
      System.arraycopy(src, l, dst, d, leftHi - l)
    else if (r < rightHi)
      System.arraycopy(src, r, dst, d, rightHi - r)
  }

  final class FloatSortTask(
      array: Array[scala.Float],
      buffer: Array[scala.Float],
      lo: Int,
      hi: Int,
      toBuffer: Boolean,
      granularity: Int
  ) extends RecursiveAction {
    protected def compute(): Unit = {
      val a = array
      val w = buffer
      if (hi - lo <= granularity) {
        Arrays.stableSplitMerge(a, w, lo, hi)
        if (toBuffer)
          System.arraycopy(a, lo, w, lo, hi - lo)
      } else {
        val mid = (lo + hi) >>> 1
        val g = granularity
        ForkJoinTask.invokeAll(
          new FloatSortTask(a, w, lo, mid, !toBuffer, g),
          new FloatSortTask(a, w, mid, hi, !toBuffer, g)
        )
        if (toBuffer)
          new FloatMergeTask(a, w, lo, mid, mid, hi, lo, g).invoke()
        else
          new FloatMergeTask(w, a, lo, mid, mid, hi, lo, g).invoke()
      }
    }
  }

  final class FloatMergeTask(
      src: Array[scala.Float],
      dst: Array[scala.Float],
      leftLo: Int,
      leftHi: Int,
      rightLo: Int,
      rightHi: Int,
      dstLo: Int,
      granularity: Int
  ) extends RecursiveAction {
    protected def compute(): Unit = {
      val leftLength = leftHi - leftLo
      val rightLength = rightHi - rightLo
      if (leftLength + rightLength <= granularity) {
        mergeRuns(src, dst, leftLo, leftHi, rightLo, rightHi, dstLo)
      } else {
        var leftMid = 0
        var rightMid = 0
        if (leftLength >= rightLength) {
          leftMid = (leftLo + leftHi) >>> 1
          rightMid = firstNotLess(src, rightLo, rightHi, src(leftMid))
        } else {
          rightMid = (rightLo + rightHi) >>> 1
          leftMid = firstGreater(src, leftLo, leftHi, src(rightMid))
        }
        val dstMid = dstLo + (leftMid - leftLo) + (rightMid - rightLo)
        val g = granularity
        ForkJoinTask.invokeAll(
          new FloatMergeTask(
            src, dst, leftLo, leftMid, rightLo, rightMid, dstLo, g
          ),
          new FloatMergeTask(
            src, dst, leftMid, leftHi, rightMid, rightHi, dstMid, g
          )
        )
      }
    }
  }

  /** Index of the first element of `a(lo until hi)` not less than `key`. */
  private def firstNotLess(
      a: Array[scala.Float],
      lo: Int,
      hi: Int,
      key: scala.Float
  ): Int = {
    var l = lo
    var h = hi
    while (l < h) {
      val m = (l + h) >>> 1
      if (jl.Float.compare(a(m), key) < 0) l = m + 1
      else h = m
    }
    l
  }

  /** Index of the first element of `a(lo until hi)` greater than `key`. */
  private def firstGreater(
      a: Array[scala.Float],
      lo: Int,
      hi: Int,
      key: scala.Float
  ): Int = {
    var l = lo
    var h = hi
    while (l < h) {
      val m = (l + h) >>> 1
      if (jl.Float.compare(key, a(m)) < 0) h = m
      else l = m + 1
    }
    l
  }

  private def mergeRuns(
      src: Array[scala.Float],
      dst: Array[scala.Float],
      leftLo: Int,
      leftHi: Int,
      rightLo: Int,
      rightHi: Int,
      dstLo: Int
  ): Unit = {
    var l = leftLo
    var r = rightLo
    var d = dstLo
    while (l < leftHi && r < rightHi) {
      val x = src(l)
      val y = src(r)
      if (jl.Float.compare(x, y) <= 0) {
        dst(d) = x
        l += 1
      } else {
        dst(d) = y
        r += 1
      }
      d += 1
    }
    if (l < leftHi)
      System.arraycopy(src, l, dst, d, leftHi - l)
    else if (r < rightHi)
      System.arraycopy(src, r, dst, d, rightHi - r)
  }

  final class IntSortTask(
      array: Array[scala.Int],
      buffer: Array[scala.Int],
      lo: Int,
      hi: Int,
      toBuffer: Boolean,
      granularity: Int
  ) extends RecursiveAction {
    protected def compute(): Unit = {
      val a = array
      val w = buffer
      if (hi - lo <= granularity) {
        Arrays.stableSplitMerge(a, w, lo, hi)
        if (toBuffer)
          System.arraycopy(a, lo, w, lo, hi - lo)
      } else {
        val mid = (lo + hi) >>> 1
        val g = granularity
        ForkJoinTask.invokeAll(
          new IntSortTask(a, w, lo, mid, !toBuffer, g),
          new IntSortTask(a, w, mid, hi, !toBuffer, g)
        )
        if (toBuffer)
          new IntMergeTask(a, w, lo, mid, mid, hi, lo, g).invoke()
        else
          new IntMergeTask(w, a, lo, mid, mid, hi, lo, g).invoke()
      }
    }
  }

  final class IntMergeTask(
      src: Array[scala.Int],
      dst: Array[scala.Int],
      leftLo: Int,
      leftHi: Int,
      rightLo: Int,
      rightHi: Int,
      dstLo: Int,
      granularity: Int
  ) extends RecursiveAction {
    protected def compute(): Unit = {
      val leftLength = leftHi - leftLo
      val rightLength = rightHi - rightLo
      if (leftLength + rightLength <= granularity) {
        mergeRuns(src, dst, leftLo, leftHi, rightLo, rightHi, dstLo)
      } else {
        var leftMid = 0
        var rightMid = 0
        if (leftLength >= rightLength) {
          leftMid = (leftLo + leftHi) >>> 1
          rightMid = firstNotLess(src, rightLo, rightHi, src(leftMid))
        } else {
          rightMid = (rightLo + rightHi) >>> 1
          leftMid = firstGreater(src, leftLo, leftHi, src(rightMid))
        }
        val dstMid = dstLo + (leftMid - leftLo) + (rightMid - rightLo)
        val g = granularity
        ForkJoinTask.invokeAll(
          new IntMergeTask(
            src, dst, leftLo, leftMid, rightLo, rightMid, dstLo, g
          ),
          new IntMergeTask(
            src, dst, leftMid, leftHi, rightMid, rightHi, dstMid, g
          )
        )
      }
    }
  }

  /** Index of the first element of `a(lo until hi)` not less than `key`. */
  private def firstNotLess(
      a: Array[scala.Int],
      lo: Int,
      hi: Int,
      key: scala.Int
  ): Int = {
    var l = lo
    var h = hi
    while (l < h) {
      val m = (l + h) >>> 1
      if (a(m) < key) l = m + 1
      else h = m
    }
    l
  }

  /** Index of the first element of `a(lo until hi)` greater than `key`. */
  private def firstGreater(
      a: Array[scala.Int],
      lo: Int,
      hi: Int,
      key: scala.Int
  ): Int = {
    var l = lo
    var h = hi
    while (l < h) {
      val m = (l + h) >>> 1
      if (key < a(m)) h = m
      else l = m + 1
    }
    l
  }

  private def mergeRuns(
      src: Array[scala.Int],
      dst: Array[scala.Int],
      leftLo: Int,
      leftHi: Int,
      rightLo: Int,
      rightHi: Int,
      dstLo: Int
  ): Unit = {
    var l = leftLo
    var r = rightLo
    var d = dstLo
    while (l < leftHi && r < rightHi) {
      val x = src(l)
      val y = src(r)
      if (x <= y) {
        dst(d) = x
        l += 1
      } else {
        dst(d) = y
        r += 1
      }
      d += 1
    }
    if (l < leftHi)
      System.arraycopy(src, l, dst, d, leftHi - l)
    else if (r < rightHi)
      System.arraycopy(src, r, dst, d, rightHi - r)
  }

  final class LongSortTask(
      array: Array[scala.Long],
      buffer: Array[scala.Long],
      lo: Int,
      hi: Int,
      toBuffer: Boolean,
      granularity: Int
  ) extends RecursiveAction {
    protected def compute(): Unit = {
      val a = array
      val w = buffer
      if (hi - lo <= granularity) {
        Arrays.stableSplitMerge(a, w, lo, hi)
        if (toBuffer)
          System.arraycopy(a, lo, w, lo, hi - lo)
      } else {
        val mid = (lo + hi) >>> 1
        val g = granularity
        ForkJoinTask.invokeAll(
          new LongSortTask(a, w, lo, mid, !toBuffer, g),
          new LongSortTask(a, w, mid, hi, !toBuffer, g)
        )
        if (toBuffer)
          new LongMergeTask(a, w, lo, mid, mid, hi, lo, g).invoke()
        else
          new LongMergeTask(w, a, lo, mid, mid, hi, lo, g).invoke()
      }
    }
  }

  final class LongMergeTask(
      src: Array[scala.Long],
      dst: Array[scala.Long],
      leftLo: Int,
      leftHi: Int,
      rightLo: Int,
      rightHi: Int,
      dstLo: Int,
      granularity: Int
  ) extends RecursiveAction {
    protected def compute(): Unit = {
      val leftLength = leftHi - leftLo
      val rightLength = rightHi - rightLo
      if (leftLength + rightLength <= granularity) {
        mergeRuns(src, dst, leftLo, leftHi, rightLo, rightHi, dstLo)
      } else {
        var leftMid = 0
        var rightMid = 0
        if (leftLength >= rightLength) {
          leftMid = (leftLo + leftHi) >>> 1
          rightMid = firstNotLess(src, rightLo, rightHi, src(leftMid))
        } else {
          rightMid = (rightLo + rightHi) >>> 1
          leftMid = firstGreater(src, leftLo, leftHi, src(rightMid))
        }
        val dstMid = dstLo + (leftMid - leftLo) + (rightMid - rightLo)
        val g = granularity
        ForkJoinTask.invokeAll(
          new LongMergeTask(
            src, dst, leftLo, leftMid, rightLo, rightMid, dstLo, g
          ),
          new LongMergeTask(
            src, dst, leftMid, leftHi, rightMid, rightHi, dstMid, g
          )
        )
      }
    }
  }

  /** Index of the first element of `a(lo until hi)` not less than `key`. */
  private def firstNotLess(
      a: Array[scala.Long],
      lo: Int,
      hi: Int,
      key: scala.Long
  ): Int = {
    var l = lo
    var h = hi
    while (l < h) {
      val m = (l + h) >>> 1
      if (a(m) < key) l = m + 1
      else h = m
    }
    l
  }

  /** Index of the first element of `a(lo until hi)` greater than `key`. */
  private def firstGreater(
      a: Array[scala.Long],
      lo: Int,
      hi: Int,
      key: scala.Long
  ): Int = {
    var l = lo
    var h = hi
    while (l < h) {
      val m = (l + h) >>> 1
      if (key < a(m)) h = m
      else l = m + 1
    }
    l
  }

  private def mergeRuns(
      src: Array[scala.Long],
      dst: Array[scala.Long],
      leftLo: Int,
      leftHi: Int,
      rightLo: Int,
      rightHi: Int,
      dstLo: Int
  ): Unit = {
    var l = leftLo
    var r = rightLo
    var d = dstLo
    while (l < leftHi && r < rightHi) {
      val x = src(l)
      val y = src(r)
      if (x <= y) {
        dst(d) = x
        l += 1
      } else {
        dst(d) = y
        r += 1
      }
      d += 1
    }
    if (l < leftHi)
      System.arraycopy(src, l, dst, d, leftHi - l)
    else if (r < rightHi)
      System.arraycopy(src, r, dst, d, rightHi - r)
  }

  final class ShortSortTask(
      array: Array[scala.Short],
      buffer: Array[scala.Short],
      lo: Int,
      hi: Int,
      toBuffer: Boolean,
      granularity: Int
  ) extends RecursiveAction {
    protected def compute(): Unit = {
      val a = array
      val w = buffer
      if (hi - lo <= granularity) {
        Arrays.stableSplitMerge(a, w, lo, hi)
        if (toBuffer)
          System.arraycopy(a, lo, w, lo, hi - lo)
      } else {
        val mid = (lo + hi) >>> 1
        val g = granularity
        ForkJoinTask.invokeAll(
          new ShortSortTask(a, w, lo, mid, !toBuffer, g),
          new ShortSortTask(a, w, mid, hi, !toBuffer, g)
        )
        if (toBuffer)
          new ShortMergeTask(a, w, lo, mid, mid, hi, lo, g).invoke()
        else
          new ShortMergeTask(w, a, lo, mid, mid, hi, lo, g).invoke()
      }
    }
  }

  final class ShortMergeTask(
      src: Array[scala.Short],
      dst: Array[scala.Short],
      leftLo: Int,
      leftHi: Int,
      rightLo: Int,
      rightHi: Int,
      dstLo: Int,
      granularity: Int
  ) extends RecursiveAction {
    protected def compute(): Unit = {
      val leftLength = leftHi - leftLo
      val rightLength = rightHi - rightLo
      if (leftLength + rightLength <= granularity) {
        mergeRuns(src, dst, leftLo, leftHi, rightLo, rightHi, dstLo)
      } else {
        var leftMid = 0
        var rightMid = 0
        if (leftLength >= rightLength) {
          leftMid = (leftLo + leftHi) >>> 1
          rightMid = firstNotLess(src, rightLo, rightHi, src(leftMid))
        } else {
          rightMid = (rightLo + rightHi) >>> 1
          leftMid = firstGreater(src, leftLo, leftHi, src(rightMid))
        }
        val dstMid = dstLo + (leftMid - leftLo) + (rightMid - rightLo)
        val g = granularity
        ForkJoinTask.invokeAll(
          new ShortMergeTask(
            src, dst, leftLo, leftMid, rightLo, rightMid, dstLo, g
          ),
          new ShortMergeTask(
            src, dst, leftMid, leftHi, rightMid, rightHi, dstMid, g
          )
        )
      }
    }
  }

  /** Index of the first element of `a(lo until hi)` not less than `key`. */
  private def firstNotLess(
      a: Array[scala.Short],
      lo: Int,
      hi: Int,
      key: scala.Short
  ): Int = {
    var l = lo
    var h = hi
    while (l < h) {
      val m = (l + h) >>> 1
      if (a(m) < key) l = m + 1
      else h = m
    }
    l
  }

  /** Index of the first element of `a(lo until hi)` greater than `key`. */
  private def firstGreater(
      a: Array[scala.Short],
      lo: Int,
      hi: Int,
      key: scala.Short
  ): Int = {
    var l = lo
    var h = hi
    while (l < h) {
      val m = (l + h) >>> 1
      if (key < a(m)) h = m
      else l = m + 1
    }
    l
  }

  private def mergeRuns(
      src: Array[scala.Short],
      dst: Array[scala.Short],
      leftLo: Int,
      leftHi: Int,
      rightLo: Int,
      rightHi: Int,
      dstLo: Int
  ): Unit = {
    var l = leftLo
    var r = rightLo
    var d = dstLo
    while (l < leftHi && r < rightHi) {
      val x = src(l)
      val y = src(r)
      if (x <= y) {
        dst(d) = x
        l += 1
      } else {
        dst(d) = y
        r += 1
      }
      d += 1
    }
    if (l < leftHi)
      System.arraycopy(src, l, dst, d, leftHi - l)
    else if (r < rightHi)
      System.arraycopy(src, r, dst, d, rightHi - r)
  }

  final class AnyRefSortTask(
      array: Array[scala.AnyRef],
      buffer: Array[scala.AnyRef],
      lo: Int,
      hi: Int,
      toBuffer: Boolean,
      granularity: Int,
      cmp: Comparator[AnyRef]
  ) extends RecursiveAction {
    protected def compute(): Unit = {
      val a = array
      val w = buffer
      if (hi - lo <= granularity) {
        Arrays.stableSplitMerge(a, w, lo, hi, cmp)
        if (toBuffer)
          System.arraycopy(a, lo, w, lo, hi - lo)
      } else {
        val mid = (lo + hi) >>> 1
        val g = granularity
        ForkJoinTask.invokeAll(
          new AnyRefSortTask(a, w, lo, mid, !toBuffer, g, cmp),
          new AnyRefSortTask(a, w, mid, hi, !toBuffer, g, cmp)
        )
        if (toBuffer)
          new AnyRefMergeTask(a, w, lo, mid, mid, hi, lo, g, cmp).invoke()
        else
          new AnyRefMergeTask(w, a, lo, mid, mid, hi, lo, g, cmp).invoke()
      }
    }
  }

  final class AnyRefMergeTask(
      src: Array[scala.AnyRef],
      dst: Array[scala.AnyRef],
      leftLo: Int,
      leftHi: Int,
      rightLo: Int,
      rightHi: Int,
      dstLo: Int,
      granularity: Int,
      cmp: Comparator[AnyRef]
  ) extends RecursiveAction {
    protected def compute(): Unit = {
      val leftLength = leftHi - leftLo
      val rightLength = rightHi - rightLo
      if (leftLength + rightLength <= granularity) {
        mergeRuns(src, dst, leftLo, leftHi, rightLo, rightHi, dstLo, cmp)
      } else {
        var leftMid = 0
        var rightMid = 0
        if (leftLength >= rightLength) {
          leftMid = (leftLo + leftHi) >>> 1
          rightMid = firstNotLess(src, rightLo, rightHi, src(leftMid), cmp)
        } else {
          rightMid = (rightLo + rightHi) >>> 1
          leftMid = firstGreater(src, leftLo, leftHi, src(rightMid), cmp)
        }
        val dstMid = dstLo + (leftMid - leftLo) + (rightMid - rightLo)
        val g = granularity
        ForkJoinTask.invokeAll(
          new AnyRefMergeTask(
            src, dst, leftLo, leftMid, rightLo, rightMid, dstLo, g, cmp
          ),
          new AnyRefMergeTask(
            src, dst, leftMid, leftHi, rightMid, rightHi, dstMid, g, cmp
          )
        )
      }
    }
  }

  /** Index of the first element of `a(lo until hi)` not less than `key`. */
  private def firstNotLess(
      a: Array[scala.AnyRef],
      lo: Int,
      hi: Int,
      key: scala.AnyRef,
      cmp: Comparator[AnyRef]
  ): Int = {
    var l = lo
    var h = hi
    while (l < h) {
      val m = (l + h) >>> 1
      if (cmp.compare(a(m), key) < 0) l = m + 1
      else h = m
    }
    l
  }

  /** Index of the first element of `a(lo until hi)` greater than `key`. */
  private def firstGreater(
      a: Array[scala.AnyRef],
      lo: Int,
      hi: Int,
      key: scala.AnyRef,
      cmp: Comparator[AnyRef]
  ): Int = {
    var l = lo
    var h = hi
    while (l < h) {
      val m = (l + h) >>> 1
      if (cmp.compare(key, a(m)) < 0) h = m
      else l = m + 1
    }
    l
  }

  private def mergeRuns(
      src: Array[scala.AnyRef],
      dst: Array[scala.AnyRef],
      leftLo: Int,
      leftHi: Int,
      rightLo: Int,
      rightHi: Int,
      dstLo: Int,
      cmp: Comparator[AnyRef]
  ): Unit = {
    var l = leftLo
    var r = rightLo
    var d = dstLo
    while (l < leftHi && r < rightHi) {
      val x = src(l)
      val y = src(r)
      if (cmp.compare(x, y) <= 0) {
        dst(d) = x
        l += 1
      } else {
        dst(d) = y
        r += 1
      }
      d += 1
    }
    if (l < leftHi)
      System.arraycopy(src, l, dst, d, leftHi - l)
    else if (r < rightHi)
      System.arraycopy(src, r, dst, d, rightHi - r)
  }
}
