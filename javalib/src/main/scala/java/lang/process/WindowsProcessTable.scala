package java.lang.process

import java.nio.file.WindowsException
import java.util.WindowsHelperMethods
import java.{util => ju}

import scala.scalanative.nio.fs.windows.WindowsUserPrincipal
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows._

private[process] object WindowsProcessTable extends ProcessTable {
  import ErrorHandlingApi.GetLastError
  import HandleApi._
  import HandleApiExt._
  import MinWinBaseApi.FileTimeStruct
  import MinWinBaseApiOps._
  import ProcessTable._
  import ProcessThreadsApi._
  import ProcessThreadsApiExt._
  import TlHelp32Api._
  import TlHelp32ApiExt._
  import TlHelp32ApiOps._

  override def currentPid(): Long = GetCurrentProcessId().toLong

  private def validPid(pid: Long): Boolean = pid >= 0 && pid <= 0xffffffffL

  private def withProcess[T](pid: Long, access: DWord)(
      onError: DWord => T
  )(fn: Handle => T): T = {
    val handle =
      if (validPid(pid)) OpenProcess(access, 0, pid.toUInt) else null
    if (handle == null)
      onError(
        if (validPid(pid)) GetLastError()
        else ErrorCodes.ERROR_INVALID_PARAMETER
      )
    else
      try fn(handle)
      finally CloseHandle(handle)
  }

  // Signaled once exited; an exit code can equal STILL_ACTIVE
  private def isRunning(handle: Handle): Boolean =
    SynchApi.WaitForSingleObject(handle, 0.toUInt) == SynchApiExt.WAIT_TIMEOUT

  private val QueryAccess =
    PROCESS_QUERY_LIMITED_INFORMATION | winnt.AccessRights.SYNCHRONIZE

  // Creation time in epoch millis and CPU time in nanos
  private def times(handle: Handle): (Long, Long) = {
    val creation, exit, kernel, user = stackalloc[FileTimeStruct]()
    if (!GetProcessTimes(handle, creation, exit, kernel, user))
      (Unknown, Unknown)
    else
      (
        FileTimeOps.toUnixEpochMillis(creation.fileTime),
        (kernel.fileTime + user.fileTime).toLong * FileTimeOps.EpochInterval
      )
  }

  override def startTime(pid: Long): Long =
    withProcess(pid, QueryAccess) {
      // Protected processes exist, but cannot be opened
      case ErrorCodes.ERROR_ACCESS_DENIED => Unknown
      case _                              => NotFound
    } { handle =>
      if (!isRunning(handle)) NotFound else times(handle)._1
    }

  override def entry(pid: Long): Entry = {
    var res: Entry = null
    forEachProcess { e =>
      val found = e.processId.toLong == pid
      if (found) res = toEntry(e)
      !found
    }
    res
  }

  // null if the process is gone
  private def toEntry(e: Ptr[ProcessEntry32W]): Entry = {
    val pid = e.processId.toLong
    val start = startTime(pid)
    if (start == NotFound) null
    else new Entry(pid, e.parentProcessId.toLong, start)
  }

  // Calls `fn` for each process until it returns false
  private def forEachProcess(fn: Ptr[ProcessEntry32W] => Boolean): Unit = {
    val snapshot = CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0.toUInt)
    if (snapshot != INVALID_HANDLE_VALUE) {
      try {
        val entry = stackalloc[ProcessEntry32W]()
        entry.size = sizeof[ProcessEntry32W].toUInt
        var more = Process32FirstW(snapshot, entry)
        while (more && fn(entry)) more = Process32NextW(snapshot, entry)
      } finally CloseHandle(snapshot)
    }
  }

  override def list(): ju.List[Entry] = {
    val res = new ju.ArrayList[Entry]()
    forEachProcess { e =>
      val entry = toEntry(e)
      if (entry != null) res.add(entry)
      true
    }
    res
  }

  override def info(pid: Long): ProcessInfoImpl =
    withProcess[ProcessInfoImpl](pid, QueryAccess)(_ => null) { handle =>
      if (!isRunning(handle)) null
      else {
        val (start, cpu) = times(handle)
        new ProcessInfoImpl(
          imageName(handle),
          null,
          null,
          start,
          cpu,
          userName(handle)
        )
      }
    }

  private def imageName(handle: Handle): String = {
    // Retries with a larger buffer for long paths
    def query(maxChars: Int): String = {
      val chars = new Array[Char](maxChars)
      val size = stackalloc[DWord]()
      !size = maxChars.toUInt
      val buf = chars.at(0).asInstanceOf[Ptr[WChar]]
      if (WinBaseApi.QueryFullProcessImageNameW(handle, 0.toUInt, buf, size))
        new String(chars, 0, (!size).toInt)
      else if (maxChars < 32768 &&
          GetLastError() == ErrorCodes.ERROR_INSUFFICIENT_BUFFER)
        query(32768)
      else null
    }
    query(512)
  }

  // Account of the process token, as domain and user name
  private def userName(handle: Handle): String = {
    val token = stackalloc[Handle]()
    if (!OpenProcessToken(handle, winnt.AccessToken.TOKEN_QUERY, token)) null
    else
      try
        Zone.acquire { implicit z =>
          WindowsHelperMethods.withTokenInformation(
            !token,
            winnt.TokenInformationClass.TokenUser
          ) { (data: Ptr[winnt.SidAndAttributes]) =>
            WindowsUserPrincipal(data._1).getName()
          }
        }
      catch { case _: WindowsException => null }
      finally CloseHandle(!token)
  }

  // Checked on the handle terminated, so a reused pid is not killed
  override def terminate(
      pid: Long,
      startMillis: Long,
      force: Boolean
  ): Boolean = {
    val access = PROCESS_TERMINATE | QueryAccess
    withProcess(pid, access)(_ => false) { handle =>
      // Fails closed: an unknown start time cannot rule out a reused pid
      startMillis != Unknown && isRunning(handle) &&
      times(handle)._1 == startMillis &&
      TerminateProcess(handle, 1.toUInt)
    }
  }

  override def supportsNormalTermination: Boolean = false
}
