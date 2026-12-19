package java.lang.process

import java.time.{Duration, Instant}
import java.util.Optional
import java.{util => ju}

import scala.scalanative.meta.LinktimeInfo

/** Queries of the operating system process table, for any pid. */
private[process] abstract class ProcessTable {
  def currentPid(): Long

  /** Start time in epoch millis, [[ProcessTable.Unknown]], or
   *  [[ProcessTable.NotFound]] if there is no such live process.
   */
  def startTime(pid: Long): Long = entry(pid) match {
    case null => ProcessTable.NotFound
    case e    => e.start
  }

  /** The live process, or null. */
  def entry(pid: Long): ProcessTable.Entry

  /** Snapshot of all live processes. */
  def list(): ju.List[ProcessTable.Entry]

  /** Info of a live process, or null. */
  def info(pid: Long): ProcessInfoImpl

  /** Terminates `pid` if it started at `startMillis`, or [[Unknown]]. Only
   *  Windows checks the start time on the handle it terminates; a Unix kill is
   *  by pid alone.
   */
  def terminate(pid: Long, startMillis: Long, force: Boolean): Boolean

  def supportsNormalTermination: Boolean
}

private[process] object ProcessTable {
  final val Unknown = -1L
  final val NotFound = Long.MinValue

  /** Start time in epoch millis, CPU time in nanos; [[Unknown]] if not read */
  final class Entry(
      val pid: Long,
      val ppid: Long,
      val start: Long,
      val cpuNanos: Long = Unknown,
      val uid: Long = Unknown
  )

  val instance: ProcessTable =
    if (LinktimeInfo.isWindows) WindowsProcessTable
    else if (LinktimeInfo.isLinux) LinuxProcessTable
    else SysctlProcessTable

  /** Whether a start time read now may belong to a process started at
   *  `expected`.
   */
  def sameStart(expected: Long, actual: Long): Boolean =
    actual != NotFound &&
      (expected == Unknown || actual == Unknown || expected == actual)

  /** False if the child started before the parent: one of the pids was reused.
   */
  def mayBeChild(childStart: Long, parentStart: Long): Boolean =
    childStart == Unknown || parentStart == Unknown ||
      childStart >= parentStart
}

/* java.time is not part of javalib: Instant and Duration are only created
 * when asked for, so that programs not using them still link.
 */
private[process] final class ProcessInfoImpl(
    cmd: String,
    args: Array[String],
    cmdLine: String,
    val startMillis: Long,
    val cpuNanos: Long,
    val userName: String
) extends ProcessHandle.Info {
  override def command(): Optional[String] = Optional.ofNullable(cmd)
  override def arguments(): Optional[Array[String]] =
    if (args == null) Optional.empty() else Optional.of(args.clone())
  override def commandLine(): Optional[String] = Optional.ofNullable(cmdLine)
  override def startInstant(): Optional[Instant] =
    if (startMillis < 0) Optional.empty()
    else Optional.of(Instant.ofEpochMilli(startMillis))
  override def totalCpuDuration(): Optional[Duration] =
    if (cpuNanos < 0) Optional.empty()
    else Optional.of(Duration.ofNanos(cpuNanos))
  override def user(): Optional[String] = Optional.ofNullable(userName)

  override def toString(): String = {
    val argsText = arguments().map[String] { a =>
      ju.Arrays.toString(a.asInstanceOf[Array[AnyRef]])
    }
    s"[user: ${user()}, cmd: ${command()}, args: $argsText]"
  }
}

private[process] object ProcessInfoImpl {
  val empty: ProcessInfoImpl =
    new ProcessInfoImpl(null, null, null, -1L, -1L, null)

  /** Command and arguments as given to the builder, the rest from `os`, the
   *  info of the live child, or null.
   */
  def ofChild(
      command: ju.List[String],
      os: ProcessInfoImpl,
      createdAtMillis: Long
  ): ProcessInfoImpl = {
    val size = command.size()
    val cmd = if (size == 0) null else command.get(0)
    val args =
      if (size == 0) null
      else command.subList(1, size).toArray(new Array[String](size - 1))
    val alive = os != null
    new ProcessInfoImpl(
      cmd,
      args,
      commandLine(cmd, args),
      if (alive && os.startMillis >= 0) os.startMillis else createdAtMillis,
      if (alive) os.cpuNanos else -1L,
      if (alive) os.userName else System.getProperty("user.name")
    )
  }

  def commandLine(cmd: String, args: Array[String]): String =
    if (cmd == null || args == null) null else (cmd +: args).mkString(" ")
}
