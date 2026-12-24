package java.lang.impl

import java.util.Arrays
import java.util.concurrent.TimeUnit

import scala.annotation.{switch, tailrec}

import scala.scalanative.annotation._
import scala.scalanative.libc.stdatomic._
import scala.scalanative.meta.LinktimeInfo.isMultithreadingEnabled
import scala.scalanative.runtime.Intrinsics.classFieldRawPtr
import scala.scalanative.runtime._
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows.HandleApi._
import scala.scalanative.windows.ProcessThreadsApi._
import scala.scalanative.windows.ProcessThreadsApiExt._
import scala.scalanative.windows.SynchApi._
import scala.scalanative.windows.SynchApiExt._
import scala.scalanative.windows.SysInfoApi._
import scala.scalanative.windows.WinBaseApi._
import scala.scalanative.windows.{FALSE, TRUE}

private[java] class WindowsThread(
    val thread: Thread,
    val userDefinedStackSize: scala.Long,
    override protected val isExternalThread: Boolean = false
) extends NativeThread {
  import NativeThread._
  import WindowsThread._

  override def companion: NativeThread.Companion = WindowsThread
  override val stackSize: Int =
    NativeThread.calculateStackSize(
      userDefinedStackSize = userDefinedStackSize,
      WindowsThread.defaultOSStackSize
    )

  private val parkEvent: Handle = checkedHandle("create park event") {
    CreateEventW(
      eventAttributes = null,
      manualReset = TRUE,
      initialState = FALSE,
      name = null
    )
  }

  private val sleepEvent: Handle =
    try
      checkedHandle("create sleep interrupt event") {
        CreateEventW(
          eventAttributes = null,
          manualReset = FALSE,
          initialState = FALSE,
          name = null
        )
      }
    catch {
      case ex: Throwable =>
        CloseHandle(parkEvent)
        throw ex
    }

  // null before Windows 10 1803
  private lazy val waitTimer: Handle = CreateWaitableTimerExW(
    timerAttributes = null,
    timerName = null,
    flags = CREATE_WAITABLE_TIMER_HIGH_RESOLUTION,
    desiredAccess = TIMER_ALL_ACCESS
  )

  @volatile private var terminated = false
  // See UnparkGuard. Not private: classFieldRawPtr needs the field kept.
  @volatile private[impl] var unparkGuard: Int = 0

  private val handle: Handle = try {
    if (isMainThread) 0.toPtr // main thread
    else if (isExternalThread) {
      val duplicated = stackalloc[Handle]()
      if (!DuplicateHandle(
            GetCurrentProcess(),
            GetCurrentThread(),
            GetCurrentProcess(),
            duplicated,
            0.toUInt,
            FALSE,
            DuplicateSameAccess.toUInt
          ))
        throw new RuntimeException("Cannot adopt native thread handle")
      !duplicated
    } else if (!isMultithreadingEnabled) {
      throw new LinkageError(
        "Multithreading support disabled - cannot create new threads"
      )
    } else
      checkedHandle("create thread") {
        GC.CreateThread(
          threadAttributes = null,
          stackSize = stackSize.toUSize,
          startRoutine = NativeThread.threadRoutine,
          routineArg = NativeThread.threadRoutineArgs(this),
          creationFlags = STACK_SIZE_PARAM_IS_A_RESERVATION, // Run immediately,
          threadId = null
        )
      }
  } catch {
    case ex: Throwable =>
      CloseHandle(parkEvent)
      CloseHandle(sleepEvent)
      throw ex
  }

  override protected def onTermination() = {
    if (if (isMultithreadingEnabled) true else isExternalThread) {
      this.synchronized {
        terminated = true
        UnparkGuard.close(unparkGuardAtomic)
        CloseHandle(parkEvent)
        CloseHandle(sleepEvent)
        if (waitTimer != null) CloseHandle(waitTimer)
        if (!isMainThread) CloseHandle(handle)
      }
    }
    super.onTermination()
  }

  override def setPriority(
      priority: CInt
  ): Unit = if (isMultithreadingEnabled) {
    this.synchronized {
      if (terminated) return
      SetThreadPriority(handle, priorityMapping(priority))
    }
  }

  override def setName(name: String): Unit = {
    val isCurrent = companion.currentNativeThread() eq this
    if (!isExternalThread && !terminated && (isCurrent || !isMainThread)) {
      val chars = Arrays.copyOf(name.toCharArray(), name.length() + 1)
      nativeThreadName.set(
        if (isCurrent) GetCurrentThread() else handle,
        chars.at(0)
      )
    }
  }

  // java.lang.Thread priority to OS priority mapping
  private def priorityMapping(threadPriority: Int): Int =
    (threadPriority: @switch) match {
      case 0     => THREAD_PRIORITY_IDLE
      case 1 | 2 => THREAD_PRIORITY_LOWEST
      case 3 | 4 => THREAD_PRIORITY_BELOW_NORMAL
      case 5     => THREAD_PRIORITY_NORMAL
      case 6 | 7 => THREAD_PRIORITY_ABOVE_NORMAL
      case 8 | 9 => THREAD_PRIORITY_HIGHEST
      case 10    => THREAD_PRIORITY_TIME_CRITICAL
      case _     =>
        throw new IllegalArgumentException("Not a valid java thread priority")
    }

  override def interrupt(): Unit = if (isMultithreadingEnabled) {
    this.synchronized {
      if (terminated) return
      // For JSR-166 / LockSupport
      SetEvent(parkEvent)
      // For Sleep
      SetEvent(sleepEvent)
    }
  }

  override protected def park(
      time: Long,
      isAbsolute: Boolean
  ): Unit = if (isMultithreadingEnabled) {
    // parkEvent is closed in onTermination. Its handle value can be reused.
    if (terminated) return
    if (time < 0) return
    val untimed = time == 0 && !isAbsolute
    val nanos =
      if (!isAbsolute) time
      else {
        val relTime = time - System.currentTimeMillis()
        if (relTime <= 0) return
        TimeUnit.MILLISECONDS.toNanos(relTime)
      }

    if (thread.isInterrupted() ||
        withoutCarrierCompensation(
          WaitForSingleObject(parkEvent, 0.toUInt)
        ) == WAIT_OBJECT_0)
      ResetEvent(parkEvent)
    else {
      val parkedState =
        if (untimed) State.ParkedWaiting else State.ParkedWaitingTimed
      // Compensate once per park, not per wait.
      val compensation = beginCarrierCompensation()
      val previousState = beginState(parkedState)
      try {
        if (untimed) WaitForSingleObject(parkEvent, Infinite)
        else waitNanos(parkEvent, nanos)
        ResetEvent(parkEvent)
      } finally {
        endState(previousState)
        endCarrierCompensation(compensation)
      }
    }
  }

  private def waitNanos(event: Handle, nanos: Long): Unit = {
    val timer = if (terminated) null else waitTimer
    val dueTime = stackalloc[CLongLong]()
    // Negative due time is relative, in 100 ns units
    !dueTime = -Math.ceilDiv(nanos, 100L)
    val armed =
      timer != null && SetWaitableTimer(timer, dueTime, 0, null, null, 0) != 0
    if (!armed) {
      val millis = Math.ceilDiv(nanos, NanosInMillisecond)
      WaitForSingleObject(event, waitMillis(millis))
    } else {
      val handles = stackalloc[Handle](2)
      handles(0) = event
      handles(1) = timer
      val status = WaitForMultipleObjects(2.toUInt, handles, 0, Infinite)
      if (status != WAIT_OBJECT_0 + 1.toUInt) CancelWaitableTimer(timer)
    }
  }

  @inline override def unpark(): Unit = if (isMultithreadingEnabled) {
    val guard = unparkGuardAtomic
    if (!UnparkGuard.tryEnter(guard)) return
    try withoutCarrierCompensation[Unit](SetEvent(parkEvent))
    finally UnparkGuard.exit(guard)
  }

  @alwaysinline private def unparkGuardAtomic = new AtomicInt(
    fromRawPtr(classFieldRawPtr(this, "unparkGuard"))
  )

  override def sleep(millis: scala.Long): Unit =
    sleepFor(TimeUnit.MILLISECONDS.toNanos(millis))

  override def sleepNanos(nanos: Int): Unit =
    if (nanos >= SpinThresholdNanos) sleepFor(nanos)
    else {
      val deadline = System.nanoTime() + nanos
      withState(State.ParkedWaitingTimed) {
        while (!thread.isInterrupted() && System.nanoTime() - deadline < 0) {
          if (!SwitchToThread()) Thread.onSpinWait()
        }
      }
    }

  private def sleepFor(nanos: scala.Long): Unit = {
    // Wraps for huge sleeps, the difference stays correct
    val deadline = System.nanoTime() + nanos
    @inline @tailrec def loop(remaining: Long): Unit =
      if (!thread.isInterrupted() && remaining > 0L) {
        waitNanos(sleepEvent, remaining)
        loop(deadline - System.nanoTime())
      }

    withState(State.ParkedWaitingTimed)(loop(remaining = nanos))
    ResetEvent(sleepEvent)
  }
}

object WindowsThread extends NativeThread.Companion {
  override type Impl = WindowsThread

  @alwaysinline
  def create(thread: Thread, stackSize: Long) =
    new WindowsThread(thread, stackSize)

  def adoptCurrentThread(thread: Thread): WindowsThread =
    new WindowsThread(thread, 0L, isExternalThread = true)

  @extern private object nativeThreadName {
    @name("scalanative_setNativeThreadName")
    def set(thread: Handle, name: Ptr[Char]): Unit = extern
  }

  @alwaysinline
  override def yieldThread(): Unit = SwitchToThread()

  override lazy val defaultOSStackSize: Long = {
    if (!isMultithreadingEnabled) 0L
    else {
      import scala.scalanative.windows.SysInfoApiOps.SystemInfoOps
      val sysInfo = stackalloc[SystemInfo]()
      GetSystemInfo(sysInfo)
      sysInfo.allocationGranularity.toLong
    }
  }

  // Adoption has no identity yet and cannot wait for Scala module initialization.
  private final val DuplicateSameAccess = 0x00000002

  @alwaysinline private def NanosInMillisecond = 1000000

  // Longest finite wait, INFINITE (0xFFFFFFFF) never times out
  @alwaysinline private def MaxWaitMillis = 0xfffffffeL

  // Monitor backoff (up to 128 us) spins, a timer wait is coarser
  @alwaysinline private def SpinThresholdNanos = 200000

  /** Saturates instead of truncating to the low 32 bits */
  @alwaysinline private def waitMillis(millis: Long): UInt =
    if (millis >= MaxWaitMillis) MaxWaitMillis.toUInt else millis.toUInt

  private def checkedHandle(label: => String)(handle: Handle): Handle = {
    if (handle == null)
      throw new RuntimeException(s"Failed to start thread: $label")
    handle
  }
}
