package scala.scalanative.runtime

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.meta.LinktimeInfo.isMultiShotContinuationsSupported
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

end MultiShotContinuationsTest

object MultiShotContinuationsTest:
  var finallies = 0

  @noinline def throwThrough(depth: Int): Unit =
    if depth == 0 then throw new IllegalStateException("escapes")
    else
      try throwThrough(depth - 1)
      finally finallies += 1

  val throwThroughFinallies: CFuncPtr0[Unit] =
    CFuncPtr0.fromScalaFunction(() => throwThrough(3))

  @extern object NoUnwindInfo:
    @name("scalanative_test_call_without_unwind_info")
    def call(fn: CFuncPtr0[Unit]): Unit = extern
