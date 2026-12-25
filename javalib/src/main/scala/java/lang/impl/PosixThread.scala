package java.lang.impl

import java.nio.charset.StandardCharsets
import java.util.Arrays
import java.{lang => jl}

import scala.annotation._

import scala.scalanative.annotation._
import scala.scalanative.libc.stdatomic._
import scala.scalanative.libc.stdatomic.memory_order.memory_order_seq_cst
import scala.scalanative.meta.LinktimeInfo._
import scala.scalanative.posix.errno._
import scala.scalanative.posix.poll._
import scala.scalanative.posix.pthread._
import scala.scalanative.posix.sched._
import scala.scalanative.posix.schedOps._
import scala.scalanative.posix.sys.types._
import scala.scalanative.posix.time._
import scala.scalanative.posix.unistd._
import scala.scalanative.runtime.Intrinsics.classFieldRawPtr
import scala.scalanative.runtime._
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

private[java] class PosixThread(
    val thread: Thread,
    userDefinedStackSize: scala.Long,
    override protected val isExternalThread: Boolean = false
) extends NativeThread {
  import NativeThread._
  import PosixThread._

  override def companion: NativeThread.Companion = PosixThread

  override protected def threadId: scala.Long = thread.threadId()

  override def stackSize: scala.Int = NativeThread.calculateStackSize(
    userDefinedStackSize = userDefinedStackSize,
    osDefaultStackSize = PosixThread.defaultOSStackSize
  )

  private val _state = new scala.Array[scala.Byte](StateSize)

  private def stateAt[T](offset: Int): Ptr[T] =
    if (isMultithreadingEnabled) _state.at(offset).asInstanceOf[Ptr[T]]
    else null

  private val lock: Ptr[pthread_mutex_t] = stateAt(LockOffset)
  private val relativeCondition: Ptr[pthread_cond_t] = stateAt(ConditionsOffset)
  private val absoluteCondition: Ptr[pthread_cond_t] = stateAt(
    ConditionsOffset + pthread_cond_t_size.toInt
  )

  @volatile private[impl] var sleepInterruptEvent: CInt = UnsetEvent
  @volatile private var counter: Int = 0
  // index of currently used condition
  @volatile private var conditionIdx = ConditionUnset
  @volatile private var terminated = false
  // See UnparkGuard. Not private: classFieldRawPtr needs the field kept.
  @volatile private[impl] var unparkGuard: Int = 0

  if (isMultithreadingEnabled) {
    // Init locks/conditions before starting the thread
    var mutexReady, relativeReady = false
    try {
      checkStatus("mutex init") {
        pthread_mutex_init(lock, mutexAttr)
      }
      mutexReady = true
      checkStatus("relative time condition init") {
        pthread_cond_init(
          condition(ConditionRelativeIdx),
          conditionRelativeCondAttr
        )
      }
      relativeReady = true
      checkStatus("absolute time condition init") {
        pthread_cond_init(condition(ConditionAbsoluteIdx), null)
      }
    } catch {
      case ex: Throwable =>
        if (relativeReady) pthread_cond_destroy(condition(ConditionRelativeIdx))
        if (mutexReady) pthread_mutex_destroy(lock)
        throw ex
    }
  }

  private val handle: pthread_t =
    if (isMainThread || isExternalThread) pthread_self()
    else if (!isMultithreadingEnabled)
      throw new LinkageError(
        "Multithreading support disabled - cannot create new threads"
      )
    else {
      val id = stackalloc[pthread_t]()
      val attrs = stackalloc[Byte](pthread_attr_t_size)
        .asInstanceOf[Ptr[pthread_attr_t]]

      checkStatus("thread attrs init") {
        pthread_attr_init(attrs)
      }
      try {
        checkStatus("thread attrs - set detach") {
          pthread_attr_setdetachstate(attrs, PTHREAD_CREATE_DETACHED)
        }
        checkStatus("thread attrs - set stack size") {
          pthread_attr_setstacksize(attrs, stackSize.toUInt)
        }
        checkStatus("thread create") {
          GC.pthread_create(
            thread = id,
            attr = attrs,
            startroutine = NativeThread.threadRoutine,
            args = NativeThread.threadRoutineArgs(this)
          )
        }
        !id
      } finally if (attrs != null) pthread_attr_destroy(attrs)
    }

  override def onTermination(): Unit = {
    if (isMultithreadingEnabled) {
      terminated = true
      UnparkGuard.close(unparkGuardAtomic)
      pthread_cond_destroy(condition(0))
      pthread_cond_destroy(condition(1))
      pthread_mutex_destroy(lock)
    }
    super.onTermination()
  }

  override def setPriority(
      priority: CInt
  ): Unit = if (isMultithreadingEnabled) {
    // The handle is not valid after the thread exits. A host thread can exit
    // long before its onTermination.
    val guard = unparkGuardAtomic
    if ((!isHostThread || (NativeThread.currentNativeThread eq this)) &&
        UnparkGuard.tryEnter(guard))
      try {
        val schedParam = stackalloc[sched_param]()
        val policy = stackalloc[CInt]()
        if (0 == pthread_getschedparam(handle, policy, schedParam)) {
          schedParam.priority = priorityMapping(priority, !policy)
          pthread_setschedparam(handle, !policy, schedParam)
        }
      } finally UnparkGuard.exit(guard)
  }

  override protected def setOSThreadName(
      name: String,
      isCurrent: Boolean
  ): Unit = {
    val bytes = name.getBytes(StandardCharsets.UTF_8)
    val cName = Arrays.copyOf(bytes, bytes.length + 1)
    nativeThreadName.set(
      if (isCurrent) pthread_self() else handle,
      cName.at(0)
    )
  }

  override def interrupt(): Unit = if (isMultithreadingEnabled) {
    // for LockSupport.park
    this.unpark()
    // for Thread.sleep
    if (sleepInterruptEvent != UnsetEvent) {
      val eventSize = 8.toUInt
      val buf = stackalloc[Byte](eventSize)
      !buf = 1
      write(sleepInterruptEvent, buf, eventSize)
    }
  }

  protected def park(
      // BEWARE: Contract: ((time == 0) & !isAbsolute) means wait Infinite time
      time: Long, // if isAbsolute millis else nanos.
      isAbsolute: Boolean
  ): Unit = if (isMultithreadingEnabled) {
    // Only the owner thread parks. After onTermination destroyed the mutex,
    // monitor contention can still park here; Bionic aborts on that trylock.
    if (terminated) return
    // fast-path check, return if can skip parking
    if (counterAtomic.exchange(0) > 0) return
    // Avoid parking if there's an interrupt pending
    if (thread.isInterrupted()) return
    // Don't wait at all
    if (time < 0 || (isAbsolute && time == 0)) return
    // Raw: a Ptr argument would be boxed
    val absTime = Intrinsics.stackalloc[timespec]()
    if (time > 0) toAbsoluteTime(absTime, time, isAbsolute)
    val parkedState =
      if (time == 0) State.ParkedWaiting
      else State.ParkedWaitingTimed
    // Compensation may call unpark on this thread, so run it outside `lock`.
    val compensation = beginCarrierCompensation()
    val previousState = beginState(parkedState)
    try parkLocked(time, isAbsolute, absTime)
    finally {
      endState(previousState)
      endCarrierCompensation(compensation)
    }
  }

  private def parkLocked(
      time: Long,
      isAbsolute: Boolean,
      absTime: RawPtr
  ): Unit = {
    val relative = time == 0 || !isAbsolute
    val index =
      if (relative) ConditionRelativeIdx
      else ConditionAbsoluteIdx
    val waitCondition =
      if (relative) relativeCondition
      else absoluteCondition
    var previousCondition = ConditionUnset
    var waitStatus = 0
    var unlockStatus = 0
    // A box in unoptimized builds, made before the mutex is taken
    val deadline = fromRawPtr[timespec](absTime)

    // Interference with ongoing unpark
    if (pthread_mutex_trylock(lock) != 0) return

    // No managed allocations while holding the park mutex. Even an assert's
    // by-name message can allocate and synchronously run a GC callback which
    // unparks this thread, taking its Scala monitor before this mutex.
    try {
      if (counter > 0) { // no wait needed
        counter = 0
      } else {
        previousCondition = conditionIdx
        if (previousCondition == ConditionUnset) {
          conditionIdx = index
          if (time == 0)
            waitStatus = pthread_cond_wait(waitCondition, lock)
          else
            waitStatus = pthread_cond_timedwait(waitCondition, lock, deadline)
          conditionIdx = ConditionUnset
          counter = 0
        }
      }
    } finally {
      unlockStatus = pthread_mutex_unlock(lock)
      atomic_thread_fence(memory_order_seq_cst)
    }

    checkParkStatus(unlockStatus, "park, unlock")
    checkConditionIndex(previousCondition)
    checkParkStatus(
      waitStatus,
      if (time == 0) "park, wait" else "park, timed-wait",
      timeoutAllowed = if (isApple) true else time > 0
    )
  }

  override def unpark(): Unit = if (isMultithreadingEnabled) {
    val guard = unparkGuardAtomic
    if (!UnparkGuard.tryEnter(guard)) return
    val index =
      try withoutCarrierCompensation[Int](signalUnpark())
      finally UnparkGuard.exit(guard)
    checkConditionIndex(index, waitingAllowed = true)
  }

  // Returns the condition index seen under the park mutex.
  private def signalUnpark(): Int = {
    pthread_mutex_lock(lock)
    try {
      val s = counter
      counter = 1
      val index = conditionIdx
      if (s < 1 && index >= ConditionRelativeIdx && index <= ConditionAbsoluteIdx) {
        val waitCondition =
          if (index == ConditionRelativeIdx) relativeCondition
          else absoluteCondition
        // Keep this branch returning Unit; Scala 2 otherwise boxes the result.
        val _ = pthread_cond_signal(waitCondition)
      }
      index
    } finally {
      pthread_mutex_unlock(lock)
    }
  }

  // Strict arguments and deferred checks keep both closure creation and error
  // construction outside the pthread mutex regions.
  private def checkParkStatus(
      status: CInt,
      operation: String,
      timeoutAllowed: Boolean = false
  ): Unit =
    if (status != 0 && (!timeoutAllowed || status != ETIMEDOUT))
      throw new AssertionError(s"$operation: status=$status")

  private def checkConditionIndex(
      index: Int,
      waitingAllowed: Boolean = false
  ): Unit = {
    val valid =
      index == ConditionUnset ||
        (waitingAllowed && (index == ConditionRelativeIdx || index == ConditionAbsoluteIdx))
    if (!valid) throw new AssertionError(s"unexpected condition idx: $index")
  }

  override def sleep(millis: Long): Unit =
    if (isMultithreadingEnabled) sleepInterruptible(millis)
    else sleepNonInterruptible(millis, 0)

  private def sleepInterruptible(_millis: Long): Unit = {
    import scala.scalanative.posix.pollOps._

    var millis = _millis
    if (millis <= 0) return
    val deadline = System.currentTimeMillis() + millis

    type PipeFDs = CArray[CInt, Nat._2]
    val pipefd = stackalloc[PipeFDs](1)
    checkStatus("create sleep interrupt event") {
      pipe(pipefd.at(0))
    }
    this.sleepInterruptEvent = !pipefd.at(1)
    if (!thread.isInterrupted()) try {
      val fds = stackalloc[struct_pollfd]()
      fds.fd = !pipefd.at(0)
      fds.events = POLLIN.toShort

      try
        withState(State.ParkedWaitingTimed) {
          while (millis > 0) {
            poll(fds, 1.toUInt, (millis min Int.MaxValue).toInt)
            if (Thread.interrupted()) throw new InterruptedException()

            millis = deadline - System.currentTimeMillis()
          }
        }
      finally this.sleepInterruptEvent = UnsetEvent
    } finally {
      close(!pipefd.at(0))
      close(!pipefd.at(1))
    }
  }

  private def sleepNonInterruptible(
      millis: scala.Long,
      nanos: scala.Int
  ): Unit = {
    @tailrec def doSleep(requestedTime: Ptr[timespec]): Unit = {
      val remaining = stackalloc[timespec]()
      val status = nanosleep(requestedTime, remaining)
      if (!thread.isInterrupted()) {
        if (status == -1 && errno == EINTR)
          doSleep(remaining)
      }
    }

    val requestedTime = stackalloc[timespec]()
    fillTimespec(toRawPtr(requestedTime), millis, nanos)

    withState(State.ParkedWaitingTimed)(doSleep(requestedTime))
  }

  override def sleepNanos(nanos: Int): Unit = {
    val millis = nanos / NanosInMillisecond
    val remainingNanos = nanos % NanosInMillisecond
    if (millis > 0) sleepInterruptible(millis)
    if (!thread.isInterrupted() && remainingNanos > 0) {
      sleepNonInterruptible(0, nanos)
    }
  }

  @alwaysinline private def condition(idx: Int): Ptr[pthread_cond_t] =
    (idx: @switch) match {
      case 0 => relativeCondition
      case 1 => absoluteCondition
    }

  @alwaysinline private def counterAtomic = new AtomicInt(
    fromRawPtr(classFieldRawPtr(this, "counter"))
  )

  @alwaysinline private def unparkGuardAtomic = new AtomicInt(
    fromRawPtr(classFieldRawPtr(this, "unparkGuard"))
  )

  @inline private def priorityMapping(
      threadPriority: Int,
      schedulerPolicy: CInt
  ): Int = {

    // min and max priority usually defines behavior for SCHED_FIFO or
    // SCHED_RR. Other policies may ignore priority or require a special
    // value such as 0 or some constant. Such a constant may be outside
    // the valid range for priority. For example, NetBSD uses -1 for
    // NONE priority, and the same -1 is returned on error. However, in
    // the case of an error, these functions should also change errno.
    // So, use modified errno as a flag.

    errno = 0
    val minPriority = sched_get_priority_min(schedulerPolicy)
    val maxPriority = sched_get_priority_max(schedulerPolicy)
    assert(errno == 0, "Failed to resolve priority range")

    val priorityRange = maxPriority - minPriority
    val javaPriorityRange = Thread.MAX_PRIORITY - Thread.MIN_PRIORITY
    val priority =
      (((threadPriority - Thread.MIN_PRIORITY) * priorityRange) / javaPriorityRange) + minPriority
    assert(
      priority >= minPriority && priority <= maxPriority,
      "priority out of range"
    )
    priority
  }

  final val MillisInSecond = 1000L
  final val NanosInMillisecond = 1000000L
  final val NanosInSecond = 1000000000L

  // Monitors wait here while SizeCache may be initializing, so timespec fields
  // are accessed raw: boxing a CLong would read its null cache.
  @alwaysinline private def nanosField(ts: RawPtr): RawPtr =
    Intrinsics.elemRawPtr(ts, Intrinsics.sizeOf[CLong])

  private def storeTimespec(
      ts: RawPtr,
      seconds: Long,
      nanos: Long // pre-condition: in range [0, 2 * NanosInSecond)
  ) = {
    val carry = if (nanos >= NanosInSecond) 1L else 0L
    Intrinsics.storeRawSize(ts, Intrinsics.castLongToRawSize(seconds + carry))
    Intrinsics.storeRawSize(
      nanosField(ts),
      Intrinsics.castLongToRawSize(nanos - carry * NanosInSecond)
    )
  }

  private def fillTimespec(
      ts: RawPtr,
      millis: Long, // Only two callers; each guarantees >= 0
      nanos: Long // pre-condition: in range [0, NanosInSecond)
  ) = storeTimespec(
    ts,
    millis / MillisInSecond,
    (millis % MillisInSecond) * NanosInMillisecond + nanos
  )

  private def calculateRelativeTime(
      abstime: RawPtr,
      timeout: Long // nanos, full Long range, caller checked >= 0
  ) = {

    val seconds = timeout / NanosInSecond

    val clock =
      if (!PosixThread.usesClockMonotonicCondAttr) CLOCK_REALTIME
      else CLOCK_MONOTONIC
    val nowRaw = Intrinsics.stackalloc[timespec]()

    clock_gettime(clock, fromRawPtr(nowRaw))

    /* tv_sec may overflow and saturate given sufficient nanos and
     * 292,277,266,000 years or so from now.
     */

    val totalSeconds =
      Intrinsics.castRawSizeToLong(Intrinsics.loadRawSize(nowRaw)) + seconds
    val nowNanos =
      Intrinsics.castRawSizeToLong(Intrinsics.loadRawSize(nanosField(nowRaw)))

    storeTimespec(
      abstime,
      if (totalSeconds >= 0) totalSeconds
      else jl.Long.MAX_VALUE, // overflowed, so saturate
      nowNanos + (timeout % NanosInSecond)
    )
  }

  private def toAbsoluteTime(
      abstime: RawPtr,
      timeout: Long, // if isAbsolute millis else nanos. Caller checked >= 0.
      isAbsolute: Boolean
  ) = {
    if (isAbsolute) fillTimespec(abstime, timeout, 0)
    else calculateRelativeTime(abstime, timeout)
  }

}

private[lang] object PosixThread extends NativeThread.Companion {
  override type Impl = PosixThread

  private val _state = new scala.Array[scala.Byte](CompanionStateSize)
  private val conditionRelativeCondAttr =
    _state
      .at(ConditionRelativeAttrOffset)
      .asInstanceOf[Ptr[pthread_condattr_t]]
  private val mutexAttr =
    _state
      .at(MutexAttrOffset)
      .asInstanceOf[Ptr[pthread_mutexattr_t]]

  if (isMultithreadingEnabled) {
    checkStatus("relative-time conditions attrs init") {
      pthread_condattr_init(conditionRelativeCondAttr)
    }
    checkStatus("mutex attributes - init") {
      pthread_mutexattr_init(mutexAttr)
    }
    checkStatus("mutex attributes - set type") {
      pthread_mutexattr_settype(mutexAttr, PTHREAD_MUTEX_NORMAL)
    }
  }

  // MacOS does not define `pthread_condattr_setclock`, use realtime (default) clocks instead
  val usesClockMonotonicCondAttr =
    if (isApple || isFreeBSD) false
    else {
      if (isMultithreadingEnabled) {
        checkStatus("relative-time conditions attrs - set clock") {
          pthread_condattr_setclock(conditionRelativeCondAttr, CLOCK_MONOTONIC)
        }
      }
      true
    }

  @alwaysinline private def UnsetEvent = -1

  @alwaysinline def create(thread: Thread, stackSize: Long): PosixThread =
    new PosixThread(thread, stackSize)

  def adoptCurrentThread(thread: Thread): PosixThread =
    new PosixThread(thread, 0L, isExternalThread = true)

  // sched_yield() depresses the priority of the thread, in the simulators of
  // Apple platforms it costs a whole time slice (~10ms)
  @alwaysinline def yieldThread(): Unit =
    if (isAppleSimulator) mach.thread_switch(0.toUInt, 0, 0.toUInt)
    else sched_yield()

  @extern private object nativeThreadName {
    @name("scalanative_setNativeThreadName")
    def set(thread: pthread_t, name: CString): Unit = extern
  }

  @extern private object mach {
    // thread_switch(MACH_PORT_NULL, SWITCH_OPTION_NONE, 0)
    @blocking
    def thread_switch(
        thread: CUnsignedInt,
        option: CInt,
        time: CUnsignedInt
    ): CInt = extern
  }

  override lazy val defaultOSStackSize: Long = {
    if (!isMultithreadingEnabled) 0L
    else {
      val attrs = stackalloc[Byte](pthread_attr_t_size)
        .asInstanceOf[Ptr[pthread_attr_t]]
      pthread_attr_init(attrs)
      val stackSize = stackalloc[CSize]()
      pthread_attr_getstacksize(attrs, stackSize)
      (!stackSize).toLong
    }
  }

  // PosixThread class state
  @alwaysinline private def LockOffset = 0
  @alwaysinline private def ConditionsOffset = pthread_mutex_t_size.toInt
  private final val ConditionUnset = -1
  private final val ConditionRelativeIdx = 0
  private final val ConditionAbsoluteIdx = 1
  private def StateSize =
    (pthread_mutex_t_size + pthread_cond_t_size * 2.toUInt).toInt

  // PosixThread companion class state
  @alwaysinline private def ConditionRelativeAttrOffset = 0
  @alwaysinline private def MutexAttrOffset = pthread_condattr_t_size.toInt
  def CompanionStateSize =
    (pthread_condattr_t_size + pthread_mutexattr_t_size).toInt

  @alwaysinline private def checkStatus(
      label: => String,
      expectedStatus: CInt = 0
  )(status: CInt) = {
    if (status != expectedStatus)
      throw new RuntimeException(
        s"Cannot initialize thread: $label, status=$status"
      )
  }
}
