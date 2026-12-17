package java.lang.process

import java.nio.charset.StandardCharsets
import java.{util => ju}

import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows._

private[process] object WindowsProcessTable extends ProcessTable {
  import ErrorHandlingApi.GetLastError
  import HandleApi._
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
    if (handle == null) onError(GetLastError())
    else
      try fn(handle)
      finally CloseHandle(handle)
  }

  private def isRunning(handle: Handle): Boolean = {
    val exitCode = stackalloc[DWord]()
    GetExitCodeProcess(handle, exitCode) && !exitCode == STILL_ACTIVE
  }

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
    withProcess(pid, PROCESS_QUERY_LIMITED_INFORMATION) {
      // Protected processes cannot be opened, but are still listed.
      case ErrorCodes.ERROR_ACCESS_DENIED =>
        if (snapshotContains(pid)) Unknown else NotFound
      case _ => NotFound
    } { handle =>
      if (!isRunning(handle)) NotFound else times(handle)._1
    }

  override def parentPid(pid: Long): Long = {
    var res = -1L
    forEachProcess { entry =>
      if (entry.processId.toLong == pid) {
        res = entry.parentProcessId.toLong
        false
      } else true
    }
    res
  }

  private def snapshotContains(pid: Long): Boolean = {
    var found = false
    forEachProcess { entry =>
      found = entry.processId.toLong == pid
      !found
    }
    found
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
    val pids = new ju.ArrayList[Array[Long]]()
    forEachProcess { entry =>
      pids.add(Array(entry.processId.toLong, entry.parentProcessId.toLong))
      true
    }
    val res = new ju.ArrayList[Entry](pids.size())
    val it = pids.iterator()
    while (it.hasNext()) {
      val ids = it.next()
      val start = startTime(ids(0))
      if (start != NotFound) res.add(new Entry(ids(0), ids(1), start))
    }
    res
  }

  override def info(pid: Long): ProcessHandle.Info =
    withProcess(pid, PROCESS_QUERY_LIMITED_INFORMATION)(_ =>
      ProcessInfoImpl.empty
    ) { handle =>
      if (!isRunning(handle)) ProcessInfoImpl.empty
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
    val maxChars = 32768
    val chars = new Array[Char](maxChars)
    val buf = chars.at(0).asInstanceOf[Ptr[WChar]]
    val size = stackalloc[DWord]()
    !size = maxChars.toUInt
    if (!WinBaseApi.QueryFullProcessImageNameW(handle, 0.toUInt, buf, size))
      null
    else new String(chars, 0, (!size).toInt)
  }

  // DOMAIN\\user of the process token
  private def userName(handle: Handle): String = {
    import SecurityBaseApi._
    import WinBaseApi._
    val token = stackalloc[Handle]()
    if (!OpenProcessToken(handle, winnt.AccessToken.TOKEN_QUERY, token)) null
    else
      try {
        val size = stackalloc[DWord]()
        !size = 0.toUInt
        GetTokenInformation(
          !token,
          winnt.TokenInformationClass.TokenUser,
          null,
          0.toUInt,
          size
        )
        if (!size == 0.toUInt) null
        else {
          val data = stackalloc[Byte](!size)
          // TOKEN_USER starts with the SID pointer
          if (!GetTokenInformation(
                !token,
                winnt.TokenInformationClass.TokenUser,
                data,
                !size,
                size
              )) null
          else {
            val sid = !data.asInstanceOf[Ptr[SIDPtr]]
            val nameSize, domainSize = stackalloc[DWord]()
            !nameSize = 256.toUInt
            !domainSize = 256.toUInt
            val name = stackalloc[WChar](256)
            val domain = stackalloc[WChar](256)
            val use = stackalloc[winnt.SidNameUse]()
            if (!LookupAccountSidW(
                  null,
                  sid,
                  name,
                  nameSize,
                  domain,
                  domainSize,
                  use
                )) null
            else {
              val charset = StandardCharsets.UTF_16LE
              val user = fromCWideString(name, charset)
              val dom = fromCWideString(domain, charset)
              if (dom.isEmpty()) user else dom + "\\" + user
            }
          }
        }
      } finally CloseHandle(!token)
  }

  override def terminate(pid: Long, force: Boolean): Boolean =
    withProcess(pid, PROCESS_TERMINATE)(_ => false) { handle =>
      TerminateProcess(handle, 1.toUInt)
    }

  override def supportsNormalTermination: Boolean = false
}
