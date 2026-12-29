package scala.scalanative.runtime

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.annotation.nooptimize
import scala.scalanative.meta.LinktimeInfo.{
  isMultiShotContinuationsSupported, isMultithreadingEnabled, isWindows
}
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

  private var nested: Int => Int = null

  @noinline @nooptimize
  private def resumeNested(depth: Int)(using BoundaryLabel[Int]): Int =
    if depth == 0 then
      val value = suspend[Int, Int] { k => nested = k; -1 }
      if value == 1 then nested(2) + value else value
    else resumeNested(depth - 1) + 1

  // At least 1.6 MB of frames. glibc may give a thread a cached stack of up to
  // four times the requested size, so a 256 KiB thread has at most 1 MiB.
  private final val largeDepth = 100000
  private final val smallStack = 256L * 1024
  // Default thread stacks are smaller than these frames
  private final val captureStack = 64L * 1024 * 1024

  // Too large for the stack of the thread, both resumes run on stacks mapped
  // for them
  @Test def nestedResumesOnMappedStacksDoNotShareFrames(): Unit =
    // Resolved at link time, so no multi-shot code is linked elsewhere. On
    // Windows a resume without room fails, see the test above
    if !isWindows && isMultiShotContinuationsSupported &&
        isMultithreadingEnabled
    then
      val depth = largeDepth
      val capture = captureStack
      assertEquals(-1, onThread(capture)(boundary[Int](resumeNested(depth))))
      // First on several threads at once, then one at a time
      val stack = smallStack
      val expected = (2 + depth) + 1 + depth
      val results = new scala.Array[Any](4)
      val threads = scala.Array.tabulate(results.length) { i =>
        val run: Runnable = () => results(i) = nested(1)
        new Thread(null, run, s"resume-$i", stack)
      }
      threads.foreach(_.start())
      threads.foreach(_.join())
      results.foreach(assertEquals(expected, _))
      for _ <- 1 to 3 do assertEquals(expected, onThread(stack)(nested(1)))

  private var escaping: BoundaryLabel[Int] => Int = null

  @noinline @nooptimize
  private def suspendToResumer(depth: Int)(using BoundaryLabel[Int]): Int =
    if depth == 0 then
      val resumer = suspend[BoundaryLabel[Int], Int] { k => escaping = k; -1 }
      suspend[Int, Int](_ => 0)(using resumer)
    else suspendToResumer(depth - 1) + 1

  // The frames up to a boundary of the resumer are not all on one stack
  @Test def resumeOnMappedStackCannotSuspendToItsResumer(): Unit =
    if !isWindows && isMultiShotContinuationsSupported &&
        isMultithreadingEnabled
    then
      assertEquals(
        -1,
        onThread(captureStack)(boundary[Int](suspendToResumer(largeDepth)))
      )
      for _ <- 1 to 2 do
        val result = onThread(smallStack) {
          boundary[Int] { label ?=> escaping(label) }
        }
        assertTrue(s"$result", result.isInstanceOf[IllegalStateException])

  private var large: Int => Int = null

  @noinline @nooptimize
  private def overflowStack(): Int = 1 + overflowStack()

  @noinline @nooptimize
  private def keepAcrossCollections(): Int =
    val kept = List.tabulate(1000)(i => Integer.valueOf(1000 + i))
    for _ <- 1 to 3 do
      System.gc()
      scala.Array.fill(1000)(new scala.Array[Byte](256))
    kept.map(_.intValue).sum

  // Runs `run` with the value it is resumed with
  @noinline @nooptimize
  private def suspendThen(depth: Int, run: Int => Int)(using
      BoundaryLabel[Int]
  ): Int =
    if depth == 0 then run(suspend[Int, Int] { k => large = k; -1 })
    else suspendThen(depth - 1, run) + 1

  // An overflow reaches the guard of the mapped stack
  @Test def stackOverflowOnMappedStack(): Unit =
    if !isWindows && isMultiShotContinuationsSupported &&
        isMultithreadingEnabled
    then
      val run: Int => Int = value => if value == 1 then overflowStack() else 0
      assertEquals(
        -1,
        onThread(captureStack)(boundary[Int](suspendThen(largeDepth, run)))
      )
      for _ <- 1 to 2 do
        val result = onThread(smallStack)(large(1))
        assertTrue(s"$result", result.isInstanceOf[StackOverflowError])
      assertEquals(largeDepth, onThread(smallStack)(large(0)))

  // What only the frames on the mapped stack refer to survives collections
  @Test def collectsOnMappedStack(): Unit =
    if !isWindows && isMultiShotContinuationsSupported &&
        isMultithreadingEnabled
    then
      val run: Int => Int = _ => keepAcrossCollections()
      assertEquals(
        -1,
        onThread(captureStack)(boundary[Int](suspendThen(largeDepth, run)))
      )
      val expected = (1000 until 2000).sum + largeDepth
      for _ <- 1 to 2 do assertEquals(expected, onThread(smallStack)(large(0)))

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

  @noinline def throwThrough(depth: Int): Unit =
    if depth == 0 then throw new IllegalStateException("escapes")
    else
      try throwThrough(depth - 1)
      finally finallies += 1

  @noinline def throwIt(e: java.lang.Throwable): Unit = throw e

  val throwThroughFinallies: CFuncPtr0[Unit] =
    CFuncPtr0.fromScalaFunction(() => throwThrough(3))

  @extern object NoUnwindInfo:
    @name("scalanative_test_call_without_unwind_info")
    def call(fn: CFuncPtr0[Unit]): Unit = extern
