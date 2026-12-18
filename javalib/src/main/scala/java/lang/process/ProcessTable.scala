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
  def startTime(pid: Long): Long

  /** The live process, or null. */
  def entry(pid: Long): ProcessTable.Entry

  /** Snapshot of all live processes. */
  def list(): ju.List[ProcessTable.Entry]

  /** Info of a live process, or null. */
  def info(pid: Long): ProcessInfoImpl

  def terminate(pid: Long, force: Boolean): Boolean

  def supportsNormalTermination: Boolean
}

private[process] object ProcessTable {
  final val Unknown = -1L
  final val NotFound = Long.MinValue

  final class Entry(val pid: Long, val ppid: Long, val start: Long)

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
    userName: String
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
    val sb = new java.lang.StringBuilder("[")
    def add(name: String, value: AnyRef): Unit = {
      if (sb.length() > 1) sb.append(", ")
      sb.append(name).append(": ").append(value)
    }
    if (userName != null) add("user", user())
    if (cmd != null) add("cmd", cmd)
    if (args != null)
      add("args", ju.Arrays.toString(args.asInstanceOf[Array[AnyRef]]))
    sb.append("]").toString()
  }
}

private[process] object ProcessInfoImpl {
  val empty: ProcessInfoImpl =
    new ProcessInfoImpl(null, null, null, -1L, -1L, null)

  def commandLine(cmd: String, args: Array[String]): String =
    if (cmd == null || args == null) null
    else if (args.isEmpty) cmd
    else args.mkString(cmd + " ", " ", "")
}
