package scala.scalanative.runtime

import org.junit.Assert._
import org.junit.Assume.{assumeFalse, assumeTrue}
import org.junit.{Before, Test}

import scala.scalanative.libc.stdlib
import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

/** Stack traces are captured by walking frame pointers where they are kept
 *  (StackTrace.currentRawStackTrace), and otherwise with libunwind. Both have
 *  to find the same frames.
 */
class FramePointerWalkTest {
  import FramePointerWalkTest._

  @Before def assumeStackTraces(): Unit = {
    assumeSupportsStackTraces()
    assertEquals(
      "frame pointers kept",
      framePointersExpected,
      framePointersKept
    )
    assumeTrue("frame pointers not kept", framePointersKept)
    failure = null
  }

  @Test def platformThread(): Unit = {
    checkAt(0)
    checkAt(50)
    checkAt(1500) // more than the 1024 kept frames
    assertNull(failure, failure)
  }

  @Test def startedThread(): Unit = {
    assumeTrue("multithreading", LinktimeInfo.isMultithreadingEnabled)
    val t = new Thread(() => { checkAt(0); checkAt(40) })
    t.start()
    t.join()
    assertNull(failure, failure)
  }

  @Test def callbackFromC(): Unit = {
    val data = stackalloc[Byte](4)
    for (i <- 0 until 4) data(i) = (3 - i).toByte
    stdlib.qsort(data, 4.toUSize, 1.toUSize, compareChecked)
    assertNull(failure, failure)
  }
}

object FramePointerWalkTest {
  @volatile var failure: String = null

  // As AssumesHelper in tests, which testsExt does not see
  def assumeSupportsStackTraces(): Unit = {
    assumeFalse("unwinding on NetBSD", LinktimeInfo.isNetBSD)
    assumeFalse(
      "no debug symbols",
      sys.env.get("SCALANATIVE_CI_NO_DEBUG_SYMBOLS").exists(_.toBoolean)
    )
    assumeFalse("AddressSanitizer", LinktimeInfo.asanEnabled)
  }

  // See Config.keepsFramePointers
  def framePointersExpected: Boolean =
    if ((LinktimeInfo.target.arch == "aarch64" ||
          LinktimeInfo.target.arch == "aarch64_be" ||
          LinktimeInfo.target.arch == "arm64" ||
          LinktimeInfo.target.arch == "x86_64") &&
        !LinktimeInfo.isWindows && !LinktimeInfo.is32BitPlatform) true
    else false

  lazy val framePointersKept: Boolean =
    StackTrace.framePointers.walk(toRawPtr(stackalloc[Ptr[Long]]())) >= 0
  private var sink = 0

  private val compareChecked: CFuncPtr2[CVoidPtr, CVoidPtr, CInt] =
    (a: CVoidPtr, b: CVoidPtr) => {
      checkAt(2)
      !a.asInstanceOf[Ptr[Byte]] - !b.asInstanceOf[Ptr[Byte]]
    }

  def checkAt(depth: Int): Unit =
    if (depth == 0) check()
    else {
      checkAt(depth - 1)
      sink += 1 // not a tail call
    }

  /** The frame pointer walk (count -1 if it failed) and, unless it failed or
   *  `withLibunwind` is false, libunwind from the same frame
   */
  final case class Stacks(count: Int, walked: Seq[Long], unwound: Seq[Long])

  @noinline def stacks(withLibunwind: Boolean = true): Stacks = {
    val out = stackalloc[Ptr[Long]]()
    val walkedCount = StackTrace.framePointers.walk(toRawPtr(out))
    val stored = !out
    val walked = Seq.tabulate(walkedCount max 0)(i => stored(i))
    if (walkedCount < 0 || !withLibunwind)
      return Stacks(walkedCount, walked, Nil)

    // libunwind from the same frame, like currentRawStackTrace
    val context = stackalloc[Byte](unwind.sizeOfContext.toUSize)
    val cursor = stackalloc[Byte](unwind.sizeOfCursor.toUSize)
    val ip = stackalloc[CSize]()
    unwind.get_context(context)
    unwind.init_local(cursor, context)
    val unwound = Seq.newBuilder[Long]
    var frames = 0
    while (unwind.step(cursor) > 0 && frames < StackTrace.MaxFrames) {
      frames += 1
      if (unwind.get_reg(cursor, unwind.UNW_REG_IP, toRawPtr(ip)) == 0)
        unwound += (!ip).toLong
    }
    Stacks(walkedCount, walked, unwound.result())
  }

  def show(frames: Seq[Long]): String = frames.map(_.toHexString).mkString(" ")

  @noinline private def check(): Unit = {
    def fail(msg: String) = if (failure == null) failure = msg
    val Stacks(walkedCount, walked, unwound) = stacks()
    if (walkedCount < 0)
      return fail("frame pointer walk fell back to libunwind")

    // In debug builds get_context is not a tail call, so libunwind starts a
    // frame earlier
    if (walked.isEmpty || !unwound.contains(walked.head))
      return fail(
        s"frame pointers: ${show(walked)}\nnot in libunwind: ${show(unwound)}"
      )
    val expected = unwound.dropWhile(_ != walked.head)

    // Apple's libunwind omits the outermost frame, start or thread_start
    val compared =
      if (LinktimeInfo.isApple) {
        if (walked.size == expected.size + 1) walked.init else walked
      } else walked

    // At MaxFrames the frames dropped above shift libunwind's window
    val (left, right) =
      if (walked.size < StackTrace.MaxFrames) (compared, expected)
      else {
        val common = math.min(compared.size, expected.size)
        (compared.take(common), expected.take(common))
      }

    if (left != right)
      fail(
        s"frame pointers: ${show(walked)}\nlibunwind:      ${show(expected)}"
      )
  }
}
