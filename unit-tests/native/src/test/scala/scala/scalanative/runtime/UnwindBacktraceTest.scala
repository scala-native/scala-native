package scala.scalanative.runtime

import java.util.concurrent.atomic.AtomicInteger

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import scala.scalanative.junit.utils.AssumesHelper
import scala.scalanative.meta.LinktimeInfo.{isApple, isWindows, target}
import scala.scalanative.unsafe._

@extern
object UnwindBacktraceTestFFI {
  def _Unwind_Backtrace(
      trace: CFuncPtr2[Ptr[Byte], Ptr[Byte], CInt],
      context: Ptr[Byte]
  ): CInt = extern

  def _Unwind_GetIP(context: Ptr[Byte]): Ptr[Byte] = extern

  def dladdr(addr: Ptr[Byte], info: Ptr[Byte]): CInt = extern

  def scalanative_arm64_unwind_pauth_lr_probe(
      linkRegister: Long,
      signingPc: Long
  ): Long = extern

  def scalanative_arm64_unwind_vg_probe(): Long = extern
}

/** Backtrace has to step through libsystem frames. On macOS 27 / arm64e.x1
 *  those frames are compact-unwind mode FRAME_PAUTH_LR, and the vendored
 *  unwinder used to abort there.
 */
class UnwindBacktraceTest {

  @Test def repeatedWindowsStackCapturesReachCaller(): Unit = {
    AssumesHelper.assumeSupportsStackTraces()
    checkRepeatedWindowsStackCaptures(checkCaller = true)
  }

  @Test def repeatedWindowsStackCapturesReturnFrames(): Unit = {
    AssumesHelper.assumeNotASAN()
    checkRepeatedWindowsStackCaptures(checkCaller = false)
  }

  private def checkRepeatedWindowsStackCaptures(checkCaller: Boolean): Unit = {
    assumeTrue("Windows stack capture", isWindows)
    if (isWindows) {
      var i = 0
      while (i < 128) {
        val frames = new Exception().getStackTrace()
        assertTrue("stack capture must return frames", frames.nonEmpty)
        // Windows LTO builds can unwind even when caller names are unavailable.
        if (checkCaller)
          assertTrue(
            "stack capture must reach the calling test frame",
            frames.exists(_.getClassName == getClass.getName)
          )
        i += 1
      }
    }
  }

  @Test def concurrentStackTracesAreSymbolicated(): Unit = {
    AssumesHelper.assumeSupportsStackTraces()
    AssumesHelper.assumeMultithreadingIsEnabled()
    val testClass = getClass.getName
    runConcurrently(threads = 8, iterations = 200) {
      val frames = new Exception().getStackTrace()
      if (frames.nonEmpty &&
          frames
            .forall(f => f.getClassName != null && f.getMethodName != null) &&
          frames.exists(_.getClassName.startsWith(testClass))) null
      else frames.mkString("\n")
    }
  }

  @Test def concurrentSymbolLookupsAreConsistent(): Unit = {
    AssumesHelper.assumeSupportsStackTraces()
    AssumesHelper.assumeMultithreadingIsEnabled()
    val ips = StackTrace.currentRawStackTrace()
    val expected = ips.map(lookupSymbol)
    assertTrue(
      s"no symbol resolved for ${ips.length} frames",
      expected.exists(_.nonEmpty)
    )
    runConcurrently(threads = 8, iterations = 100) {
      var i = 0
      var mismatch: String = null
      while (mismatch == null && i < ips.length) {
        val name = lookupSymbol(ips(i))
        if (name != expected(i))
          mismatch = s"ip ${ips(i).toHexString}: '$name' != '${expected(i)}'"
        i += 1
      }
      mismatch
    }
  }

  private def lookupSymbol(ip: Long): String = {
    val length = 1024
    val buffer = stackalloc[Byte](length)
    buffer(0) = 0.toByte
    val offset = stackalloc[Long]()
    unwind.get_proc_name_by_ip(
      Intrinsics.castLongToRawSize(ip),
      buffer,
      Intrinsics.castIntToRawSize(length),
      toRawPtr(offset)
    )
    buffer(length - 1) = 0.toByte
    fromCString(buffer)
  }

  // body returns null on success or a failure description.
  private def runConcurrently(threads: Int, iterations: Int)(
      body: => String
  ): Unit = {
    val failures = new AtomicInteger
    val firstFailure = new java.util.concurrent.atomic.AtomicReference[String]
    val start = new java.util.concurrent.CountDownLatch(1)
    val workers = scala.Array.fill(threads) {
      new Thread(() => {
        start.await()
        var i = 0
        while (i < iterations) {
          val failure = body
          if (failure != null) {
            failures.incrementAndGet()
            firstFailure.compareAndSet(null, failure)
          }
          i += 1
        }
      })
    }
    workers.foreach(_.start())
    start.countDown()
    workers.foreach(_.join())
    assertEquals(s"first failure:\n${firstFailure.get()}", 0, failures.get())
  }

  @Test def backtraceOnMainThreadFinishes(): Unit = {
    // assumeFalse still links the calls. Windows has no dladdr or Itanium
    // _Unwind_*, so the calls themselves have to be link-time dead.
    assumeFalse("unwind backtrace is not available", isWindows)
    if (isWindows) ()
    else checkMainThread()
  }

  // Apple Silicon traps CNTD and autib171615, so the unwinder has to skip
  // them. Reaching either one here kills the test process with SIGILL.
  @Test def featureInstructionsDoNotRaiseSigill(): Unit = {
    assumeFalse("unwind probes are not available", isWindows)
    if (isWindows || target.arch != "aarch64") ()
    else checkFeatureProbes()
  }

  @Test def backtraceOnWorkerReachesThreadStart(): Unit = {
    assumeFalse("unwind backtrace is not available", isWindows)
    if (isWindows) ()
    else checkWorker()
  }

  private def checkFeatureProbes(): Unit = {
    val pc = UnwindBacktraceTestFFI.scalanative_arm64_unwind_pauth_lr_probe(
      0x1000L,
      0x2000L
    )
    // Without FEAT_PAuth_LR the link register is stored unchanged.
    assertEquals(0x1000L, pc)

    val vg = UnwindBacktraceTestFFI.scalanative_arm64_unwind_vg_probe()
    assertTrue(s"vector granule probe returned $vg", vg != 0L)
    if (isApple)
      assertEquals(1L, vg)
  }

  private def checkMainThread(): Unit = {
    val (status, frames, _) = UnwindBacktrace.walk()
    assertEquals(UnwindBacktrace.EndOfStack, status)
    assertTrue(s"expected at least one frame, got $frames", frames >= 1)
  }

  private def checkWorker(): Unit = {
    AssumesHelper.assumeMultithreadingIsEnabled()

    val status = new AtomicInteger(-1)
    val frames = new AtomicInteger
    val sawThreadStart = new AtomicInteger

    val worker = new Thread(() => {
      val (rc, n, saw) = UnwindBacktrace.walk()
      status.set(rc)
      frames.set(n)
      if (saw) sawThreadStart.set(1)
    })
    worker.start()
    worker.join()

    assertEquals(UnwindBacktrace.EndOfStack, status.get())
    assertTrue(
      s"worker backtrace returned ${frames.get()} frames",
      frames.get() >= 2
    )
    if (scala.scalanative.runtime.Platform.isApple())
      assertTrue(
        "worker backtrace did not reach pthread thread_start",
        sawThreadStart.get() == 1
      )
  }
}

object UnwindBacktrace {
  // _Unwind_Reason_Code._URC_END_OF_STACK, from the vendored libunwind.
  val EndOfStack = 5

  private type DlInfo = CStruct4[CString, Ptr[Byte], CString, Ptr[Byte]]
  private type WalkState = CStruct2[CInt, CInt]

  def walk(): (Int, Int, Boolean) = {
    val state = stackalloc[WalkState]()
    state._1 = 0
    state._2 = 0
    val status = UnwindBacktraceTestFFI._Unwind_Backtrace(
      CFuncPtr2.fromScalaFunction(onFrame),
      state.asInstanceOf[Ptr[Byte]]
    )
    (status.toInt, state._1.toInt, state._2 != 0)
  }

  def onFrame(context: Ptr[Byte], arg: Ptr[Byte]): CInt = {
    val state = arg.asInstanceOf[Ptr[WalkState]]
    state._1 = state._1 + 1

    val info = stackalloc[DlInfo]()
    val ip = UnwindBacktraceTestFFI._Unwind_GetIP(context)
    if (ip != null && UnwindBacktraceTestFFI.dladdr(
          ip,
          info.asInstanceOf[Ptr[Byte]]
        ) != 0)
      if (contains(info._3, c"thread_start"))
        state._2 = 1
    0 // _URC_NO_REASON: keep walking
  }

  private def contains(haystack: CString, needle: CString): Boolean = {
    if (haystack == null || needle == null) false
    else {
      var i = 0
      var found = false
      while (!found && haystack(i) != 0.toByte) {
        var j = 0
        var matched = true
        while (matched && needle(j) != 0.toByte) {
          if (haystack(i + j) != needle(j)) matched = false
          else j += 1
        }
        if (matched) found = true
        else i += 1
      }
      found
    }
  }
}
