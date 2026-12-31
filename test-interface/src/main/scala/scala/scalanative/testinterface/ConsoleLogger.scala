package scala.scalanative.testinterface

import sbt.testing.Logger

import java.io.{PrintWriter, StringWriter}

private[testinterface] case class LogLevel(
    name: String,
    severity: Int,
    color: String
)

private[testinterface] object LogLevel {
  val Debug = LogLevel("debug", 0, Console.CYAN)
  val Info = LogLevel("info", 1, Console.BLUE)
  val Warn = LogLevel("warn", 2, Console.YELLOW)
  val Error = LogLevel("error", 3, Console.RED)
  val all = List(Debug, Info, Warn, Error)
}

/** Prints to the standard output, in color unless `NO_COLOR` is set.
 *
 *  Stack traces are printed there as well: lines of separate streams would be
 *  mixed. Each message is written at once, tests can log from many threads.
 */
private[testinterface] class ConsoleLogger(minLevel: LogLevel) extends Logger {
  private val useColors = !sys.env.contains("NO_COLOR")

  override def ansiCodesSupported(): Boolean = useColors
  override def error(msg: String): Unit = log(LogLevel.Error, msg)
  override def warn(msg: String): Unit = log(LogLevel.Warn, msg)
  override def info(msg: String): Unit = log(LogLevel.Info, msg)
  override def debug(msg: String): Unit = log(LogLevel.Debug, msg)
  override def trace(t: Throwable): Unit = {
    val stackTrace = new StringWriter()
    t.printStackTrace(new PrintWriter(stackTrace, true))
    error(stackTrace.toString.stripLineEnd)
  }

  /** Prints the message without a label, whatever the log level is */
  def print(msg: String): Unit = System.out.synchronized {
    System.out.print(msg + "\n")
    System.out.flush()
  }

  private def log(level: LogLevel, msg: String): Unit =
    if (level.severity >= minLevel.severity) {
      val label =
        if (useColors) s"${level.color}${level.name}${Console.RESET}"
        else level.name
      print(msg.split("\n", -1).map(line => s"[$label] $line").mkString("\n"))
    }
}
