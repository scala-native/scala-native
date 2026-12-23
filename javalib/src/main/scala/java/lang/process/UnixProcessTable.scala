package java.lang.process

import java.io.File
import java.nio.file.attribute.PosixUserPrincipalLookupService
import java.nio.file.{Files, Path}
import java.{util => ju}

import scala.scalanative.libc.{signal => csig, stdlib}
import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.posix.{signal => psig, unistd}
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

private[process] abstract class UnixProcessTable extends ProcessTable {
  import ProcessTable._
  import UnixProcessTable._

  /** The live process, or null. CPU time and uid are read only if `details`.
   */
  protected def stat(pid: Long, details: Boolean): Entry
  protected def executable(pid: Long): String

  /** Arguments including argv[0], or null */
  protected def argv(pid: Long): Array[String]

  private def validStat(pid: Long, details: Boolean): Entry =
    if (validPid(pid)) stat(pid, details) else null

  override def currentPid(): Long = unistd.getpid().toLong

  override def entry(pid: Long): Entry = validStat(pid, false)

  override def info(pid: Long): ProcessInfoImpl = {
    val st = validStat(pid, true)
    if (st == null) null
    else {
      val cmd = executable(pid)
      val all = argv(pid)
      val args =
        if (all == null) null else ju.Arrays.copyOfRange(all, 1, all.length)
      val cmdLine =
        if (cmd != null) ProcessInfoImpl.commandLine(cmd, args)
        else if (all != null) all.mkString(" ")
        else null
      val user =
        if (st.uid < 0) null
        else
          try PosixUserPrincipalLookupService.getUsername(st.uid.toUInt)
          catch { case _: Exception => st.uid.toString }
      new ProcessInfoImpl(cmd, args, cmdLine, st.start, st.cpuNanos, user)
    }
  }

  // pid 0 would signal the whole process group
  override def terminate(
      pid: Long,
      startMillis: Long,
      force: Boolean
  ): Boolean =
    pid > 0 && validPid(pid) &&
      psig.kill(pid.toInt, if (force) psig.SIGKILL else csig.SIGTERM) == 0

  override def supportsNormalTermination: Boolean = true
}

private[process] object UnixProcessTable {

  def validPid(pid: Long): Boolean = pid >= 0 && pid <= Int.MaxValue

  /** Strings each terminated by NUL, or null if none */
  def splitNul(s: String): Array[String] =
    if (s.isEmpty) null
    else (if (s.last == '\u0000') s.init else s).split("\u0000", -1)
}

/** Reads /proc, see proc_pid_stat(5) */
private[process] object LinuxProcessTable extends UnixProcessTable {
  import ProcessTable._
  import UnixProcessTable._

  private def proc(pid: Long, file: String): Path =
    new File(s"/proc/$pid/$file").toPath()

  private def readOrNull(path: Path): Array[Byte] =
    try Files.readAllBytes(path)
    catch { case _: Exception => null }

  private def text(path: Path): String = readOrNull(path) match {
    case null  => null
    case bytes => new String(bytes)
  }

  private def lines(path: Path): Array[String] = text(path) match {
    case null => Array.empty
    case s    => s.split("\n")
  }

  private lazy val clockTicks: Long =
    unistd.sysconf(unistd._SC_CLK_TCK).toLong

  private lazy val bootMillis: Long =
    lines(new File("/proc/stat").toPath())
      .collectFirst {
        case l if l.startsWith("btime ") => l.substring(6).trim.toLong * 1000
      }
      .getOrElse(Unknown)

  override protected def stat(pid: Long, details: Boolean): Entry =
    text(proc(pid, "stat")) match {
      case null => null
      case text =>
        // The command name in parentheses may contain any character
        val fields = text.substring(text.lastIndexOf(')') + 2).split(' ')
        def field(n: Int): Long = fields(n - 3).toLong // first one is 3rd
        if (fields.length < 20 || fields(0) == "Z" || fields(0) == "X") null
        else {
          val ticks = clockTicks
          val start =
            if (ticks <= 0 || bootMillis == Unknown) Unknown
            else bootMillis + field(22) * 1000 / ticks
          val cpu =
            if (!details || ticks <= 0) Unknown
            else (field(14) + field(15)) * (1000000000L / ticks)
          // Effective uid, the second value of the Uid line
          val uid =
            if (!details) Unknown
            else
              lines(proc(pid, "status"))
                .collectFirst {
                  case l if l.startsWith("Uid:") =>
                    l.substring(4).trim.split("\\s+")(1).toLong
                }
                .getOrElse(Unknown)
          new Entry(pid, field(4), start, cpu, uid)
        }
    }

  override def list(): ju.List[Entry] = {
    val res = new ju.ArrayList[Entry]()
    val names = new File("/proc").list()
    if (names != null) names.foreach { name =>
      if (name.nonEmpty && name.forall(Character.isDigit)) {
        val e = entry(name.toLong)
        if (e != null) res.add(e)
      }
    }
    res
  }

  override protected def executable(pid: Long): String =
    try Files.readSymbolicLink(proc(pid, "exe")).toString
    catch { case _: Exception => null }

  override protected def argv(pid: Long): Array[String] =
    text(proc(pid, "cmdline")) match {
      case null => null
      case s    => splitNul(s)
    }
}

/** macOS and the BSDs, see process_info.c */
private[process] object SysctlProcessTable extends UnixProcessTable {
  import ProcessTable._
  import SysctlProcessInfo._
  import UnixProcessTable._

  private def toEntry(st: Ptr[CStat]) =
    new Entry(st._1, st._2, st._3, st._4, st._5)

  override protected def stat(pid: Long, details: Boolean): Entry = {
    val st = stackalloc[CStat]()
    val found = SysctlProcessInfo.stat(pid.toInt, st, if (details) 1 else 0)
    if (found != 0) null else toEntry(st)
  }

  override def list(): ju.List[Entry] = {
    val count = stackalloc[CInt]()
    val all = SysctlProcessInfo.list(count)
    val res = new ju.ArrayList[Entry]()
    if (all != null) {
      for (i <- 0 until !count) res.add(toEntry(all + i))
      stdlib.free(all)
    }
    res
  }

  override def terminate(
      pid: Long,
      startMillis: Long,
      force: Boolean
  ): Boolean =
    if (LinktimeInfo.isNetBSD)
      pid > 0 && validPid(pid) && {
        SysctlProcessInfo.awaitExec(pid.toInt)
        // It might have exited and its pid been reused during the wait
        // Not detected if the new process is in exec: its start is unknown
        sameStart(startMillis, startTime(pid))
      } && super.terminate(pid, startMillis, force)
    else super.terminate(pid, startMillis, force)

  override protected def executable(pid: Long): String = {
    val path = SysctlProcessInfo.executable(pid.toInt)
    if (path == null) null
    else
      try fromCString(path)
      finally stdlib.free(path)
  }

  override protected def argv(pid: Long): Array[String] = {
    val len = stackalloc[CSize]()
    val raw = SysctlProcessInfo.arguments(pid.toInt, len)
    if (raw == null) null
    else
      try splitNul(fromCStringSlice(raw, !len))
      finally stdlib.free(raw)
  }
}

@extern
@define("__SCALANATIVE_JAVALIB_PROCESS_INFO")
private[process] object SysctlProcessInfo {

  /** pid, ppid, start time (epoch millis), CPU time (nanos), uid; -1 if unknown
   */
  type CStat =
    CStruct5[CLongLong, CLongLong, CLongLong, CLongLong, CLongLong]

  /** 0 if `pid` is a live process, which is then described in `out`. CPU time
   *  is read only if `details` is non-zero.
   */
  @name("scalanative_process_stat")
  def stat(pid: CInt, out: Ptr[CStat], details: CInt): CInt = extern

  /** Live processes, to be freed, or null */
  @name("scalanative_process_list")
  def list(count: Ptr[CInt]): Ptr[CStat] = extern

  /** Waits until a signal can reach a process in exec, only on NetBSD */
  @blocking
  @name("scalanative_process_await_exec")
  def awaitExec(pid: CInt): Unit = extern

  /** Executable path, to be freed, or null */
  @name("scalanative_process_executable")
  def executable(pid: CInt): CString = extern

  /** Arguments, each NUL-terminated, to be freed, or null */
  @name("scalanative_process_arguments")
  def arguments(pid: CInt, len: Ptr[CSize]): Ptr[Byte] = extern
}
