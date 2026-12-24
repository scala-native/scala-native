package scala.scalanative.runtime

import org.junit.Assert._
import org.junit.Assume.assumeTrue
import org.junit.{Before, Test}

import scala.scalanative.annotation.nooptimize
import scala.scalanative.meta.LinktimeInfo.{
  isMultiShotContinuationsSupported, isMultithreadingEnabled
}
import scala.scalanative.unsafe.*

import Continuations.multi._
import FramePointerWalkTest.{
  Stacks, assumeSupportsStackTraces, framePointersExpected, framePointersKept,
  show, stacks
}

/** The frame pointer walk in a resumed multi-shot continuation goes through its
 *  copied frames into the resumer's.
 */
class MultiShotContinuationsStackTraceTest:
  import MultiShotContinuationsStackTraceTest.*

  @Before def assumeFramePointers(): Unit =
    assumeSupportsStackTraces()
    assumeTrue("multi-shot", isMultiShotContinuationsSupported)
    // Also with multi-shot continuations linked, see Config.keepsFramePointers
    assertEquals(
      "frame pointers kept",
      framePointersExpected,
      framePointersKept
    )
    assumeTrue("frame pointers not kept", framePointersKept)

  @Test def resumedFromOtherDepths(): Unit =
    val resume = capture(20)
    for depth <- Seq(0, 50, 0, 7) do check(resumeAt(depth, resume))

  @Test def resumedAfterAnotherSuspend(): Unit =
    var second: Int => Stacks = null
    val first = capture(10, resume => second = resume)
    // Suspends again, in the copied frames
    assertNull(resumeAt(3, first)._1)
    check(resumeAt(30, second))
    check(resumeAt(0, second))

  @Test def resumedOnAnotherThread(): Unit =
    assumeTrue("multithreading", isMultithreadingEnabled)
    val resume = capture(15)
    @volatile var stacks: (Stacks, Stacks) = null
    val thread = new Thread(() => stacks = resumeAt(5, resume))
    thread.start()
    thread.join()
    check(stacks)
    check(resumeAt(5, resume))

  @Test def notCapturedThroughFrameWithoutRecord(): Unit =
    failure = null
    // Links multi-shot continuations only where they are supported
    if isMultiShotContinuationsSupported then
      val result = boundary[Int] {
        label = summon[BoundaryLabel[Int]]
        callWithoutFrameRecord(suspendInCallback, null)
        0
      }
      assertEquals(0, result)
    assertTrue(
      String.valueOf(failure),
      failure.isInstanceOf[IllegalStateException]
    )

  @Test def breaksThroughFrameWithoutRecord(): Unit =
    // Links multi-shot continuations only where they are supported
    if isMultiShotContinuationsSupported then
      val result = boundary[Int] {
        label = summon[BoundaryLabel[Int]]
        callWithoutFrameRecord(breakInCallback, null)
        0
      }
      assertEquals(7, result)

end MultiShotContinuationsStackTraceTest

object MultiShotContinuationsStackTraceTest:
  private var sink = 0

  // no-frame-record.c
  @extern
  @name("scalanative_test_call_without_frame_record")
  def callWithoutFrameRecord(
      f: CFuncPtr1[Ptr[Byte], Unit],
      arg: Ptr[Byte]
  ): Unit =
    extern

  private var label: BoundaryLabel[Int] = compiletime.uninitialized
  private var failure: java.lang.Throwable = null

  // Does not unwind through the frame without unwind info
  private val suspendInCallback: CFuncPtr1[Ptr[Byte], Unit] =
    (_: Ptr[Byte]) =>
      try
        suspend[Int, Int](_ => 1)(using label)
        ()
      catch case e: IllegalStateException => failure = e

  private val breakInCallback: CFuncPtr1[Ptr[Byte], Unit] =
    (_: Ptr[Byte]) => break(7)(using label)

  /** Suspends `depth` frames below a boundary, and again with `again` if given.
   *  Once resumed, returns the stacks there.
   */
  def capture(
      depth: Int,
      again: (Int => Stacks) => Unit = null
  ): Int => Stacks =
    var resume: Int => Stacks = null
    // Links multi-shot continuations only where they are supported
    if isMultiShotContinuationsSupported then
      assertNull(boundary[Stacks](suspendAt(depth, resume = _, again)))
    resume

  @noinline @nooptimize
  private def suspendAt(
      depth: Int,
      store: (Int => Stacks) => Unit,
      again: (Int => Stacks) => Unit
  )(using BoundaryLabel[Stacks]): Stacks =
    if depth == 0 then
      suspend[Int, Stacks] { k => store(k); null }
      if again != null then suspend[Int, Stacks] { k => again(k); null }
      stacks()
    else
      val r = suspendAt(depth - 1, store, again)
      sink += 1
      r

  /** Resumes `depth` frames deeper: the stacks inside, and the resumer's. */
  @noinline @nooptimize
  def resumeAt(depth: Int, resume: Int => Stacks): (Stacks, Stacks) =
    if depth == 0 then
      val outside = stacks(withLibunwind = false)
      (resume(1), outside)
    else
      val r = resumeAt(depth - 1, resume)
      sink += 1
      r

  def check(result: (Stacks, Stacks)): Unit =
    val (inside, outside) = result
    val Stacks(count, walked, unwound) = inside
    def expect(ok: Boolean, what: String): Unit =
      if !ok then
        fail(
          s"$what\nframe pointers: ${show(walked)}" +
            s"\nlibunwind:      ${show(unwound)}" +
            s"\nresumer:        ${show(outside.walked)}"
        )
    expect(count > 0 && outside.count > 0, "walk failed")

    // libunwind stops at _lh_boundary_entry, which has no unwind info
    val expected = unwound.dropWhile(_ != walked.head)
    expect(expected.nonEmpty, "walk not in libunwind")
    expect(walked.startsWith(expected), "libunwind not a prefix of the walk")
    expect(walked.size > expected.size, "walk stops at the boundary")

    // The walk ends with the resumer's frames
    val above = outside.walked.tail
    expect(walked.endsWith(above), "walk does not reach the resumer")

end MultiShotContinuationsStackTraceTest
