package java.lang

import java.io.{File, IOException, SharedHandle}
import java.util.{Comparator, Set => juSet}

import scala.annotation.tailrec

import scala.scalanative.libc.{errno, signal, stdlib}
import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.posix.errno.EINTR
import scala.scalanative.posix.unistd._
import scala.scalanative.runtime.GC
import scala.scalanative.runtime.javalib.Proxy
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows.ConsoleApi._
import scala.scalanative.windows.ConsoleApiExt._
import scala.scalanative.windows.{BOOL, TRUE, crt}

class Runtime private () {
  import Runtime._
  @volatile private var shutdownStarted = false
  private lazy val hooks: juSet[Thread] = new java.util.HashSet()

  lazy val setupAtExitHandler = {
    stdlib.atexit(() => Runtime.getRuntime().onExit())
  }

  // The signals that run the shutdown hooks on the JVM
  private def setupSignalHandlers(): Unit = {
    installSignalHandler(signal.SIGTERM)
    if (!LinktimeInfo.isWindows)
      installSignalHandler(scala.scalanative.posix.signal.SIGHUP)
    // On Windows console events run handlers on a new thread, which a
    // single-threaded executable cannot adopt
    if (!LinktimeInfo.isWindows || LinktimeInfo.isMultithreadingEnabled) {
      installSignalHandler(signal.SIGINT)
      if (LinktimeInfo.isWindows) {
        installSignalHandler(crt.signal.SIGBREAK)
        setupConsoleCtrlHandler
      }
    }
  }

  // Registered after the CRT handler of SIGINT and SIGBREAK, runs before it
  private lazy val setupConsoleCtrlHandler =
    SetConsoleCtrlHandler(handleConsoleCtrl(_), add = TRUE)

  /* With multithreading on POSIX the handler only notifies a dispatcher thread
   * and returns, see signal_dispatcher.c. Elsewhere the hooks are run within
   * the handler: on Windows it runs on its own thread, without multithreading
   * there is no other thread to run them. Null if the dispatcher cannot start.
   */
  private lazy val signalHandler: CFuncPtr1[CInt, Unit] =
    if (LinktimeInfo.isMultithreadingEnabled && !LinktimeInfo.isWindows)
      startSignalDispatcher()
    else (sig: CInt) => Runtime.getRuntime().onSignal(sig)

  // Only replaces SIG_DFL, keeps handlers and SIG_IGN set by the application
  private def installSignalHandler(sig: CInt): Unit = {
    // SIG_DFL is a null pointer, boxed by the extern call as a null CFuncPtr
    def address(fn: CFuncPtr): CVoidPtr =
      if (fn == null) null else CFuncPtr.toPtr(fn)
    def isDefault(fn: CFuncPtr1[CInt, Unit]): scala.Boolean =
      address(fn) == address(signal.SIG_DFL)
    if (LinktimeInfo.isWindows) {
      val previous = signal.signal(sig, signalHandler)
      if (!isDefault(previous) &&
          address(previous) != address(signal.SIG_ERR))
        signal.signal(sig, previous)
    } else {
      import scala.scalanative.posix.{signal => psignal}
      import scala.scalanative.posix.signalOps.sigaction_ops
      val current = stackalloc[psignal.sigaction]()
      if (psignal.sigaction(sig, null, current) == 0 &&
          isDefault(current.sa_handler) && signalHandler != null) {
        val action = stackalloc[psignal.sigaction]()
        action.sa_handler = signalHandler
        action.sa_flags = psignal.SA_RESTART
        psignal.sigaction(sig, action, null)
      }
    }
  }

  private def ensureCanModify(hook: Thread): Unit = if (shutdownStarted) {
    throw new IllegalStateException(
      s"Shutdown sequence started, cannot add/remove hook $hook"
    )
  }

  def addShutdownHook(thread: Thread): Unit = hooks.synchronized {
    ensureCanModify(thread)
    hooks.add(thread)
    try {
      setupAtExitHandler
      setupSignalHandlers()
    } catch {
      case e: Throwable =>
        hooks.remove(thread)
        throw e
    }
  }

  def removeShutdownHook(thread: Thread): scala.Boolean = hooks.synchronized {
    ensureCanModify(thread)
    hooks.remove(thread)
  }

  private def runHooksConcurrent() = {
    val hooks = this.hooks
      .toArray()
      .asInstanceOf[Array[Thread]]
      .sorted(Ordering.by[Thread, Int](-_.getPriority()))
    hooks.foreach { t =>
      t.setUncaughtExceptionHandler(ShutdownHookUncaughtExceptionHandler)
    }
    // JDK specifies that hooks might run in any order.
    // However, for Scala Native it might be beneficial to support partial ordering
    // E.g. Zone/MemoryPool shutdownHook cleaning pools should be run after DeleteOnExit using `toCString`
    // Group the hooks by priority starting with the ones with the highest priority
    val limit = hooks.size
    var idx = 0
    while (idx < limit) {
      val groupStart = idx
      val groupPriority = hooks(groupStart).getPriority()
      while (idx < limit && hooks(idx).getPriority() == groupPriority) {
        hooks(idx).startInternal()
        idx += 1
      }
      var i = groupStart
      while (i < limit) {
        hooks(i).join()
        i += 1
      }
    }
  }
  private def runHooksSequential() = {
    this.hooks
      .toArray()
      .asInstanceOf[Array[Thread]]
      .sorted(Ordering.by[Thread, Int](-_.getPriority()))
      .foreach { t =>
        try t.run()
        catch {
          case ex: Throwable =>
            ShutdownHookUncaughtExceptionHandler.uncaughtException(t, ex)
        }
      }
  }
  // Called by the C library exit, after the signal shutdown too. It must not
  // block for good: a concurrent exit can wait for this one to finish.
  private def onExit(): Unit = {
    Proxy.claimShutdownOnExit()
    runHooks()
  }

  private def onSignal(sig: CInt): Unit =
    if (Proxy.claimShutdownOnSignal()) {
      try runHooks()
      finally stdlib.exit(128 + sig)
    }
    // Ignored when the shutdown has started already, as on the JVM. On Windows
    // returning would let the CRT or default handler end the process.
    else if (LinktimeInfo.isWindows) awaitExit()

  private def startSignalDispatcher(): CFuncPtr1[CInt, Unit] = {
    val pipe =
      try SharedHandle.WakePipe.forSignalDispatcher()
      catch { case _: IOException => return null }
    val readFd = pipe.readFd
    try {
      val handler =
        CFuncPtr.fromPtr[CFuncPtr1[CInt, Unit]](
          SignalDispatcher.init(pipe.writeFd)
        )
      val dispatcher = new Thread(
        null,
        () => dispatchSignals(readFd),
        "Signal Dispatcher",
        0L,
        false
      )
      dispatcher.setDaemon(true)
      dispatcher.startInternal()
      handler
    } catch {
      case _: RuntimeException =>
        pipe.close()
        return null
      case e: Error =>
        pipe.close()
        throw e
    }
  }

  private def dispatchSignals(readFd: CInt): Unit = {
    val sig = stackalloc[scala.Byte]()
    var open = true
    while (open) {
      val count = read(readFd, sig, 1.toUSize)
      if (count == 1) {
        val value = java.lang.Byte.toUnsignedInt(!sig)
        if (value == signal.SIGINT || value == signal.SIGTERM ||
            value == scala.scalanative.posix.signal.SIGHUP)
          onSignal(value)
      } else open = count < 0 && errno.errno == EINTR
    }
  }

  private def runHooks() = {
    import scala.scalanative.meta.LinktimeInfo.isMultithreadingEnabled
    hooks.synchronized {
      if (!shutdownStarted) {
        shutdownStarted = true
        if (isMultithreadingEnabled) runHooksConcurrent()
        else runHooksSequential()
      }
    }
  }

  /** Return the positive number of logical processors on which the process may
   *  run. At least 1 is returned.
   *
   *  On Linux, there are a number of ways (taskset, cpuset, etc.) to set the
   *  number less than sysconf(_SC_NPROCESSORS_ONLN). The underlying C code
   *  currently (2024) will return -1, if there are more than 1024 logical
   *  processors in the cpuset.
   *
   *  Windows also documents some conditions which may lower the number of
   *  available processors.
   *
   *  macOS is culturally adverse to an application lowering the number of
   *  processors below sysctl "hw.logicalcpu". There appear to be ways to
   *  accomplish such a reduction, but they are not programmatic.
   *
   *  FreeBSD and NetBSD use the _SC_NPROCESSORS_ONLN path in this code. Someday
   *  they could use os specific code to get finer granularity. FreeBSD has
   *  "cpuset_getaffinity". NetBSD has sched_getaffinity_np. Implementations for
   *  these operating systems are left as an exercise for the reader.
   */

  import Runtime.ProcessBuilderOps
  def availableProcessors(): Int = {
    val available = if (LinktimeInfo.isWindows) {
      import scala.scalanative.windows.JobApi._
      import scala.scalanative.windows.JobApiExt._
      import scala.scalanative.windows.JobApiOps._
      import scala.scalanative.windows.ProcessThreadsApi.GetCurrentProcess
      import scala.scalanative.windows.WinBaseApi._
      import scala.scalanative.windows.WinBaseApiExt.ALL_PROCESSOR_GROUPS

      val total = GetActiveProcessorCount(ALL_PROCESSOR_GROUPS).toInt
      val process = GetCurrentProcess()
      val groupCount = stackalloc[UShort]()
      !groupCount = 1.toUShort
      val group = stackalloc[UShort]()
      val processMask = stackalloc[CSize]()
      val systemMask = stackalloc[CSize]()
      // The affinity mask covers only one group, fails if there are several
      val byAffinity =
        if (GetProcessGroupAffinity(process, groupCount, group) &&
            GetProcessAffinityMask(process, processMask, systemMask) &&
            (!processMask).toLong != 0L)
          java.lang.Long.bitCount((!processMask).toLong)
        else total

      // A hard cap is a share of the cycles of all processors, in 1/100 percent
      val rateInfo = stackalloc[JobObjectCpuRateControlInformation]()
      val queried = QueryInformationJobObject(
        null,
        JobObjectCpuRateControlInformation,
        rateInfo,
        sizeOf[JobObjectCpuRateControlInformation].toUInt,
        null
      )
      def isSet(flag: UInt) = (rateInfo.controlFlags & flag) != 0.toUInt
      val rate =
        if (!queried || !isSet(JOB_OBJECT_CPU_RATE_CONTROL_ENABLE)) 0
        else if (isSet(JOB_OBJECT_CPU_RATE_CONTROL_MIN_MAX_RATE))
          rateInfo.maxRate.toInt
        else if (isSet(JOB_OBJECT_CPU_RATE_CONTROL_HARD_CAP))
          rateInfo.cpuRate.toInt
        else 0
      val byJobRate =
        if (rate <= 0 || rate >= 10000) total
        else ((total.toLong * rate + 9999) / 10000).toInt

      Math.min(byAffinity, byJobRate)
    } else {
      val nLogicalCPUs =
        if (LinktimeInfo.isLinux)
          RuntimeLinuxOsSpecific.sched_cpuset_cardinality()
        else -1

      if (nLogicalCPUs > 0) nLogicalCPUs
      else sysconf(_SC_NPROCESSORS_ONLN).toInt
    }

    // By contract returned value cannot be lower then 1
    available max 1
  }

  /** The memory held by the heap, never more than `maxMemory()`. */
  def totalMemory(): scala.Long = GC.getTotalHeapSize().toLong

  /** The part of `totalMemory()` not taken by objects. */
  def freeMemory(): scala.Long = GC.getFreeHeapSize().toLong

  /** The size the heap does not grow beyond, `Long.MAX_VALUE` if unlimited. */
  def maxMemory(): scala.Long = {
    val limit = GC.getHeapLimit()
    val max = limit.toLong
    // SIZE_MAX is a positive Long on 32-bit, limits from 2^63 negative on 64-bit
    if (limit == ~0.toUSize || max < 0L) scala.Long.MaxValue else max
  }

  def exit(status: Int): Unit = {
    // As on the JVM, exit blocks once a signal started the shutdown, so the
    // process ends with the status of the signal. The main thread does the
    // same when it ends, see `scala.scalanative.runtime.onShutdown`.
    Proxy.claimShutdownOnExit()
    if (LinktimeInfo.isMultithreadingEnabled) {
      if (Proxy.isSignalShutdown()) awaitExit()
    }
    stdlib.exit(status)
  }
  def gc(): Unit = System.gc()

  def exec(cmdarray: Array[String]): Process =
    new ProcessBuilder(cmdarray).start()
  def exec(cmdarray: Array[String], envp: Array[String]): Process =
    new ProcessBuilder(cmdarray).setEnv(envp).start()
  def exec(cmdarray: Array[String], envp: Array[String], dir: File): Process =
    new ProcessBuilder(cmdarray).setEnv(envp).directory(dir).start()
  def exec(cmd: String): Process = exec(Array(cmd))
  def exec(cmd: String, envp: Array[String]): Process = exec(Array(cmd), envp)
  def exec(cmd: String, envp: Array[String], dir: File): Process =
    exec(Array(cmd), envp, dir)
}

private object ShutdownHookUncaughtExceptionHandler
    extends Thread.UncaughtExceptionHandler {
  def uncaughtException(t: Thread, e: Throwable): Unit = {
    System.err.println(s"Shutdown hook $t failed, reason: $e")
    t.getThreadGroup().uncaughtException(t, e)
  }
}

object Runtime extends Runtime() {
  def getRuntime(): Runtime = this

  private def handleConsoleCtrl(event: UInt): BOOL = {
    // Later events would reach the CRT or default handler and end the process
    if (Proxy.shutdownHasStarted()) awaitExit()
    if (event == CTRL_CLOSE_EVENT || event == CTRL_LOGOFF_EVENT ||
        event == CTRL_SHUTDOWN_EVENT) {
      // The process is killed as soon as the handler returns, onSignal exits
      getRuntime().onSignal(signal.SIGTERM)
      1
    } else 0
  }

  @tailrec private def awaitExit(): Nothing = {
    try Thread.sleep(scala.Long.MaxValue)
    catch { case _: InterruptedException => () }
    awaitExit()
  }

  private implicit class ProcessBuilderOps(val pb: ProcessBuilder)
      extends AnyVal {
    def setEnv(envp: Array[String]): ProcessBuilder = {
      val env = pb.environment()
      env.clear()
      envp match {
        case null =>
          env.putAll(System.getenv())
        case a =>
          envp.foreach {
            case null =>
            case a    =>
              a.split("=") match {
                case Array(k, v) => env.put(k, v)
                case _           =>
              }
          }
      }
      pb
    }
  }
}

@extern
@define("__SCALANATIVE_JAVALIB_SIGNAL_DISPATCHER")
private object SignalDispatcher {

  /** Sets the pipe the handler writes to, returns the handler. */
  @name("scalanative_signal_dispatcher_init")
  def init(writeFd: CInt): CVoidPtr = extern
}
