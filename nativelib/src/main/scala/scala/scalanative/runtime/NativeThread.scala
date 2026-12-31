package scala.scalanative
package runtime

import java.util.concurrent.ConcurrentHashMap
import java.{lang => jl, util => ju}

import scala.annotation.nowarn

import scala.scalanative.annotation.alwaysinline
import scala.scalanative.concurrent.NativeExecutionContext
import scala.scalanative.concurrent.atomic._
import scala.scalanative.meta.LinktimeInfo.{
  isLinux, isMultithreadingEnabled, isWindows
}
import scala.scalanative.runtime.GC.{ThreadRoutineArg, ThreadStartRoutine}
import scala.scalanative.runtime.Intrinsics._
import scala.scalanative.unsafe._

trait NativeThread {
  import NativeThread._

  val thread: Thread

  def stackSize: Int
  def companion: NativeThread.Companion
  protected def isExternalThread: Boolean = false

  /** The OS thread belongs to the host, which can end it at any time. */
  protected final def isHostThread: scala.Boolean =
    isExternalThread || (isLibrary && isMainThread)

  /** Overridden with the final `Thread.threadId()`, which nativelib cannot use:
   *  it also compiles with JDKs older than 19. `getId` can be overridden.
   */
  @nowarn // Thread.getId is deprecated since JDK 19
  protected def threadId: scala.Long = thread.getId()

  /** The identifier the operating system gives to the thread that runs this
   *  one, 0 until it starts. Debuggers list threads by it, which is how
   *  ScalaNativeLLDBFormatter.py tells which Java thread each of them is.
   */
  @volatile private[runtime] var osThreadId: scala.Long = 0L

  private[runtime] var isFillingStackTrace: scala.Boolean = false

  /** GC handle of this thread while it runs, else 0. */
  @volatile private var _gcThreadHandle: scala.Long = 0L
  def gcThreadHandle: scala.Long = _gcThreadHandle
  private[runtime] def bindGCThreadHandle(): Unit =
    _gcThreadHandle = castRawPtrToLong(GC.getCurrentThreadHandle())
  private[runtime] def unbindGCThreadHandle(): Unit = _gcThreadHandle = 0L
  private[runtime] var carrierCompensationSuppressed: scala.Boolean = false

  /** Disable compensation on the caller while runtime locks are held. This
   *  avoids lock cycles when compensation unparks another carrier.
   */
  @alwaysinline
  protected final def withoutCarrierCompensation[T](body: => T): T = {
    val caller = NativeThread.currentNativeThread
    if (caller == null) body
    else {
      val previous = caller.carrierCompensationSuppressed
      caller.carrierCompensationSuppressed = true
      try body
      finally caller.carrierCompensationSuppressed = previous
    }
  }

  /** Start compensation before entering a blocking region whose runtime locks
   *  must not be held when compensation runs. Suppress nested compensation and
   *  finish with `endCarrierCompensation` only after the region has released
   *  its locks. Called by this thread; not a by-name wrapper, whose closure a
   *  park would allocate.
   */
  @alwaysinline
  protected final def beginCarrierCompensation(): CarrierCompensation =
    if (carrierCompensationSuppressed) CarrierCompensation.Nested
    else {
      val started = Blocker.begin()
      carrierCompensationSuppressed = true
      if (started) CarrierCompensation.Started
      else CarrierCompensation.NotStarted
    }

  @alwaysinline protected final def endCarrierCompensation(
      compensation: CarrierCompensation
  ): Unit =
    if (compensation != CarrierCompensation.Nested) {
      carrierCompensationSuppressed = false
      Blocker.end(compensation == CarrierCompensation.Started)
    }

  /** Lightweight locks held by this platform thread; a mounted virtual thread
   *  uses its own.
   */
  private[runtime] val lockStack: monitor.LockStack =
    if (isMultithreadingEnabled) new monitor.LockStack
    else null

  @volatile private var _state: State = State.New
  def state: State = _state
  protected[runtime] def state_=(newState: State): Unit = _state match {
    case State.Terminated => ()
    case _                => _state = newState
  }

  /** Runs `body` in `newState`, then restores the previous state. Nested
   *  monitor enters, parks and sleeps must not clear `WaitingOnMonitorEnter`,
   *  so it is kept while `body` runs. `body` must not unmount a virtual thread:
   *  the state is restored on this carrier.
   */
  @alwaysinline
  protected[runtime] final def withState[T](newState: State)(body: => T): T = {
    val previous = beginState(newState)
    try body
    finally endState(previous)
  }

  /** `withState` without a closure, ended by `endState`. */
  @alwaysinline protected final def beginState(newState: State): State = {
    val previous = _state
    if (previous ne State.WaitingOnMonitorEnter) state = newState
    previous
  }

  @alwaysinline protected final def endState(previous: State): Unit =
    state = previous

  if (isMainThread) {
    TLS.assignCurrentThread(thread, this)
    osThreadId = TLS.currentOSThreadId()
    state = State.Running
    bindGCThreadHandle()
  } else if (isMultithreadingEnabled) {
    if (!isExternalThread) Registry.add(this)
  }

  protected def park(time: Long, isAbsolute: Boolean): Unit

  /** Must not enter any monitor: monitor exit unparks its successor, so a
   *  monitor taken here recurses through each contended successor in turn.
   */
  def unpark(): Unit
  def sleep(millis: Long): Unit
  def sleepNanos(nanos: Int): Unit
  def interrupt(): Unit
  def setPriority(priority: CInt): Unit

  /** Names the OS thread, best effort. Unless called by this thread, the caller
   *  holds the monitor of `thread`, which keeps the OS thread from exiting.
   */
  final def setName(name: String): Unit = {
    val isCurrent = NativeThread.currentNativeThread eq this
    // The main thread has no handle on Windows, and names the process on Linux
    def canBeNamed =
      if (isLinux) !isMainThread
      else isCurrent || !isMainThread
    // External threads belong to the host
    if (!isExternalThread && (state ne State.Terminated) && canBeNamed)
      trySetOSThreadName(name, isCurrent)
  }

  /** Called by this thread when it starts. Must not run user code, e.g.
   *  `Thread.getId`, nor take the monitor of `thread`: the caller of
   *  `Thread.start` can hold it and wait for this thread.
   */
  private[runtime] final def setInitialName(): Unit = {
    var name: String = null
    // Repeated if Thread.setName, which sets the field first, ran meanwhile
    while (name ne thread.getName()) {
      name = thread.getName()
      trySetOSThreadName(name, isCurrent = true)
    }
  }

  @nowarn("msg=Catching Throwable")
  private def trySetOSThreadName(name: String, isCurrent: Boolean): Unit =
    try setOSThreadName(name, isCurrent)
    catch { case _: jl.Throwable => () }

  protected def setOSThreadName(name: String, isCurrent: Boolean): Unit = ()

  @alwaysinline
  final def park(): Unit =
    if (isMultithreadingEnabled) park(0, isAbsolute = false)
    else NativeExecutionContext.queueInternal.helpComplete()

  // Without multithreading, parking runs queued tasks. No `Duration` here:
  // initializing it reaches regular expressions and `BigDecimal`.
  @alwaysinline
  final def parkNanos(nanos: Long): Unit = if (nanos > 0) {
    if (isMultithreadingEnabled) park(nanos, isAbsolute = false)
    else NativeExecutionContext.queueInternal.stealWorkNanos(nanos)
  }

  @alwaysinline
  final def parkUntil(deadlineEpoch: scala.Long): Unit =
    if (isMultithreadingEnabled) park(deadlineEpoch, isAbsolute = true)
    else {
      val now = System.currentTimeMillis()
      if (deadlineEpoch > now)
        NativeExecutionContext.queueInternal.stealWorkMillis(
          (deadlineEpoch - now).min(MaxDurationMillis)
        )
    }

  @alwaysinline
  protected final def isMainThread = threadId == MainThreadId

  protected def onTermination(): Unit = if (isMultithreadingEnabled) {
    state = NativeThread.State.Terminated
    Registry.remove(this)
    MainThreadShutdownContext.onThreadFinished(this.thread)
  }
}

private object ThreadStackSize {
  final val Minimal = 64 * 1024
  final val JVMDefault = 1024 * 1024 // 1MB is JVM default

  // Additional stack size to compenstate memory for internals
  private def extraThreadStackSize: Long = StackOverflowGuards.size

  private val overrideDefaultThreadSize: Option[Long] = {
    System.getenv("SCALANATIVE_THREAD_STACK_SIZE") match {
      case null    => None
      case default =>
        val numberPart = default.takeWhile(_.isDigit)
        val multiplier = default.stripPrefix(numberPart).toLowerCase() match {
          case ""         => 1
          case "k" | "kb" => 1024
          case "m" | "mb" => 1024 * 1024
          case other      =>
            System.err.println(
              s"Invalid setting for SCALANATIVE_THREAD_SIZE env variable would be ignored: $other"
            )
            -1
        }
        if (multiplier > 0) Some(numberPart.toLong * multiplier)
        else None
    }
  }

  def resolve(userDefinedStackSize: Long, osDefaultStackSize: Long): Int = {
    val requiredSize = extraThreadStackSize + {
      if (userDefinedStackSize > 0)
        Math.max(userDefinedStackSize, ThreadStackSize.Minimal)
      else
        overrideDefaultThreadSize.getOrElse {
          Math.max(JVMDefault, osDefaultStackSize)
        }
    }
    // stack size for thread might need to be page size aligned
    val pageSize = Platform.pageSize
    val pageAlignedSize =
      if (requiredSize % pageSize == 0) requiredSize
      else (requiredSize + pageSize - 1) / pageSize * pageSize
    assert(pageAlignedSize <= Int.MaxValue, "Size of stack size > Int.MaxValue")
    pageAlignedSize.toInt
  }
}

object NativeThread {

  /** What `beginCarrierCompensation` did, undone by `endCarrierCompensation`.
   */
  type CarrierCompensation = Int
  object CarrierCompensation {

    /** Inside a region that suppressed compensation, which also ends it. */
    final val Nested = -1

    /** Suppressed from here on; no carrier was compensated. */
    final val NotStarted = 0

    /** Suppressed from here on, after compensating the carrier. */
    final val Started = 1
  }

  private def MainThreadId = 0L

  // Set before any other thread starts
  private[runtime] var isLibrary: scala.Boolean = false

  private final val MaxDurationMillis = Long.MaxValue / 1000000L

  def calculateStackSize(
      userDefinedStackSize: Long,
      osDefaultStackSize: Long
  ): Int = ThreadStackSize.resolve(userDefinedStackSize, osDefaultStackSize)

  trait Companion {
    type Impl <: NativeThread
    def create(thread: Thread, stackSize: Long): Impl
    def yieldThread(): Unit
    def currentNativeThread(): Impl = NativeThread.currentNativeThread
      .asInstanceOf[Impl]
    def defaultOSStackSize: Long
  }

  sealed trait State
  object State {
    case object New extends State
    case object Running extends State
    case object Waiting extends State
    case object WaitingWithTimeout extends State
    case object WaitingOnMonitorEnter extends State
    sealed trait Parked extends State
    case object ParkedWaiting extends Parked
    case object ParkedWaitingTimed extends Parked
    case object Terminated extends State
  }

  @alwaysinline def currentThread: Thread = TLS.currentThread
  @alwaysinline def setCurrentThread(thread: Thread): Unit = {
    TLS.assignCurrentThread(thread, currentNativeThread)
  }
  @alwaysinline def currentNativeThread: NativeThread = TLS.currentNativeThread

  /** True inside a Scala callback entered from native code; a VT must not
   *  unmount there.
   */
  @alwaysinline def isInsideNativeCallback: Boolean =
    isMultithreadingEnabled && TLS.inManagedScope() != 0

  // Adoption is called only after the C attachment layer has admitted the
  // current OS thread. It creates no OS worker and installs no stack guards.
  def bindExternalThread(nativeThread: NativeThread): Unit = {
    TLS.assignCurrentThread(nativeThread.thread, nativeThread)
    nativeThread.osThreadId = TLS.currentOSThreadId()
    nativeThread.state = State.Running
    nativeThread.bindGCThreadHandle()
    if (isMultithreadingEnabled) Registry.add(nativeThread)
  }

  /** Publish a unique Java Thread in TLS before its NativeThread exists.
   *
   *  External adopters otherwise fall back to MainThread for
   *  `Thread.currentThread`, so concurrent thin-monitor ownership would
   *  collide. Pair with [[clearProvisionalExternalThread]] if adoption fails
   *  before [[bindExternalThread]].
   */
  def bindProvisionalExternalThread(thread: Thread): Unit =
    TLS.assignCurrentThread(thread, null)

  def clearProvisionalExternalThread(): Unit =
    TLS.assignCurrentThread(null, null)

  @nowarn("msg=Catching Throwable")
  def releaseExternalThread(nativeThread: NativeThread): Int =
    try {
      val thread = nativeThread.thread
      nativeThread.unbindGCThreadHandle()
      thread.synchronized {
        nativeThread.onTermination()
        nativeThread.state = State.Terminated
        thread.notifyAll()
      }
      0
    } catch {
      case _: jl.Throwable => 1
    }

  def onSpinWait(): Unit = LLVMIntrinsics.`llvm.donothing`

  /** Always false without multithreading, where monitors are elided. */
  @inline def holdsLock(obj: Object): Boolean = {
    if (obj == null) throwNullPointer()
    if (isMultithreadingEnabled)
      getMonitor(obj.asInstanceOf[_Object]).isLockedBy(currentThread)
    else false
  }

  def threadRoutineArgs(thread: NativeThread): ThreadRoutineArg = thread

  object Registry {
    // Replace with ConcurrentHashMap when thread-safe
    private val _aliveThreads = new ConcurrentHashMap[Long, NativeThread]

    private[NativeThread] def add(thread: NativeThread): Unit =
      _aliveThreads.put(thread.threadId, thread)

    private[NativeThread] def remove(thread: NativeThread): Unit = {
      _aliveThreads.remove(thread.threadId)
    }

    /** Returns `Some` when a thread with the given id is present in the
     *  registry and `None` otherwise.
     *
     *  @param id
     *    the id of the thread to find
     */
    def getById(id: Long): Option[NativeThread] =
      Option(_aliveThreads.get(id))

    /** Like [[getById]], without allocating an Option */
    def getByIdOrNull(id: Long): NativeThread = _aliveThreads.get(id)

    def aliveThreadsCount: Int = {
      _aliveThreads.size
    }

    @nowarn
    def aliveThreadsIterator: java.util.Iterator[NativeThread] = {
      _aliveThreads.values.iterator
    }

    @nowarn
    def aliveThreads: Iterable[NativeThread] = {
      import scala.collection.JavaConverters._
      _aliveThreads.values.asScala
    }
  }

  def threadRoutine: ThreadStartRoutine = NativeThreadStart.fn()

  /** `GC.pthread_create` of the thread routine, with signals blocked in the new
   *  thread until it is set up. Not available on Windows.
   */
  def createPosixThread(
      thread: Ptr[CUnsignedLongInt],
      attr: Ptr[CUnsignedLongLong],
      nativeThread: NativeThread
  ): CInt = NativeThreadStart.create(thread, attr, nativeThread)

  @extern
  private[scalanative] object NativeThreadStart {
    @name("scalanative_NativeThread_start_fn")
    def fn(): ThreadStartRoutine = extern

    @name("scalanative_NativeThread_create")
    def create(
        thread: Ptr[CUnsignedLongInt],
        attr: Ptr[CUnsignedLongLong],
        nativeThread: NativeThread
    ): CInt = extern

    @name("scalanative_NativeThread_restoreSignals")
    def restoreSignals(): Unit = extern
  }

  @noinline
  @exported("scalanative_NativeThread_start")
  @nowarn("msg=Catching Throwable")
  private[runtime] def threadEntryPoint(nativeThread: NativeThread): RawPtr = {
    import nativeThread.thread
    val stackBottom = Intrinsics.stackalloc[Int]()
    TLS.assignCurrentThread(thread, nativeThread)
    nativeThread.osThreadId = TLS.currentOSThreadId()
    TLS.setupCurrentThreadInfo(
      stackBottom = stackBottom,
      stackSize = nativeThread.stackSize,
      isMainThread = false
    )
    StackOverflowGuards.setup(isMainThread = false)
    nativeThread.bindGCThreadHandle()

    nativeThread.state = State.Running
    Fence.thread()
    TLS.currentThreadInfo().isInitialized = true
    try {
      if (isMultithreadingEnabled && !isWindows)
        NativeThreadStart.restoreSignals()
      // Ensure Java Thread already assigned the Native Thread instance
      // Otherwise park/unpark events might be lost
      while (thread.getState() == Thread.State.NEW) onSpinWait()
      nativeThread.setInitialName()
      thread.run()
    } catch {
      case ex: jl.Throwable =>
        val handler = thread.getUncaughtExceptionHandler() match {
          case null    => Thread.getDefaultUncaughtExceptionHandler()
          case handler => handler
        }
        if (handler != null)
          executeUncaughtExceptionHandler(handler, thread, ex)
    } finally {
      TLS.currentThreadInfo().isInitialized = false
      nativeThread.unbindGCThreadHandle()
      thread.synchronized {
        try nativeThread.onTermination()
        catch { case ex: jl.Throwable => () }
        nativeThread.state = NativeThread.State.Terminated
        thread.notifyAll()
      }
      StackOverflowGuards.close()
    }
    null
  }
  @extern
  private[scalanative] object TLS {
    @name("scalanative_assignCurrentThread")
    def assignCurrentThread(
        thread: Thread,
        nativeThread: NativeThread
    ): Unit = extern

    @name("scalanative_currentNativeThread")
    def currentNativeThread: NativeThread = extern

    @name("scalanative_currentThread")
    def currentThread: Thread = extern

    @name("scalanative_currentOSThreadId")
    def currentOSThreadId(): scala.Long = extern

    /** The lock stack of the current thread, null until a monitor operation
     *  resolves it after a change of the current thread.
     */
    @name("scalanative_currentLockStack")
    def currentLockStack: monitor.LockStack = extern

    @name("scalanative_setCurrentLockStack")
    def setCurrentLockStack(lockStack: monitor.LockStack): Unit = extern

    @name("scalanative_setupCurrentThreadInfo")
    def setupCurrentThreadInfo(
        stackBottom: RawPtr,
        stackSize: Int, // ignored if main thread
        isMainThread: Boolean
    ): Unit = extern

    @name("scalanative_in_managed_scope")
    def inManagedScope(): Int = extern

    @name("scalanative_currentThreadInfo")
    private[runtime] def currentThreadInfo(): Ptr[ThreadInfo] = extern
  }

  /** Common prefix of the C `ThreadInfo` in `nativeThreadTLS.h`. Field order
   *  must match that struct. The platform-specific tail is omitted.
   */
  private[runtime] type ThreadInfo = CStruct7[
    CSize, // stackSize
    CSize, // maxStackSize
    Ptr[Byte], // stackTop
    Ptr[Byte], // stackBottom
    Ptr[Byte], // stackGuardPage
    CBool, // isMainThread
    CBool // isInitialized
  ]

  private[runtime] implicit class ThreadInfoOps(val ptr: Ptr[ThreadInfo])
      extends AnyVal {
    def stackSize: CSize = ptr._1
    def maxStackSize: CSize = ptr._2
    def stackTop: Ptr[Byte] = ptr._3
    def stackBottom: Ptr[Byte] = ptr._4
    def stackGuardPage: Ptr[Byte] = ptr._5
    def isMainThread: Boolean = ptr._6
    def isInitialized: Boolean = ptr._7
    def isInitialized_=(value: Boolean): Unit = ptr._7 = value
  }

}
