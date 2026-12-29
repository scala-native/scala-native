package scala.scalanative

import java.util.concurrent.locks.LockSupport
import java.{lang => jl}

import scala.annotation.nowarn

import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.meta.LinktimeInfo.isMultithreadingEnabled
import scalanative.annotation.alwaysinline
import scalanative.runtime.Intrinsics._
import scalanative.runtime.ffi.stdatomic.{atomic_thread_fence, memory_order}
import scalanative.runtime.monitor._
import scalanative.unsafe._
import scalanative.unsigned.USize

package object runtime {
  import NativeThread.ThreadInfoOps
  def filename = ExecInfo.filename
  def startTime: Long = ExecInfo.startTime
  def uptime: Long = System.currentTimeMillis() - startTime

  /** Used as a stub right hand of intrinsified methods. */
  @noinline private[scalanative] def intrinsic: Nothing = throwUndefined()

  // Called statically by the compiler, do not modify!
  /** Enter monitor of given object, throws NullPointerException for null. */
  @alwaysinline
  private[runtime] def enterMonitor(obj: _Object): Unit = {
    // Needed also without multithreading. The optimizer removes the check for
    // receivers known to be non-null.
    if (obj == null) throwNullPointer()
    if (isMultithreadingEnabled) {
      getMonitor(obj).enter(obj)
    }
  }

  // Called statically by the compiler, do not modify!
  /** Enter monitor of given object. */
  @alwaysinline
  private[runtime] def exitMonitor(obj: _Object): Unit =
    if (isMultithreadingEnabled) {
      getMonitor(obj).exit(obj)
    }

  /** Get monitor for given object. */
  @alwaysinline
  def getMonitor(obj: _Object) = {
    if (isMultithreadingEnabled)
      new BasicMonitor(LockWord.ref(obj))
    else
      throw new IllegalStateException(
        "Monitors unavilable in single threaded mode"
      )
  }

  /** Initialize runtime for library usage.
   */
  private[runtime] def initLibrary(): Unit = {
    // The native bootstrap has already discovered the host's actual stack.
    // A library must not replace the host's alternate signal stack or guards.
    OutOfMemory.preallocateFallback()
    Thread.currentThread()
    NativeThread.isLibrary = true
    NativeThread.TLS.currentThreadInfo().isInitialized = true
  }

  /** Initialize runtime with given arguments and return the rest as Java-style
   *  array.
   */
  private[runtime] def init(
      argc: Int,
      rawargv: RawPtr
  ): scala.Array[String] = {
    if (LinktimeInfo.isNetBSD) unwind.end_main_stack(rawargv)
    NativeThread.TLS.setupCurrentThreadInfo(
      stackBottom = Intrinsics.stackalloc[Byte](),
      isMainThread = true,
      stackSize = 0 /* detect */
    )
    StackOverflowGuards.setup(isMainThread = true)
    OpenFilesLimit.raiseOnStartup()

    OutOfMemory.preallocateFallback()

    val mainThread = Thread.currentThread()
    if (mainThread == null) {
      ffi.printf(
        c"ScalaNative Fatal Error: failed to initialize main java.lang.Thread\n"
      )
      System.exit(1)
    }
    NativeThread.TLS.currentThreadInfo().isInitialized = true

    val argv = fromRawPtr[CString](rawargv)
    val args = new scala.Array[String](argc - 1)

    ExecInfo.filename = fromCString(argv(0))
    var c = 0
    while (c < argc - 1) {
      // use the default Charset (UTF_8 atm)
      args(c) = fromCString(argv(c + 1))
      c += 1
    }
    ExecInfo.startTime = System.currentTimeMillis()
    args
  }

  /* Internal shutdown method called after successfully running the main method.
   * Ensures that all scheduled tasks / non-deamon threads would finish before exit.
   */
  @noinline private[runtime] def onShutdown(): Unit = {
    import MainThreadShutdownContext._
    if (isMultithreadingEnabled) {
      shutdownThread = Thread.currentThread()
      atomic_thread_fence(memory_order.memory_order_seq_cst)
    }
    def pollNonDaemonThreads = {
      val it = NativeThread.Registry.aliveThreadsIterator
      var exists = false
      while (!exists && it.hasNext()) {
        val thread = it.next().thread
        exists = (thread ne shutdownThread) &&
          !thread.isDaemon() &&
          thread.isAlive()
      }
      exists
    }

    def queue = concurrent.NativeExecutionContext.queueInternal
    def shouldWaitForThreads =
      if (isMultithreadingEnabled) gracefully && pollNonDaemonThreads
      else false
    def shouldRunQueuedTasks = gracefully && queue.nonEmpty

    // Both runnable from the NativeExecutionContext.queue and the running threads can spawn new runnables
    while ({
      // A signal can claim shutdown while a task is running. Recheck the
      // claim before taking another task, including when tasks refill the queue.
      while (gracefully && queue.nonEmpty) queue.stealWork(1)
      // queue is empty, threads might be still running
      if (isMultithreadingEnabled) {
        if (shouldWaitForThreads) LockSupport.park()
        // When unparked thread has either finished execution or there are new tasks enqueued
      }
      shouldWaitForThreads || shouldRunQueuedTasks
    }) ()
    onMainExit()
    NativeThread.TLS.currentThreadInfo().isInitialized = false
    StackOverflowGuards.close()
  }

  // The generated executable also calls this when main throws, without
  // waiting for unrelated non-daemon threads.
  @noinline private[runtime] def onMainExit(): Unit = {
    import MainThreadShutdownContext._
    claimExit()
    // A signal shutdown runs the hooks and exits on another thread. Returning
    // from main would exit concurrently, with the status of main. Main ends as
    // seen by the hooks, so joining it returns, but its stack stays for good.
    if (isMultithreadingEnabled) {
      if (!gracefully) {
        val thread = Thread.currentThread()
        thread.synchronized {
          NativeThread.currentNativeThread.state = NativeThread.State.Terminated
          thread.notifyAll()
        }
        while (true) {
          Thread.interrupted() // a pending interrupt makes park return at once
          LockSupport.park()
        }
      }
    }
  }

  @nowarn("msg=Catching Throwable")
  private[scalanative] final def executeUncaughtExceptionHandler(
      handler: Thread.UncaughtExceptionHandler,
      thread: Thread,
      throwable: jl.Throwable
  ): Unit = {
    try handler.uncaughtException(thread, throwable)
    catch {
      case ex: jl.Throwable =>
        val threadName = "\"" + thread.getName() + "\""
        System.err.println(
          s"\nException: ${ex.getClass().getName()} thrown from the UncaughtExceptionHandler in thread ${threadName}"
        )
    }
  }

  @alwaysinline def fromRawPtr[T](rawptr: RawPtr): Ptr[T] =
    Boxes.boxToPtr(rawptr)

  @alwaysinline def toRawPtr[T](ptr: Ptr[T]): RawPtr =
    Boxes.unboxToPtr(ptr)

  @alwaysinline def fromRawSize[T](rawSize: RawSize): Size =
    Boxes.boxToSize(rawSize)

  @alwaysinline def fromRawUSize[T](rawSize: RawSize): USize =
    Boxes.boxToUSize(rawSize)

  @alwaysinline def toRawSize(size: Size): RawSize =
    Boxes.unboxToSize(size)

  @alwaysinline def toRawSize(size: USize): RawSize =
    Boxes.unboxToUSize(size)

  /** Run the runtime's event loop. The method is called from the generated
   *  C-style after the application's main method terminates.
   */
  @deprecated(
    "Usage in the users code is discouraged, public method would be removed in the future. Use `scala.scalanative` package private method `scala.scalanative.concurrent.NativeExecutionContext.queueInternal.helpComplete()) instead",
    since = "0.5.0"
  )
  @noinline def loop(): Unit =
    concurrent.NativeExecutionContext.queueInternal.helpComplete()

  // It should be val but we don't want any fields in runtime package object
  @deprecated(
    "Use `scala.scalanative.concurrent.NativeExecutionContext",
    since = "0.5.0"
  )
  def ExecutionContext = concurrent.NativeExecutionContext

  /** Called by the generated code in case of division by zero. */
  @noinline
  private[scalanative] def throwDivisionByZero(): Nothing =
    throw new java.lang.ArithmeticException("/ by zero")

  /** Called by the generated code in case of incorrect class cast. */
  @noinline
  private[scalanative] def throwClassCast(from: RawPtr, to: RawPtr): Nothing = {
    val fromName = loadObject(
      elemRawPtr(from, castIntToRawSizeUnsigned(MemoryLayout.Rtti.NameOffset))
    )
    val toName = loadObject(
      elemRawPtr(to, castIntToRawSizeUnsigned(MemoryLayout.Rtti.NameOffset))
    )
    throw new java.lang.ClassCastException(
      s"$fromName cannot be cast to $toName"
    )
  }

  /** Called by the generated code in case of operations on null. */
  @noinline
  private[scalanative] def throwNullPointer(): Nothing =
    throw new NullPointerException()

  /** Called by the generated code in case of unexpected condition. */
  @noinline
  private[scalanative] def throwUndefined(): Nothing =
    throw new UndefinedBehaviorError

  /** Called by the generated code in case of out of bounds on array access. */
  private[scalanative] def throwOutOfBounds(i: Int, length: Int): Nothing =
    throw new ArrayIndexOutOfBoundsException(
      s"Index $i out of bounds for length $length"
    )

  /** Called by the generated code in case of missing method on reflective call.
   */
  @noinline
  private[scalanative] def throwNoSuchMethod(sig: String): Nothing =
    throw new NoSuchMethodException(sig)

  /** Called by the generated code when a method called through
   *  scala.reflect.Selectable throws.
   */
  @noinline
  private[scalanative] def throwInvocationTarget(
      target: jl.Throwable
  ): Nothing =
    throw new jl.reflect.InvocationTargetException(target)

  @noinline
  @exported("scalanative_throwStackOverflowError")
  private[runtime] def throwPendingStackOverflowError(): Unit = {
    val exception = new StackOverflowError()
    exception.asInstanceOf[runtime.Throwable].onCatchHandler = (_: Throwable) =>
      try StackOverflowGuards.reset()
      catch { case ex: StackOverflowError => () }
    throw exception
  }

  @noinline
  @exported("scalanative_initializeModule")
  @nowarn("msg=Catching Throwable")
  private[runtime] def initializeModule(
      ctor: unsafe.CFuncPtr1[AnyRef, Unit],
      moduleInstance: AnyRef,
      moduleSlot: unsafe.Ptr[AnyRef],
      cls: Class[_]
  ): AnyRef = {
    @alwaysinline def saveResult(instanceOrError: AnyRef): Unit =
      ffi.stdatomic.atomic_store_intptr(
        moduleSlot.rawptr,
        Intrinsics.castObjectToRawPtr(instanceOrError),
        ffi.stdatomic.memory_order.memory_order_release
      )
    // Monitor slow paths may load this module, so enter only once it is complete.
    try {
      ctor(moduleInstance)
      saveResult(moduleInstance)
      moduleInstance
    } catch {
      case error: jl.Throwable =>
        val threadName = Thread.currentThread().getName()
        val ex = new ExceptionInInitializerError(
          s"""Exception ${error} [in thread "$threadName"]"""
        )
        ex.setStackTrace(error.getStackTrace())
        saveResult(ex)
        throw error
    } finally {
      // The monitor is taken only to wake waiters: entering it can load
      // modules itself, which at startup would never end.
      if (isMultithreadingEnabled) {
        val mayHaveWaiters = ModuleInitialization.completeForCurrentThread()
        if (mayHaveWaiters) cls.synchronized(cls.notifyAll())
      }
    }
  }

  @noinline
  @exported("scalanative_awaitForInitialization")
  private[runtime] def waitForModuleInitialization(
      moduleSlot: unsafe.Ptr[AnyRef],
      cls: Class[_]
  ): AnyRef =
    if (isMultithreadingEnabled)
      waitForModuleInitializationMultithreaded(moduleSlot, cls)
    else
      waitForModuleInitializationSingleThreaded(moduleSlot, cls)

  private def waitForModuleInitializationMultithreaded(
      moduleSlot: unsafe.Ptr[AnyRef],
      cls: Class[_]
  ): AnyRef = {
    // Modules loaded by this wait are awaited by spinning in module_load.c
    // instead of recursing. Virtual threads can unmount here, so not for them.
    val isPlatformThread = !Thread.currentThread().isInstanceOf[VirtualThread]
    val isNested = isPlatformThread && ModuleInitialization.setAwaiting(true)
    // Not an interruption point: keep waiting, restore the status at the end.
    var interrupted = false
    def awaitNotification(): Unit =
      try cls.wait()
      catch { case _: InterruptedException => interrupted = true }

    ModuleInitialization.addWaiters(1)
    try
      cls.synchronized {
        while (true) {
          // The slot can contain one of the 3 values:
          // - Fully initialized object of type `cls`
          // - ExceptionInInitializerError object set by exception cought when executing constructor
          // - Stackallocated initialization context created by the owner thread during initialization
          val moduleRef = ffi.stdatomic.atomic_load_intptr(
            moduleSlot.rawptr,
            ffi.stdatomic.memory_order.memory_order_acquire
          )
          if (ModuleInitialization.isContext(moduleRef)) {
            // A stack-local InitializationContext is valid only while its owner
            // is initializing. Competing threads wait for its notification.
            val initializingInstance =
              ModuleInitialization.instanceForCurrentThread(moduleRef)
            if (initializingInstance != null) return initializingInstance
            awaitNotification()
          } else {
            val rtti =
              Intrinsics.castRawPtrToObject(ObjectHeader.rtti(moduleRef))
            if (rtti eq cls)
              return Intrinsics.castRawPtrToObject(moduleRef) // happy-path

            if (rtti eq classOf[ExceptionInInitializerError]) {
              val ex: ExceptionInInitializerError = Intrinsics
                .castRawPtrToObject(moduleRef)
                .asInstanceOf[ExceptionInInitializerError]
              throw new NoClassDefFoundError(
                s"Could not initialize class ${cls.getName()}"
              ).initCause(ex)
            }

            awaitNotification()
          }
        }
        ??? // Unreachable
      }
    finally {
      ModuleInitialization.addWaiters(-1)
      if (interrupted) Thread.currentThread().interrupt()
      if (isPlatformThread && !isNested) {
        ModuleInitialization.setAwaiting(false)
        // This wait can run inside a park, e.g. one loading a module, and
        // consume its permit. Restore it; a spurious wakeup is allowed.
        val nativeThread = NativeThread.currentNativeThread
        if (nativeThread != null) nativeThread.unpark()
      }
    }
  }

  private def waitForModuleInitializationSingleThreaded(
      moduleSlot: unsafe.Ptr[AnyRef],
      cls: Class[_]
  ): AnyRef = cls.synchronized {
    while (true) {
      val moduleRef = ffi.stdatomic.atomic_load_intptr(
        moduleSlot.rawptr,
        ffi.stdatomic.memory_order.memory_order_acquire
      )
      val rtti = Intrinsics.castRawPtrToObject(ObjectHeader.rtti(moduleRef))
      if (rtti eq cls) return Intrinsics.castRawPtrToObject(moduleRef)
      if (rtti eq classOf[ExceptionInInitializerError]) {
        val ex = Intrinsics
          .castRawPtrToObject(moduleRef)
          .asInstanceOf[ExceptionInInitializerError]
        throw new NoClassDefFoundError(
          s"Could not initialize class ${cls.getName()}"
        )
          .initCause(ex)
      }
      cls.wait()
    }
    ???
  }

  @extern private[runtime] object StackOverflowGuards {
    @name("scalanative_StackOverflowGuards_size")
    def size: Int = extern

    @name("scalanative_StackOverflowGuards_setup")
    def setup(isMainThread: Boolean): Unit = extern

    @name("scalanative_StackOverflowGuards_reset")
    def reset(): Unit = extern

    @name("scalanative_StackOverflowGuards_close")
    def close(): Unit = extern
  }

  @extern private[runtime] object OpenFilesLimit {
    @name("scalanative_raiseOpenFilesLimitOnStartup")
    def raiseOnStartup(): Unit = extern
  }

  @extern private[runtime] object ModuleInitialization {
    @name("scalanative_isModuleInitializationContext")
    def isContext(context: RawPtr): Boolean = extern

    @name("scalanative_moduleInitializationInstanceForCurrentThread")
    def instanceForCurrentThread(context: RawPtr): AnyRef = extern

    /** Returns whether a thread may be waiting for the module. */
    @name("scalanative_completeModuleInitializationForCurrentThread")
    def completeForCurrentThread(): Boolean = extern

    @name("scalanative_addModuleInitializationWaiters")
    def addWaiters(count: Int): Unit = extern

    /** Returns the previous value. */
    @name("scalanative_setAwaitingModuleInitialization")
    def setAwaiting(value: Boolean): Boolean = extern
  }

}
