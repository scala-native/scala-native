package runtime

import java.util.concurrent.TimeUnit

import scala.util.boundary
import scala.util.boundary.break
import scala.util.control.NoStackTrace

import microbench.*

/** Throw/catch cost: with and without stack-trace capture, unwinding through
 *  `depth` frames, and `boundary`/`break` (Scala 3 non-local exit). Also
 *  exception creation at `depth`, on a platform and a virtual thread (#5474).
 */
@State(Scope.Thread)
@BenchmarkMode(Array(Mode.AverageTime))
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 5, time = 1, timeUnit = TimeUnit.SECONDS)
@Measurement(iterations = 5, time = 1, timeUnit = TimeUnit.SECONDS)
@Fork(1)
class Exceptions:
  @Param(Array("1", "16", "64")) var depth: Int = 0
  private var seed = 0
  private var frames = 0

  // The store after the call keeps LLVM from turning the recursion into a loop
  private def throwFast(d: Int, v: Int): Int =
    if d <= 0 then throw new Fast(v)
    else
      val r = throwFast(d - 1, v)
      frames += 1
      r

  private def throwSlow(d: Int, v: Int): Int =
    if d <= 0 then throw new Slow(v)
    else
      val r = throwSlow(d - 1, v)
      frames += 1
      r

  private def tryFinally(d: Int, v: Int, acc: Array[Int]): Int =
    if d <= 0 then throw new Fast(v)
    else
      try tryFinally(d - 1, v, acc) + 1
      finally acc(0) += 1

  private def tryCatchOther(d: Int, v: Int): Int =
    if d <= 0 then throw new Fast(v)
    else
      try
        val r = tryCatchOther(d - 1, v)
        frames += 1
        r
      catch case e: Other => -1

  private def rethrow(d: Int, v: Int): Int =
    if d <= 0 then throw new Fast(v)
    else
      try rethrow(d - 1, v)
      catch
        case e: Fast =>
          frames += 1
          throw e

  @Benchmark def noStackTrace(): Int =
    seed += 1
    try throwFast(depth, seed)
    catch case e: Fast => e.value

  @Benchmark def withStackTrace(): Int =
    seed += 1
    try throwSlow(depth, seed)
    catch case e: Slow => e.value

  /** Threads throwing at the same time must not slow each other down.
   *  Comparable to `noStackTrace` with 8 free cores.
   */
  @Benchmark @Threads(8) def noStackTraceParallel(): Int = noStackTrace()

  /** Every frame catches the exception and throws it again. */
  @Benchmark def rethrown(): Int =
    seed += 1
    try rethrow(depth, seed)
    catch case e: Fast => e.value

  /** Unwinding runs a `finally` block in every frame. */
  @Benchmark def throughFinally(): Int =
    seed += 1
    val acc = Array(0)
    try tryFinally(depth, seed, acc)
    catch case e: Fast => e.value + acc(0)

  /** Unwinding passes a `catch` of another exception type in every frame. */
  @Benchmark def throughCatch(): Int =
    seed += 1
    try tryCatchOther(depth, seed)
    catch case e: Fast => e.value

  private def createAt(d: Int): Unit =
    if d > 0 then createAt(d - 1)
    else
      var i = 0
      while i < Creations do if new Slow(i) ne null then i += 1
    frames += 1

  /** Creates exceptions, each capturing the stack trace; reported per one. */
  @Benchmark @OperationsPerInvocation(Creations) def create(): Int =
    createAt(depth)
    frames

  /** The same on a virtual thread: the batch makes its start negligible. */
  @Benchmark @OperationsPerInvocation(Creations)
  def createOnVirtualThread(): Int =
    Thread.ofVirtual().start(() => createAt(depth)).join()
    frames

  /** `try` that never throws: the cost of having a handler on the hot path. */
  @Benchmark def tryNoThrow(): Int =
    seed += 1
    try seed * 3
    catch case e: Fast => -1

  /** `break` lexically inside its `boundary`: compiled to a local jump, no
   *  throw.
   */
  @Benchmark def boundaryLocalBreak(): Int =
    seed += 1
    boundary:
      var i = 0
      while true do
        if i == depth then break(seed + i)
        i += 1
      -1

  private def breakFrom(d: Int, v: Int)(using boundary.Label[Int]): Int =
    if d <= 0 then break(v)
    else
      val r = breakFrom(d - 1, v)
      frames += 1
      r

  /** `break` from `depth` frames down: a non-local exit, implemented with an
   *  exception.
   */
  @Benchmark def boundaryNonLocalBreak(): Int =
    seed += 1
    boundary:
      breakFrom(depth, seed)

private final val Creations = 256

private final class Fast(val value: Int)
    extends RuntimeException
    with NoStackTrace
private final class Slow(val value: Int) extends RuntimeException
private final class Other extends RuntimeException with NoStackTrace
