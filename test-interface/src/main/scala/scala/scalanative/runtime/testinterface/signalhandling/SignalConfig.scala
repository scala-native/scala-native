package scala.scalanative.runtime
package testinterface.signalhandling

import scala.scalanative.libc.signal._
import scala.scalanative.libc.stdlib._
import scala.scalanative.libc.string._
import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.posix.unistd._
import scala.scalanative.runtime.{SymbolFormatter, unwind}
import scala.scalanative.unsafe._
import scala.scalanative.windows._
import scalanative.unsigned._

private[scalanative] object SignalConfig {

  @extern
  private object ErrHandlingApiExt {
    def SetUnhandledExceptionFilter(
        filter: CFuncPtr1[Ptr[Ptr[UInt]], CInt]
    ): Ptr[Byte] = extern
  }

  private final val ExceptionContinueSearch = 0
  private final val ExceptionStackOverflow = 0xc00000fd

  private def printError(str: CString): Unit =
    if (LinktimeInfo.isWindows) {
      val written = stackalloc[DWord]()
      FileApi.WriteFile(
        ConsoleApiExt.stdErr,
        str,
        (sizeof[CChar] * strlen(str).toULong).toUInt,
        written,
        null
      )
    } else {
      write(
        STDERR_FILENO,
        str,
        sizeof[CChar] * strlen(str)
      )
    }

  private def intToCString(str: CString, value: Int): Unit = {
    val reversedStr: Ptr[CChar] = stackalloc[CChar](12)
    var index = 0
    var part = value
    while (part > 0) {
      reversedStr(index) = (part % 10 + '0').toByte
      index += 1
      part = part / 10
    }
    for (i <- 0 until index) {
      str(i) = reversedStr(index - 1 - i)
    }
    str(index) = 0.toByte
  }

  private def hexToCString(str: CString, value: Int): Unit = {
    str(0) = '0'.toByte
    str(1) = 'x'.toByte
    for (i <- 0 until 8) {
      val digit = (value >>> ((7 - i) * 4)) & 0xf
      str(2 + i) = (if (digit < 10) '0' + digit else 'A' + digit - 10).toByte
    }
    str(10) = 0.toByte
  }

  private def windowsSignalName(sig: CInt): CString =
    if (sig == SIGSEGV) c"SIGSEGV"
    else if (sig == SIGABRT) c"SIGABRT"
    else if (sig == SIGFPE) c"SIGFPE"
    else if (sig == SIGILL) c"SIGILL"
    else if (sig == SIGTERM) c"SIGTERM"
    else null

  private def windowsExceptionName(code: Int): CString = code match {
    case 0xc0000005 => c"EXCEPTION_ACCESS_VIOLATION"
    case 0xc0000006 => c"EXCEPTION_IN_PAGE_ERROR"
    case 0xc000001d => c"EXCEPTION_ILLEGAL_INSTRUCTION"
    case 0xc0000096 => c"EXCEPTION_PRIV_INSTRUCTION"
    case 0xc0000094 => c"EXCEPTION_INT_DIVIDE_BY_ZERO"
    case 0xc0000095 => c"EXCEPTION_INT_OVERFLOW"
    case 0xc000008c => c"EXCEPTION_ARRAY_BOUNDS_EXCEEDED"
    case 0xc00000fd => c"EXCEPTION_STACK_OVERFLOW"
    case 0xc0000374 => c"STATUS_HEAP_CORRUPTION"
    case 0x80000002 => c"EXCEPTION_DATATYPE_MISALIGNMENT"
    case 0x80000003 => c"EXCEPTION_BREAKPOINT"
    case _          => c"NTSTATUS"
  }

  /* StackTrace.currentStackTrace had to be rewritten to accomodate using
   * only async-signal-safe methods. Because of that, printf was replaced
   * with write/WriteFile, and only stack allocations were used.
   * While it is unknown if windows' WriteFile is async-signal-safe here,
   * the fact that the function is called synchronously suggests so.
   * Unfortunately, Windows does not provide specification on
   * async-signal-safe methods the way POSIX does.
   */
  private def asyncSafePrintStackTrace(): Unit = {
    val cursor = stackalloc[Byte](unwind.sizeOfCursor)
    val context = stackalloc[Byte](unwind.sizeOfContext)
    unwind.get_context(context)
    unwind.init_local(cursor, context)

    // Allocated once: stackalloc in the loop would grow the stack per frame.
    val offset = Intrinsics.stackalloc[Long]()
    val pc = Intrinsics.stackalloc[RawSize]()
    val symMax = 1024
    val sym: Ptr[CChar] = stackalloc[CChar](symMax)
    val className: Ptr[CChar] = stackalloc[CChar](512)
    val methodName: Ptr[CChar] = stackalloc[CChar](256)
    val fileName =
      if (LinktimeInfo.isWindows) stackalloc[CChar](512) else null
    val unused = stackalloc[Int]()
    val formattedSymbol: Ptr[CChar] = stackalloc[CChar](750)

    while (unwind.step(cursor) > 0) {
      memset(sym, 0, symMax.toUSize)
      unwind.get_reg(cursor, unwind.UNW_REG_IP, pc)
      val addr = Intrinsics.loadRawSize(pc)
      if (Intrinsics.castRawSizeToInt(addr) == 0) return
      if (unwind.get_proc_name(
            cursor,
            sym,
            Intrinsics.castIntToRawSizeUnsigned(sizeOf[CChar] * symMax),
            offset
          ) == 0) {
        sym(symMax - 1) = 0.toByte
        memset(className, 0, 512.toUSize)
        memset(methodName, 0, 256.toUSize)
        if (fileName != null) memset(fileName, 0, 512.toUSize)
        SymbolFormatter.asyncSafeFromSymbol(
          sym,
          className,
          methodName,
          fileName,
          unused
        )

        formattedSymbol(0) = 0.toByte
        strcat(formattedSymbol, c"   at ")
        strcat(formattedSymbol, className)
        strcat(formattedSymbol, c".")
        strcat(formattedSymbol, methodName)
        if (fileName != null) {
          strcat(formattedSymbol, c"(")
          strcat(formattedSymbol, fileName)
          // Cannot call itoa in signal handler
          strcat(formattedSymbol, c":-1)\n")
        } else {
          strcat(formattedSymbol, c"(Unknown Source)\n")
        }
        printError(formattedSymbol)
      }
    }
  }

  private def printSignalStackTrace(sig: CInt): Unit = {
    val signalName: CString =
      if (!LinktimeInfo.isWindows) {
        import scala.scalanative.posix.string.strsignal
        strsignal(sig)
      } else {
        val name = windowsSignalName(sig)
        if (name != null) name
        else {
          val str: Ptr[CChar] = stackalloc[CChar](12)
          intToCString(str, sig)
          str
        }
      }

    val stackTraceHeader: Ptr[CChar] = stackalloc[CChar](100)
    stackTraceHeader(0) = 0.toByte
    strcat(stackTraceHeader, c" Fatal signal ")
    strcat(stackTraceHeader, signalName)
    strcat(stackTraceHeader, c" caught\n")
    printError(stackTraceHeader)
    asyncSafePrintStackTrace()
  }

  /* Process-wide on Windows, so it also covers faults on threads other than
   * the main one, where the CRT signal emulation does not apply. The process
   * is terminated with the exception code, the same exit status it would get
   * from the system without this filter.
   */
  private def handleUnhandledException(
      exceptionPointers: Ptr[Ptr[UInt]]
  ): CInt = {
    val code = (!(!exceptionPointers)).toInt
    val header: Ptr[CChar] = stackalloc[CChar](100)
    val hex: Ptr[CChar] = stackalloc[CChar](12)
    hexToCString(hex, code)
    header(0) = 0.toByte
    strcat(header, c" Fatal exception ")
    strcat(header, windowsExceptionName(code))
    strcat(header, c" (")
    strcat(header, hex)
    strcat(header, c") caught\n")
    printError(header)
    // No stack left to walk on.
    if (code != ExceptionStackOverflow) asyncSafePrintStackTrace()
    ProcessThreadsApi.TerminateProcess(
      ProcessThreadsApi.GetCurrentProcess(),
      code.toUInt
    )
    ExceptionContinueSearch
  }

  private def setWindowsUnhandledExceptionFilter(): Unit = {
    val filter = CFuncPtr1.fromScalaFunction {
      (exceptionPointers: Ptr[Ptr[UInt]]) =>
        handleUnhandledException(exceptionPointers)
    }
    ErrHandlingApiExt.SetUnhandledExceptionFilter(filter)
  }

  def setDefaultHandlers(): Unit = {

    /* Default handler for signals like SIGSEGV etc.
     * Only async-signal-safe methods can be used here.
     * Since it needs to be able to handle segmentation faults,
     * it has to exit the program on call, otherwise it will
     * keep being called indefinetely. In bash programs,
     * exitcode > 128 signifies a fatal signal n, where n = exitcode - 128.
     * This is the convention used here.
     */
    val defaultHandler = CFuncPtr1.fromScalaFunction { (sig: CInt) =>
      printSignalStackTrace(sig)
      // Skip atexit handlers and shutdown hooks: the process state is broken.
      _Exit(128 + sig)
    }

    val YELLOW = "\u001b[0;33m"
    val RESET = "\u001b[0;0m"

    def setHandler(sig: CInt): Unit = {
      if (signal(sig, defaultHandler) == SIG_ERR)
        Console.err.println(
          s"[${YELLOW}warn${RESET}] Could not set default handler for signal ${sig}"
        )
    }

    // Only these select signals can work on Windows
    setHandler(SIGABRT)
    setHandler(SIGFPE)
    setHandler(SIGILL)
    setHandler(SIGTERM)
    if (LinktimeInfo.isWindows) {
      // Access violations are reported by the unhandled exception filter.
      setWindowsUnhandledExceptionFilter()
    } else if (!LinktimeInfo.isMultithreadingEnabled && !LinktimeInfo.isMac) {
      // Not on macOS: GC traps and stack guards there use SIGSEGV too, and
      // signal() would drop the runtime handler's SA_ONSTACK.
      setHandler(SIGSEGV)
    }

    if (!LinktimeInfo.isWindows) {
      import scala.scalanative.posix.signal._
      if (!LinktimeInfo.isMultithreadingEnabled || !LinktimeInfo.isMac) {
        // Used in Immix GC traps on MacOS
        setHandler(SIGBUS)
      }
      setHandler(SIGALRM)
      setHandler(SIGHUP)
      setHandler(SIGPIPE)
      setHandler(SIGQUIT)
      setHandler(SIGTTIN)
      setHandler(SIGTTOU)
      setHandler(SIGPROF)
      setHandler(SIGSYS)
      setHandler(SIGTRAP)
      setHandler(SIGVTALRM)
      if (!LinktimeInfo.gc.isBoehm) {
        // Boehm uses SIGUSR1/SIGUSR2 on FreeBSD and SIGXCPU/SIGXFSZ on other platforms.
        // Preserve its stop-the-world handlers, including with native workers
        // in single-threaded Scala builds.
        setHandler(SIGUSR1)
        setHandler(SIGUSR2)
        setHandler(SIGXCPU)
        setHandler(SIGXFSZ)
      }
    }
  }
}
