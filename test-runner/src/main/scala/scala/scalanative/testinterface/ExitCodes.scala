package scala.scalanative.testinterface

import java.util.Locale

private[testinterface] object ExitCodes {

  private val commonSignals = Map(
    1 -> "SIGHUP",
    2 -> "SIGINT",
    3 -> "SIGQUIT",
    4 -> "SIGILL",
    5 -> "SIGTRAP",
    6 -> "SIGABRT",
    8 -> "SIGFPE",
    9 -> "SIGKILL",
    11 -> "SIGSEGV",
    13 -> "SIGPIPE",
    14 -> "SIGALRM",
    15 -> "SIGTERM"
  )
  private val linuxSignals = commonSignals ++ Map(
    7 -> "SIGBUS",
    10 -> "SIGUSR1",
    12 -> "SIGUSR2",
    24 -> "SIGXCPU",
    25 -> "SIGXFSZ",
    26 -> "SIGVTALRM",
    27 -> "SIGPROF",
    31 -> "SIGSYS"
  )
  private val bsdSignals = commonSignals ++ Map(
    10 -> "SIGBUS",
    12 -> "SIGSYS",
    24 -> "SIGXCPU",
    25 -> "SIGXFSZ",
    26 -> "SIGVTALRM",
    27 -> "SIGPROF",
    30 -> "SIGUSR1",
    31 -> "SIGUSR2"
  )
  private val windowsSignals = Map(
    2 -> "SIGINT",
    4 -> "SIGILL",
    8 -> "SIGFPE",
    11 -> "SIGSEGV",
    15 -> "SIGTERM",
    21 -> "SIGBREAK",
    22 -> "SIGABRT"
  )

  private val ntStatusNames = Map(
    0x80000002 -> "EXCEPTION_DATATYPE_MISALIGNMENT",
    0x80000003 -> "EXCEPTION_BREAKPOINT",
    0x80000004 -> "EXCEPTION_SINGLE_STEP",
    0xc0000005 -> "EXCEPTION_ACCESS_VIOLATION",
    0xc0000006 -> "EXCEPTION_IN_PAGE_ERROR",
    0xc000001d -> "EXCEPTION_ILLEGAL_INSTRUCTION",
    0xc0000025 -> "EXCEPTION_NONCONTINUABLE_EXCEPTION",
    0xc0000026 -> "EXCEPTION_INVALID_DISPOSITION",
    0xc000008c -> "EXCEPTION_ARRAY_BOUNDS_EXCEEDED",
    0xc000008d -> "EXCEPTION_FLT_DENORMAL_OPERAND",
    0xc000008e -> "EXCEPTION_FLT_DIVIDE_BY_ZERO",
    0xc000008f -> "EXCEPTION_FLT_INEXACT_RESULT",
    0xc0000090 -> "EXCEPTION_FLT_INVALID_OPERATION",
    0xc0000091 -> "EXCEPTION_FLT_OVERFLOW",
    0xc0000092 -> "EXCEPTION_FLT_STACK_CHECK",
    0xc0000093 -> "EXCEPTION_FLT_UNDERFLOW",
    0xc0000094 -> "EXCEPTION_INT_DIVIDE_BY_ZERO",
    0xc0000095 -> "EXCEPTION_INT_OVERFLOW",
    0xc0000096 -> "EXCEPTION_PRIV_INSTRUCTION",
    0xc00000fd -> "EXCEPTION_STACK_OVERFLOW",
    0xc000013a -> "STATUS_CONTROL_C_EXIT",
    0xc0000374 -> "STATUS_HEAP_CORRUPTION",
    0xc0000409 -> "STATUS_STACK_BUFFER_OVERRUN",
    0xc0000417 -> "STATUS_INVALID_CRUNTIME_PARAMETER"
  )

  def signalName(signal: Int, osName: String): Option[String] = {
    val os = osName.toLowerCase(Locale.ROOT)
    val table =
      if (os.startsWith("windows")) windowsSignals
      else if (os.contains("linux")) linuxSignals
      else if (os.contains("mac") || os.contains("bsd")) bsdSignals
      else commonSignals
    table.get(signal)
  }

  def hex(code: Int): String =
    "0x" + Integer.toHexString(code).toUpperCase(Locale.ROOT)

  def ntStatusName(code: Int): String =
    ntStatusNames.getOrElse(code, "NTSTATUS") + s" (${hex(code)})"

  /** Describes an abnormal termination, if the exit code indicates one: a fatal
   *  signal (`128 + n`, as reported by the shell and by the test interface
   *  signal handler) or, for negative exit codes, a Windows NTSTATUS error
   *  code.
   */
  def describeCrash(
      exitCode: Int,
      osName: String = System.getProperty("os.name", "")
  ): Option[String] =
    if (exitCode < 0) Some(s"exception ${ntStatusName(exitCode)}")
    else if (exitCode > 128 && exitCode < 256) {
      val sig = exitCode - 128
      val name = signalName(sig, osName).fold("")(n => s" ($n)")
      Some(s"fatal signal $sig$name")
    } else None
}
