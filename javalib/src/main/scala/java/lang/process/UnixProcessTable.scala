package java.lang.process

import java.nio.charset.Charset
import java.nio.file.{Files, Path, Paths}
import java.{util => ju}

import scala.scalanative.libc.{signal => csig}
import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.posix.{pwd, signal => psig, unistd}
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._

private[process] object UnixProcessTable extends ProcessTable {
  import ProcessTable._

  /** ppid, start time (epoch millis), CPU time (nanos), uid; -1 if unknown */
  final class Stat(
      val ppid: Long,
      val start: Long,
      val cpuNanos: Long,
      val uid: Long
  )

  private def validPid(pid: Long): Boolean = pid >= 0 && pid <= Int.MaxValue

  private def stat(pid: Long): Stat =
    if (!validPid(pid)) null
    else if (LinktimeInfo.isLinux) ProcFs.stat(pid)
    else SysctlTable.stat(pid)

  override def currentPid(): Long = unistd.getpid().toLong

  override def startTime(pid: Long): Long = stat(pid) match {
    case null => NotFound
    case st   => st.start
  }

  override def parentPid(pid: Long): Long = stat(pid) match {
    case null => -1L
    case st   => st.ppid
  }

  override def list(): ju.List[Entry] =
    if (LinktimeInfo.isLinux) ProcFs.list()
    else SysctlTable.list()

  override def info(pid: Long): ProcessHandle.Info = {
    val st = stat(pid)
    if (st == null) ProcessInfoImpl.empty
    else {
      val (cmd, argv) =
        if (LinktimeInfo.isLinux) (ProcFs.executable(pid), ProcFs.argv(pid))
        else (SysctlTable.executable(pid), SysctlTable.argv(pid))
      val args =
        if (argv == null || argv.isEmpty) null
        else ju.Arrays.copyOfRange(argv, 1, argv.length)
      val cmdLine =
        if (cmd != null) ProcessInfoImpl.commandLine(cmd, args)
        else if (argv != null && argv.nonEmpty) argv.mkString(" ")
        else null
      new ProcessInfoImpl(cmd, args, cmdLine, st.start, st.cpuNanos, user(st))
    }
  }

  private def user(st: Stat): String =
    if (st.uid < 0) null
    else {
      val buf = stackalloc[pwd.passwd]()
      if (pwd.getpwuid(st.uid.toUInt, buf) == 0 && buf._1 != null)
        fromCString(buf._1)
      else st.uid.toString
    }

  override def terminate(pid: Long, force: Boolean): Boolean =
    validPid(pid) &&
      psig.kill(pid.toInt, if (force) psig.SIGKILL else csig.SIGTERM) == 0

  override def supportsNormalTermination: Boolean = true

  // Arguments separated (and terminated) by NUL
  private def splitNul(bytes: Array[Byte]): Array[String] = {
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

  /** Linux /proc */
  private object ProcFs {
    private def proc(pid: Long, file: String): Path =
      Paths.get("/proc", pid.toString, file)

    private def readOrNull(path: Path): Array[Byte] =
      try Files.readAllBytes(path)
      catch { case _: Exception => null }

    private lazy val clockTicks: Long =
      unistd.sysconf(unistd._SC_CLK_TCK).toLong

    private lazy val bootMillis: Long = {
      val lines = readOrNull(Paths.get("/proc/stat")) match {
        case null  => Array.empty[String]
        case bytes => new String(bytes).split("\n")
      }
      lines
        .collectFirst {
          case l if l.startsWith("btime ") => l.substring(6).trim.toLong * 1000
        }
        .getOrElse(Unknown)
    }

    def stat(pid: Long): Stat = readOrNull(proc(pid, "stat")) match {
      case null  => null
      case bytes =>
        // The command name in parentheses may contain any character
        val text = new String(bytes)
        val fields = text.substring(text.lastIndexOf(')') + 2).split(' ')
        // fields(0) is field 3 of proc_pid_stat(5)
        def field(n: Int): Long = fields(n - 3).toLong
        if (fields.length < 20 || fields(0) == "Z" || fields(0) == "X") null
        else {
          val ticks = clockTicks
          val start =
            if (ticks <= 0 || bootMillis == Unknown) Unknown
            else bootMillis + field(22) * 1000 / ticks
          val cpu =
            if (ticks <= 0) Unknown
            else (field(14) + field(15)) * (1000000000L / ticks)
          // Effective uid, the second value of the Uid line
          val uid = readOrNull(proc(pid, "status")) match {
            case null  => Unknown
            case bytes =>
              new String(bytes)
                .split("\n")
                .collectFirst {
                  case l if l.startsWith("Uid:") =>
                    l.substring(4).trim.split("\\s+")(1).toLong
                }
                .getOrElse(Unknown)
          }
          new Stat(field(4), start, cpu, uid)
        }
    }

    def list(): ju.List[Entry] = {
      val res = new ju.ArrayList[Entry]()
      val dirs = Paths.get("/proc").toFile().list()
      if (dirs != null) dirs.foreach { name =>
        if (name.nonEmpty && name.forall(Character.isDigit)) {
          val pid = name.toLong
          val st = stat(pid)
          if (st != null) res.add(new Entry(pid, st.ppid, st.start))
        }
      }
      res
    }

    def executable(pid: Long): String =
      try Files.readSymbolicLink(proc(pid, "exe")).toString
      catch { case _: Exception => null }

    def argv(pid: Long): Array[String] =
      readOrNull(proc(pid, "cmdline")) match {
        case null  => null
        case bytes => splitNul(bytes)
      }
  }

  /** macOS and the BSDs, see process_info.c */
  private object SysctlTable {
    import SysctlProcessInfo._

    def stat(pid: Long): Stat = {
      val st = stackalloc[CStat]()
      if (SysctlProcessInfo.stat(pid.toInt, st) != 0) null
      else new Stat(st._1, st._2, st._3, st._4)
    }

    def list(): ju.List[Entry] = {
      var cap = 512
      while (true) {
        val pids, ppids = new Array[CInt](cap)
        val starts = new Array[CLongLong](cap)
        val n =
          SysctlProcessInfo.list(pids.at(0), ppids.at(0), starts.at(0), cap)
        if (n < 0) return ju.Collections.emptyList()
        if (n <= cap) {
          val res = new ju.ArrayList[Entry](n)
          for (i <- 0 until n)
            res.add(new Entry(pids(i).toLong, ppids(i).toLong, starts(i)))
          return res
        }
        cap = n + n / 4
      }
      throw new IllegalStateException() // unreachable
    }

    def executable(pid: Long): String =
      readBytes(SysctlProcessInfo.executable(pid.toInt, _, _)) match {
        case null  => null
        case bytes => new String(bytes, Charset.defaultCharset())
      }

    def argv(pid: Long): Array[String] =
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
}

@extern
@define("__SCALANATIVE_JAVALIB_PROCESS_INFO")
private[process] object SysctlProcessInfo {

  /** ppid, start time (epoch millis), CPU time (nanos), uid; -1 if unknown */
  type CStat = CStruct4[CLongLong, CLongLong, CLongLong, CLongLong]

  /** 0 if `pid` is a live process, which is then described in `out`. */
  @name("scalanative_process_stat")
  def stat(pid: CInt, out: Ptr[CStat]): CInt = extern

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
