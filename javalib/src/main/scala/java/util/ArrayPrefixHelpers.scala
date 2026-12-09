/*
 * Written by Doug Lea with assistance from members of JCP JSR-166
 * Expert Group and released to the public domain, as explained at
 * http://creativecommons.org/publicdomain/zero/1.0/
 */

package java.util

import java.util.concurrent.{CountedCompleter, ForkJoinPool}
import java.util.function.{
  BinaryOperator, DoubleBinaryOperator, IntBinaryOperator, LongBinaryOperator
}

private[util] object ArrayPrefixHelpers {
  // The pending count holds phase bits for cumulation and child joins,
  // rather than an ordinary CountedCompleter child count.
  private final val Cumulate = 1
  private final val Summed = 2
  private final val Finished = 4
  private[util] final val MinPartition = 16

  private[util] def cumulate(
      array: Array[Long],
      from: Int,
      until: Int,
      op: LongBinaryOperator
  ): Unit = {
    val threshold =
      ((until - from) / (ForkJoinPool.getCommonPoolParallelism() << 3))
        .max(MinPartition)
    val _ =
      new LongCumulateTask(null, op, array, from, until, threshold, from, until)
        .invoke()
  }

  private final class LongCumulateTask(
      parent: LongCumulateTask,
      function: LongBinaryOperator,
      array: Array[Long],
      origin: Int,
      fence: Int,
      threshold: Int,
      private val lo: Int,
      private val hi: Int
  ) extends CountedCompleter[Void](parent) {
    private var left: LongCumulateTask = null
    private var right: LongCumulateTask = null
    private var in = 0L
    private var out = 0L

    private def claimCumulate(): Boolean = {
      while (true) {
        val c = getPendingCount()
        if ((c & Cumulate) != 0) return false
        if (compareAndSetPendingCount(c, c | Cumulate)) return true
      }
      false
    }

    override def compute(): Unit = {
      val fn = Objects.requireNonNull(function)
      val a = Objects.requireNonNull(array)
      val th = threshold
      val org = origin
      val fnc = fence
      var task: LongCumulateTask = this
      while (task.lo >= 0 && task.hi <= a.length) {
        val l = task.lo
        val h = task.hi
        if (h - l > th) {
          val lt = task.left
          val rt = task.right
          var toFork: LongCumulateTask = null
          if (lt == null) {
            val mid = (l + h) >>> 1
            val right = new LongCumulateTask(task, fn, a, org, fnc, th, mid, h)
            val left = new LongCumulateTask(task, fn, a, org, fnc, th, l, mid)
            task.right = right
            task.left = left
            toFork = right
            task = left
          } else {
            val prefix = task.in
            lt.in = prefix
            task = null
            if (rt != null) {
              val leftSum = lt.out
              rt.in =
                if (l == org) leftSum else fn.applyAsLong(prefix, leftSum)
              if (rt.claimCumulate()) task = rt
            }
            if (lt.claimCumulate()) {
              if (task != null) toFork = task
              task = lt
            }
            if (task == null) return
          }
          if (toFork != null) {
            val _ = toFork.fork()
          }
        } else {
          var state = 0
          var claimed = false
          while (!claimed) {
            val b = task.getPendingCount()
            if ((b & Finished) != 0) return
            state =
              if ((b & Cumulate) != 0) Finished
              else if (l > org) Summed
              else Summed | Finished
            claimed = task.compareAndSetPendingCount(b, b | state)
          }

          val sum =
            if (state != Summed) {
              var i = l
              var acc =
                if (l == org) {
                  val first = a(org)
                  i = org + 1
                  first
                } else task.in
              while (i < h) {
                acc = fn.applyAsLong(acc, a(i))
                a(i) = acc
                i += 1
              }
              acc
            } else if (h < fnc) {
              var acc = a(l)
              var i = l + 1
              while (i < h) {
                acc = fn.applyAsLong(acc, a(i))
                i += 1
              }
              acc
            } else task.in
          task.out = sum

          // The rightmost segment doesn't need a separate sum. Once both
          // children are summed, propagate the prefix or refork the left spine.
          while (true) {
            val p = task.getCompleter().asInstanceOf[LongCumulateTask]
            if (p == null) {
              if ((state & Finished) != 0) task.quietlyComplete()
              return
            }
            val b = p.getPendingCount()
            if ((b & state & Finished) != 0) task = p
            else if ((b & state & Summed) != 0) {
              val lt = p.left
              val rt = p.right
              if (lt != null && rt != null) {
                val leftSum = lt.out
                p.out =
                  if (rt.hi == fnc) leftSum else fn.applyAsLong(leftSum, rt.out)
              }
              val refork =
                if ((b & Cumulate) == 0 && p.lo == org) Cumulate else 0
              val next = b | state | refork
              if (next == b || p.compareAndSetPendingCount(b, next)) {
                state = Summed
                task = p
                if (refork != 0) {
                  val _ = p.fork()
                }
              }
            } else if (p.compareAndSetPendingCount(b, b | state)) return
          }
        }
      }
    }
  }

  private[util] def cumulate(
      array: Array[Int],
      from: Int,
      until: Int,
      op: IntBinaryOperator
  ): Unit = {
    val threshold =
      ((until - from) / (ForkJoinPool.getCommonPoolParallelism() << 3))
        .max(MinPartition)
    val _ =
      new IntCumulateTask(null, op, array, from, until, threshold, from, until)
        .invoke()
  }

  private final class IntCumulateTask(
      parent: IntCumulateTask,
      function: IntBinaryOperator,
      array: Array[Int],
      origin: Int,
      fence: Int,
      threshold: Int,
      private val lo: Int,
      private val hi: Int
  ) extends CountedCompleter[Void](parent) {
    private var left: IntCumulateTask = null
    private var right: IntCumulateTask = null
    private var in = 0
    private var out = 0

    private def claimCumulate(): Boolean = {
      while (true) {
        val c = getPendingCount()
        if ((c & Cumulate) != 0) return false
        if (compareAndSetPendingCount(c, c | Cumulate)) return true
      }
      false
    }

    override def compute(): Unit = {
      val fn = Objects.requireNonNull(function)
      val a = Objects.requireNonNull(array)
      val th = threshold
      val org = origin
      val fnc = fence
      var task: IntCumulateTask = this
      while (task.lo >= 0 && task.hi <= a.length) {
        val l = task.lo
        val h = task.hi
        if (h - l > th) {
          val lt = task.left
          val rt = task.right
          var toFork: IntCumulateTask = null
          if (lt == null) {
            val mid = (l + h) >>> 1
            val right = new IntCumulateTask(task, fn, a, org, fnc, th, mid, h)
            val left = new IntCumulateTask(task, fn, a, org, fnc, th, l, mid)
            task.right = right
            task.left = left
            toFork = right
            task = left
          } else {
            val prefix = task.in
            lt.in = prefix
            task = null
            if (rt != null) {
              val leftSum = lt.out
              rt.in =
                if (l == org) leftSum else fn.applyAsInt(prefix, leftSum)
              if (rt.claimCumulate()) task = rt
            }
            if (lt.claimCumulate()) {
              if (task != null) toFork = task
              task = lt
            }
            if (task == null) return
          }
          if (toFork != null) {
            val _ = toFork.fork()
          }
        } else {
          var state = 0
          var claimed = false
          while (!claimed) {
            val b = task.getPendingCount()
            if ((b & Finished) != 0) return
            state =
              if ((b & Cumulate) != 0) Finished
              else if (l > org) Summed
              else Summed | Finished
            claimed = task.compareAndSetPendingCount(b, b | state)
          }

          val sum =
            if (state != Summed) {
              var i = l
              var acc =
                if (l == org) {
                  val first = a(org)
                  i = org + 1
                  first
                } else task.in
              while (i < h) {
                acc = fn.applyAsInt(acc, a(i))
                a(i) = acc
                i += 1
              }
              acc
            } else if (h < fnc) {
              var acc = a(l)
              var i = l + 1
              while (i < h) {
                acc = fn.applyAsInt(acc, a(i))
                i += 1
              }
              acc
            } else task.in
          task.out = sum

          // The rightmost segment doesn't need a separate sum. Once both
          // children are summed, propagate the prefix or refork the left spine.
          while (true) {
            val p = task.getCompleter().asInstanceOf[IntCumulateTask]
            if (p == null) {
              if ((state & Finished) != 0) task.quietlyComplete()
              return
            }
            val b = p.getPendingCount()
            if ((b & state & Finished) != 0) task = p
            else if ((b & state & Summed) != 0) {
              val lt = p.left
              val rt = p.right
              if (lt != null && rt != null) {
                val leftSum = lt.out
                p.out =
                  if (rt.hi == fnc) leftSum else fn.applyAsInt(leftSum, rt.out)
              }
              val refork =
                if ((b & Cumulate) == 0 && p.lo == org) Cumulate else 0
              val next = b | state | refork
              if (next == b || p.compareAndSetPendingCount(b, next)) {
                state = Summed
                task = p
                if (refork != 0) {
                  val _ = p.fork()
                }
              }
            } else if (p.compareAndSetPendingCount(b, b | state)) return
          }
        }
      }
    }
  }

  private[util] def cumulate(
      array: Array[Double],
      from: Int,
      until: Int,
      op: DoubleBinaryOperator
  ): Unit = {
    val threshold =
      ((until - from) / (ForkJoinPool.getCommonPoolParallelism() << 3))
        .max(MinPartition)
    val _ =
      new DoubleCumulateTask(
        null,
        op,
        array,
        from,
        until,
        threshold,
        from,
        until
      )
        .invoke()
  }

  private final class DoubleCumulateTask(
      parent: DoubleCumulateTask,
      function: DoubleBinaryOperator,
      array: Array[Double],
      origin: Int,
      fence: Int,
      threshold: Int,
      private val lo: Int,
      private val hi: Int
  ) extends CountedCompleter[Void](parent) {
    private var left: DoubleCumulateTask = null
    private var right: DoubleCumulateTask = null
    private var in = 0.0
    private var out = 0.0

    private def claimCumulate(): Boolean = {
      while (true) {
        val c = getPendingCount()
        if ((c & Cumulate) != 0) return false
        if (compareAndSetPendingCount(c, c | Cumulate)) return true
      }
      false
    }

    override def compute(): Unit = {
      val fn = Objects.requireNonNull(function)
      val a = Objects.requireNonNull(array)
      val th = threshold
      val org = origin
      val fnc = fence
      var task: DoubleCumulateTask = this
      while (task.lo >= 0 && task.hi <= a.length) {
        val l = task.lo
        val h = task.hi
        if (h - l > th) {
          val lt = task.left
          val rt = task.right
          var toFork: DoubleCumulateTask = null
          if (lt == null) {
            val mid = (l + h) >>> 1
            val right =
              new DoubleCumulateTask(task, fn, a, org, fnc, th, mid, h)
            val left = new DoubleCumulateTask(task, fn, a, org, fnc, th, l, mid)
            task.right = right
            task.left = left
            toFork = right
            task = left
          } else {
            val prefix = task.in
            lt.in = prefix
            task = null
            if (rt != null) {
              val leftSum = lt.out
              rt.in =
                if (l == org) leftSum else fn.applyAsDouble(prefix, leftSum)
              if (rt.claimCumulate()) task = rt
            }
            if (lt.claimCumulate()) {
              if (task != null) toFork = task
              task = lt
            }
            if (task == null) return
          }
          if (toFork != null) {
            val _ = toFork.fork()
          }
        } else {
          var state = 0
          var claimed = false
          while (!claimed) {
            val b = task.getPendingCount()
            if ((b & Finished) != 0) return
            state =
              if ((b & Cumulate) != 0) Finished
              else if (l > org) Summed
              else Summed | Finished
            claimed = task.compareAndSetPendingCount(b, b | state)
          }

          val sum =
            if (state != Summed) {
              var i = l
              var acc =
                if (l == org) {
                  val first = a(org)
                  i = org + 1
                  first
                } else task.in
              while (i < h) {
                acc = fn.applyAsDouble(acc, a(i))
                a(i) = acc
                i += 1
              }
              acc
            } else if (h < fnc) {
              var acc = a(l)
              var i = l + 1
              while (i < h) {
                acc = fn.applyAsDouble(acc, a(i))
                i += 1
              }
              acc
            } else task.in
          task.out = sum

          // The rightmost segment doesn't need a separate sum. Once both
          // children are summed, propagate the prefix or refork the left spine.
          while (true) {
            val p = task.getCompleter().asInstanceOf[DoubleCumulateTask]
            if (p == null) {
              if ((state & Finished) != 0) task.quietlyComplete()
              return
            }
            val b = p.getPendingCount()
            if ((b & state & Finished) != 0) task = p
            else if ((b & state & Summed) != 0) {
              val lt = p.left
              val rt = p.right
              if (lt != null && rt != null) {
                val leftSum = lt.out
                p.out =
                  if (rt.hi == fnc) leftSum
                  else fn.applyAsDouble(leftSum, rt.out)
              }
              val refork =
                if ((b & Cumulate) == 0 && p.lo == org) Cumulate else 0
              val next = b | state | refork
              if (next == b || p.compareAndSetPendingCount(b, next)) {
                state = Summed
                task = p
                if (refork != 0) {
                  val _ = p.fork()
                }
              }
            } else if (p.compareAndSetPendingCount(b, b | state)) return
          }
        }
      }
    }
  }

  private[util] def cumulate[T <: AnyRef](
      array: Array[T],
      from: Int,
      until: Int,
      op: BinaryOperator[T]
  ): Unit = {
    val threshold =
      ((until - from) / (ForkJoinPool.getCommonPoolParallelism() << 3))
        .max(MinPartition)
    val _ =
      new RefCumulateTask[T](
        null,
        op,
        array,
        from,
        until,
        threshold,
        from,
        until
      )
        .invoke()
  }

  private final class RefCumulateTask[T <: AnyRef](
      parent: RefCumulateTask[T],
      function: BinaryOperator[T],
      array: Array[T],
      origin: Int,
      fence: Int,
      threshold: Int,
      private val lo: Int,
      private val hi: Int
  ) extends CountedCompleter[Void](parent) {
    private var left: RefCumulateTask[T] = null
    private var right: RefCumulateTask[T] = null
    private var in = null.asInstanceOf[T]
    private var out = null.asInstanceOf[T]

    private def claimCumulate(): Boolean = {
      while (true) {
        val c = getPendingCount()
        if ((c & Cumulate) != 0) return false
        if (compareAndSetPendingCount(c, c | Cumulate)) return true
      }
      false
    }

    override def compute(): Unit = {
      val fn = Objects.requireNonNull(function)
      val a = Objects.requireNonNull(array)
      val th = threshold
      val org = origin
      val fnc = fence
      var task: RefCumulateTask[T] = this
      while (task.lo >= 0 && task.hi <= a.length) {
        val l = task.lo
        val h = task.hi
        if (h - l > th) {
          val lt = task.left
          val rt = task.right
          var toFork: RefCumulateTask[T] = null
          if (lt == null) {
            val mid = (l + h) >>> 1
            val right =
              new RefCumulateTask[T](task, fn, a, org, fnc, th, mid, h)
            val left = new RefCumulateTask[T](task, fn, a, org, fnc, th, l, mid)
            task.right = right
            task.left = left
            toFork = right
            task = left
          } else {
            val prefix = task.in
            lt.in = prefix
            task = null
            if (rt != null) {
              val leftSum = lt.out
              rt.in =
                if (l == org) leftSum else fn.apply(prefix, leftSum)
              if (rt.claimCumulate()) task = rt
            }
            if (lt.claimCumulate()) {
              if (task != null) toFork = task
              task = lt
            }
            if (task == null) return
          }
          if (toFork != null) {
            val _ = toFork.fork()
          }
        } else {
          var state = 0
          var claimed = false
          while (!claimed) {
            val b = task.getPendingCount()
            if ((b & Finished) != 0) return
            state =
              if ((b & Cumulate) != 0) Finished
              else if (l > org) Summed
              else Summed | Finished
            claimed = task.compareAndSetPendingCount(b, b | state)
          }

          val sum =
            if (state != Summed) {
              var i = l
              var acc =
                if (l == org) {
                  val first = a(org)
                  i = org + 1
                  first
                } else task.in
              while (i < h) {
                acc = fn.apply(acc, a(i))
                a(i) = acc
                i += 1
              }
              acc
            } else if (h < fnc) {
              var acc = a(l)
              var i = l + 1
              while (i < h) {
                acc = fn.apply(acc, a(i))
                i += 1
              }
              acc
            } else task.in
          task.out = sum

          // The rightmost segment doesn't need a separate sum. Once both
          // children are summed, propagate the prefix or refork the left spine.
          while (true) {
            val p = task.getCompleter().asInstanceOf[RefCumulateTask[T]]
            if (p == null) {
              if ((state & Finished) != 0) task.quietlyComplete()
              return
            }
            val b = p.getPendingCount()
            if ((b & state & Finished) != 0) task = p
            else if ((b & state & Summed) != 0) {
              val lt = p.left
              val rt = p.right
              if (lt != null && rt != null) {
                val leftSum = lt.out
                p.out =
                  if (rt.hi == fnc) leftSum else fn.apply(leftSum, rt.out)
              }
              val refork =
                if ((b & Cumulate) == 0 && p.lo == org) Cumulate else 0
              val next = b | state | refork
              if (next == b || p.compareAndSetPendingCount(b, next)) {
                state = Summed
                task = p
                if (refork != 0) {
                  val _ = p.fork()
                }
              }
            } else if (p.compareAndSetPendingCount(b, b | state)) return
          }
        }
      }
    }
  }
}
