package scala.scalanative.runtime

import org.junit.Assert._
import org.junit.Assume.assumeTrue
import org.junit.Test

import scala.scalanative.annotation.TargetFeature.X86
import scala.scalanative.annotation.{nooptimize, targetFeatures}
import scala.scalanative.meta.CpuFeatures
import scala.scalanative.meta.LinktimeInfo.{
  isMultiShotContinuationsSupported, isMultithreadingEnabled, isWindows
}
import scala.scalanative.simd.{Int32x16, Int32x8}
import scala.scalanative.unsafe.*

import Continuations.multi._

/** Multi-shot continuations, `Continuations.multi`. */
class MultiShotContinuationsTest extends ContinuationsApiTest:
  protected val api: Continuations.Api =
    if isMultiShotContinuationsSupported then Continuations.multi else null

  @Test def multiShotResumesManyTimes(): Unit =
    if isMultiShotContinuationsSupported then
      var resume: Int => Int = null
      val first = boundary[Int] {
        suspend[Int, Int] { k => resume = k; -1 } + 1
      }
      assertEquals(-1, first)
      assertEquals(2, resume(1))
      assertEquals(3, resume(2))

  @noinline @nooptimize
  private def suspendDeep(depth: Int, store: (Int => Int) => Unit)(using
      BoundaryLabel[Int]
  ): Int =
    if depth == 0 then suspend[Int, Int] { k => store(k); -1 }
    else suspendDeep(depth - 1, store) + 1

  private val depth = 5000

  private def deepContinuation(frames: Int = depth): Int => Int =
    var resume: Int => Int = null
    assertEquals(-1, boundary[Int](suspendDeep(frames, resume = _)))
    resume

  private def onThread(stackSize: Long)(body: => Any): Any =
    @volatile var result: Any = null
    val run: Runnable = () =>
      result =
        try body
        catch case ex: java.lang.Throwable => ex
    val thread = new Thread(null, run, "continuations", stackSize)
    thread.start()
    thread.join()
    result

  // Stacks of new threads and of `single` boundaries are committed on demand.
  @Test def resumesLargeContinuationsOnFreshStacks(): Unit =
    if isMultiShotContinuationsSupported && isMultithreadingEnabled then
      val resume = deepContinuation()
      @volatile var result = 0
      val thread = new Thread(() => result = resume(1))
      thread.start()
      thread.join()
      assertEquals(depth + 1, result)
      assertEquals(depth + 2, Continuations.single.boundary[Int](resume(2)))

  @noinline @nooptimize
  private def resumeAt(depth: Int, resume: Int => Int, arg: Int): Int =
    if depth == 0 then resume(arg)
    else resumeAt(depth - 1, resume, arg + 1) - 1

  @noinline @nooptimize
  private def inFrames(count: Int)(body: => Int): Int =
    if count == 0 then body
    else inFrames(count - 1)(body) + 1

  /** Resumes with the stack pointer at different distances from the place where
   *  the continuation was captured.
   */
  private def checkVectorsInFrames(
      suspended: (scala.Array[Int], (Int => Int) => Unit) => BoundaryLabel[
        Int
      ] ?=> Int
  ): Unit =
    val values = scala.Array.tabulate(16)(_ * 3)
    val expected = 2 * values.sum
    def capture(frames: Int): Int => Int =
      var resume: Int => Int = null
      assertEquals(
        -1,
        boundary[Int](inFrames(frames)(suspended(values, resume = _)))
      )
      resume

    val resume = capture(frames = 0)
    for depth <- 0 until 8 do
      assertEquals(expected + 5, resumeAt(depth, resume, 5))
    if isMultithreadingEnabled then
      assertEquals(
        expected + 7,
        onThread(512L * 1024)(resumeAt(3, resume, 7))
      )
      // At least 320 KB of frames do not fit on the stack of the thread, they
      // are resumed in the heap. Windows refuses to resume them. Smaller stacks
      // are not valid everywhere: glibc needs 128 KB on AArch64.
      if !isWindows then
        val frames = 20000
        val large = onThread(64L * 1024 * 1024)(capture(frames))
          .asInstanceOf[Int => Int]
        for depth <- 0 until 8 do
          assertEquals(
            expected + frames + 7,
            onThread(256L * 1024)(resumeAt(depth, large, 7))
          )

  // The frames that resumed the inner continuation are moved with the outer one
  @Test def movesFramesOfResumedContinuations(): Unit =
    if isMultiShotContinuationsSupported then
      var outerLabel: Option[BoundaryLabel[Int]] = None
      var inner, outer: Int => Int = null
      boundary[Int] {
        val x = suspend[Int, Int] { k => inner = k; 0 }
        val y = suspend[Int, Int] { k => outer = k; -1 }(using outerLabel.get)
        x + y
      }
      for innerDepth <- 0 until 4 do
        val result = boundary[Int] { label ?=>
          outerLabel = Some(label)
          resumeAt(innerDepth, inner, 10) + 100
        }
        assertEquals(-1, result)
        for depth <- 0 until 8 do assertEquals(115, resumeAt(depth, outer, 5))

  // Functions that spill vectors align their frames to at most 64 bytes
  @Test def keepsAlignmentOfFrames(): Unit =
    if isMultiShotContinuationsSupported then
      checkVectorsInFrames(MultiShotContinuationsTest.suspendAligned)

  // Spilled vectors are read with instructions that need aligned addresses
  @Test def keepsAlignmentOfFramesWithAvx2(): Unit =
    if isMultiShotContinuationsSupported then
      if CpuFeatures.has(X86.avx2) then
        checkVectorsInFrames(MultiShotContinuationsTest.suspendWithAvx2)
      else assumeTrue("needs an x86 CPU with AVX2", false)

  @Test def keepsAlignmentOfFramesWithAvx512(): Unit =
    if isMultiShotContinuationsSupported then
      if CpuFeatures.has(X86.avx512f) then
        checkVectorsInFrames(MultiShotContinuationsTest.suspendWithAvx512)
      else assumeTrue("needs an x86 CPU with AVX-512", false)

  // At least 1.6 MB of frames, more than the default stack of a thread.
  // Only Windows checks the room left before copying the frames.
  @Test def refusesResumingContinuationsLargerThanTheStack(): Unit =
    if isWindows && isMultiShotContinuationsSupported && isMultithreadingEnabled
    then
      val depth = 100000
      val large = 64L * 1024 * 1024
      val resume = onThread(large)(deepContinuation(depth))
        .asInstanceOf[Int => Int]
      // An explicit size is not replaced by SCALANATIVE_THREAD_STACK_SIZE
      val result = onThread(64L * 1024)(resume(1))
      assertTrue(s"$result", result.isInstanceOf[StackOverflowError])
      assertEquals(depth + 2, onThread(large)(resume(2)))

  @Test def cannotCaptureAcrossOneShotBoundary(): Unit =
    if isMultiShotContinuationsSupported then
      val result = boundary[Int] { label ?=>
        Continuations.single.boundary[Int] {
          assertThrows(
            classOf[IllegalStateException],
            () => suspend[Int, Int](_ => 1)(using label)
          )
          2
        }
      }
      assertEquals(2, result)

  @Test def oneShotCannotSuspendAcrossMultiShotBoundary(): Unit =
    if isMultiShotContinuationsSupported then
      val single = Continuations.single
      val result = single.boundary[Int] { label ?=>
        boundary[Int] {
          assertThrows(
            classOf[IllegalStateException],
            () => single.suspend[Int, Int](_ => 1)(using label)
          )
          2
        } + 1
      }
      assertEquals(3, result)

  // The search phase stops at a frame without unwind info, so the exception
  // escapes to the resumer without reaching a handler
  @Test def finallyRunsWhenEscapingWithoutHandler(): Unit =
    if isMultiShotContinuationsSupported then
      import MultiShotContinuationsTest.*
      finallies = 0
      var resume: () => Unit = null
      boundary[Unit] {
        suspend[Unit] { k => resume = k }
        NoUnwindInfo.call(throwThroughFinallies)
      }
      try
        resume()
        fail("Expected the exception to escape the resumed body")
      catch
        case e: IllegalStateException => assertEquals("escapes", e.getMessage)
      assertEquals(3, finallies)

  // A finalizer suspends while an exception passes through it: each replay
  // must rethrow it, never resuming a raise that has ended
  @Test def replayingSuspendedFinallyRethrows(): Unit =
    if isMultiShotContinuationsSupported then
      import MultiShotContinuationsTest.*
      val e = new IllegalStateException("replayed")
      var resume: () => Unit = null
      boundary[Unit] {
        try throwIt(e)
        finally suspend[Unit] { k => resume = k }
      }
      def replay(): Unit =
        try
          resume()
          fail("Expected the replay to rethrow")
        catch case c: IllegalStateException => assertSame(e, c)
      for _ <- 0 until 3 do replay()
      // While another raise of `e` is in its finalizer
      var caught = 0
      try
        try throwIt(e)
        finally replay()
      catch case c: IllegalStateException => caught += 1
      assertEquals(1, caught)

end MultiShotContinuationsTest

object MultiShotContinuationsTest:
  var finallies = 0

  @noinline def suspendAligned(
      values: scala.Array[Int],
      store: (Int => Int) => Unit
  )(using BoundaryLabel[Int]): Int =
    val offset = StackAddress.offsetIn64Bytes()
    val arg = suspend[Int, Int] { k => store(k); -1 }
    assertEquals(offset, StackAddress.offsetIn64Bytes())
    2 * values.sum + arg

  @targetFeatures(X86.avx2)
  def suspendWithAvx2(values: scala.Array[Int], store: (Int => Int) => Unit)(
      using BoundaryLabel[Int]
  ): Int =
    val a = Int32x8.load(values, 0)
    val b = Int32x8.load(values, 8)
    val arg = suspend[Int, Int] { k => store(k); -1 }
    ((a + b) + (a + b)).sum + arg

  @targetFeatures(X86.avx512f)
  def suspendWithAvx512(values: scala.Array[Int], store: (Int => Int) => Unit)(
      using BoundaryLabel[Int]
  ): Int =
    val a = Int32x16.load(values, 0)
    val arg = suspend[Int, Int] { k => store(k); -1 }
    (a + a).sum + arg

  @noinline def throwThrough(depth: Int): Unit =
    if depth == 0 then throw new IllegalStateException("escapes")
    else
      try throwThrough(depth - 1)
      finally finallies += 1

  @noinline def throwIt(e: java.lang.Throwable): Unit = throw e

  val throwThroughFinallies: CFuncPtr0[Unit] =
    CFuncPtr0.fromScalaFunction(() => throwThrough(3))

  @extern object StackAddress:
    @name("scalanative_test_stack_offset_in_64_bytes")
    def offsetIn64Bytes(): Int = extern

  @extern object NoUnwindInfo:
    @name("scalanative_test_call_without_unwind_info")
    def call(fn: CFuncPtr0[Unit]): Unit = extern
