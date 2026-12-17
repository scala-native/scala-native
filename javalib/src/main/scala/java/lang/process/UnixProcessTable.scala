package java.lang.process

import java.io.File
import java.nio.charset.Charset
import java.nio.file.attribute.PosixUserPrincipalLookupService
import java.nio.file.{Files, Path}
import java.{util => ju}

import scala.annotation.tailrec

import scala.scalanative.libc.{signal => csig}
import scala.scalanative.posix.{signal => psig, unistd}
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

private[process] abstract class UnixProcessTable extends ProcessTable {
  import ProcessTable._
  import UnixProcessTable._

  /** The live process, or null. CPU time and uid are read only if `details`.
   */
  protected def stat(pid: Long, details: Boolean): Stat
  protected def executable(pid: Long): String

  /** Arguments including argv[0], or null */
  protected def argv(pid: Long): Array[String]

  private def validStat(pid: Long, details: Boolean): Stat =
    if (pid < 0 || pid > Int.MaxValue) null else stat(pid, details)

  override def currentPid(): Long = unistd.getpid().toLong

  override def startTime(pid: Long): Long = validStat(pid, false) match {
    case null => NotFound
    case st   => st.start
  }

  override def entry(pid: Long): Entry = validStat(pid, false) match {
    case null => null
    case st   => new Entry(pid, st.ppid, st.start)
  }

  override def info(pid: Long): ProcessInfoImpl = {
    val st = validStat(pid, true)
    if (st == null) null
    else {
      val cmd = executable(pid)
      val all = argv(pid)
      val args =
        if (all == null || all.isEmpty) null
        else ju.Arrays.copyOfRange(all, 1, all.length)
      val cmdLine =
        if (cmd != null) ProcessInfoImpl.commandLine(cmd, args)
        else if (all != null && all.nonEmpty) all.mkString(" ")
        else null
      val user =
        if (st.uid < 0) null
        else
          try PosixUserPrincipalLookupService.getUsername(st.uid.toUInt)
          catch { case _: Exception => st.uid.toString }
      new ProcessInfoImpl(cmd, args, cmdLine, st.start, st.cpuNanos, user)
    }
  }

  override def terminate(pid: Long, force: Boolean): Boolean =
    pid >= 0 && pid <= Int.MaxValue &&
      psig.kill(pid.toInt, if (force) psig.SIGKILL else csig.SIGTERM) == 0

  override def supportsNormalTermination: Boolean = true
}

private[process] object UnixProcessTable {

  /** ppid, start time (epoch millis), CPU time (nanos), uid; -1 if unknown */
  final class Stat(
      val ppid: Long,
      val start: Long,
      val cpuNanos: Long,
      val uid: Long
  )

  /** Strings each terminated by NUL */
  def splitNul(bytes: Array[Byte]): Array[String] = {
    val res = new ju.ArrayList[String]()
    var start = 0
    for (i <- 0 until bytes.length if bytes(i) == 0) {
      res.add(new String(bytes, start, i - start, Charset.defaultCharset()))
      start = i + 1
    }
    if (start < bytes.length)
      res.add(new String(bytes, start, bytes.length - start))
    res.toArray(new Array[String](0))
  }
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

  private def lines(path: Path): Array[String] = readOrNull(path) match {
    case null  => Array.empty
    case bytes => new String(bytes).split("\n")
  }

  private lazy val clockTicks: Long =
    unistd.sysconf(unistd._SC_CLK_TCK).toLong

  private lazy val bootMillis: Long =
    lines(new File("/proc/stat").toPath())
      .collectFirst {
        case l if l.startsWith("btime ") => l.substring(6).trim.toLong * 1000
      }
      .getOrElse(Unknown)

  override protected def stat(pid: Long, details: Boolean): Stat =
    readOrNull(proc(pid, "stat")) match {
      case null  => null
      case bytes =>
        // The command name in parentheses may contain any character
        val text = new String(bytes)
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
          new Stat(field(4), start, cpu, uid)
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
    readOrNull(proc(pid, "cmdline")) match {
      case null  => null
      case bytes => splitNul(bytes)
    }
}

/** macOS and the BSDs, see process_info.c */
private[process] object SysctlProcessTable extends UnixProcessTable {
  import ProcessTable._
  import SysctlProcessInfo._
  import UnixProcessTable._

  override protected def stat(pid: Long, details: Boolean): Stat = {
    val st = stackalloc[CStat]()
    if (SysctlProcessInfo.stat(pid.toInt, st, if (details) 1 else 0) != 0)
      null
    else new Stat(st._1, st._2, st._3, st._4)
  }

  override def list(): ju.List[Entry] = list(512)

  @tailrec private def list(cap: Int): ju.List[Entry] = {
    val pids, ppids = new Array[CInt](cap)
    val starts = new Array[CLongLong](cap)
    val n = SysctlProcessInfo.list(pids.at(0), ppids.at(0), starts.at(0), cap)
    if (n > cap) list(n + n / 4)
    else {
      val res = new ju.ArrayList[Entry](n max 0)
      for (i <- 0 until n)
        res.add(new Entry(pids(i).toLong, ppids(i).toLong, starts(i)))
      res
    }
  }

  override protected def executable(pid: Long): String =
    readBytes(SysctlProcessInfo.executable(pid.toInt, _, _)) match {
      case null  => null
      case bytes => new String(bytes, Charset.defaultCharset())
    }

  override protected def argv(pid: Long): Array[String] =
    readBytes(SysctlProcessInfo.arguments(pid.toInt, _, _)) match {
      case null  => null
      case bytes => splitNul(bytes)
    }

  // Calls `fill(buffer, length)`, which returns the full size of the data
  private def readBytes(fill: (Ptr[Byte], CLongLong) => CLongLong) = {
    var buf = new Array[Byte](1024)
    var n = fill(buf.at(0), buf.length)
    if (n > buf.length) {
      buf = new Array[Byte](n.toInt)
      n = fill(buf.at(0), buf.length)
    }
    if (n < 0 || n > buf.length) null
    else ju.Arrays.copyOf(buf, n.toInt)
  }
}

@extern
@define("__SCALANATIVE_JAVALIB_PROCESS_INFO")
private[process] object SysctlProcessInfo {

  /** ppid, start time (epoch millis), CPU time (nanos), uid; -1 if unknown */
  type CStat = CStruct4[CLongLong, CLongLong, CLongLong, CLongLong]

  /** 0 if `pid` is a live process, which is then described in `out`. CPU time
   *  is read only if `details` is non-zero.
   */
  @name("scalanative_process_stat")
  def stat(pid: CInt, out: Ptr[CStat], details: CInt): CInt = extern

  @name("scalanative_process_list")
  def list(
      pids: Ptr[CInt],
      ppids: Ptr[CInt],
      starts: Ptr[CLongLong],
      cap: CInt
  ): CInt = extern

  @name("scalanative_process_executable")
  def executable(pid: CInt, buf: Ptr[Byte], len: CLongLong): CLongLong =
    extern

  @name("scalanative_process_arguments")
  def arguments(pid: CInt, buf: Ptr[Byte], len: CLongLong): CLongLong = extern
}
