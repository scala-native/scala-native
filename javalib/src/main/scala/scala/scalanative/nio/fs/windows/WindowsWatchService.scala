package scala.scalanative.nio.fs.windows

import java.nio.charset.StandardCharsets
import java.nio.file.StandardWatchEventKinds._
import java.nio.file._
import java.util.WindowsHelperMethods.toWindowsPath
import java.util.concurrent.TimeUnit
import java.{util => ju}

import scala.scalanative.libc.stdlib
import scala.scalanative.libc.string.memset
import scala.scalanative.nio.fs.{AbstractWatchKey, AbstractWatchService}
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows.ErrorCodes._
import scala.scalanative.windows.ErrorHandlingApi.GetLastError
import scala.scalanative.windows.FileApi._
import scala.scalanative.windows.FileApiExt._
import scala.scalanative.windows.FileApiOps._
import scala.scalanative.windows.HandleApi._
import scala.scalanative.windows.HandleApiExt.INVALID_HANDLE_VALUE
import scala.scalanative.windows.IoApiSet._
import scala.scalanative.windows.MinWinBaseApi.OVERLAPPED
import scala.scalanative.windows.SynchApi.CreateEventW
import scala.scalanative.windows._

/** WatchService over ReadDirectoryChangesW. Each key keeps one overlapped read
 *  pending, completed into a shared I/O completion port that is drained by the
 *  threads calling `poll`, `take` or `pollEvents`, so no helper thread is used.
 */
private[windows] final class WindowsWatchService extends AbstractWatchService {
  import WindowsWatchService._

  private val stateLock = new Object
  private val keysById = new ju.HashMap[Long, WindowsWatchKey]()
  private val keysByFile = new ju.HashMap[WindowsFileKey, WindowsWatchKey]()
  private var nextKeyId = 1L

  // Pollers may run user code between drains, so they must not throttle
  // each other as active completion port threads.
  private val port: Handle = CreateIoCompletionPort(
    INVALID_HANDLE_VALUE,
    null,
    0.toUSize,
    Int.MaxValue.toUInt
  )
  if (port == null) throw WindowsException("CreateIoCompletionPort")

  private[windows] def register(
      dir: WindowsPath,
      events: Array[WatchEvent.Kind[_]],
      modifiers: Array[WatchEvent.Modifier]
  ): WatchKey = {
    val kinds = registeredKinds(events, modifiers)
    val pathName = dir.toString
    val handle = Zone.acquire { implicit z =>
      CreateFileW(
        toWindowsPath(dir.toAbsolutePath().toString),
        desiredAccess = FILE_LIST_DIRECTORY,
        shareMode = FILE_SHARE_ALL,
        securityAttributes = null,
        creationDisposition = OPEN_EXISTING,
        flagsAndAttributes = FILE_FLAG_BACKUP_SEMANTICS | FILE_FLAG_OVERLAPPED,
        templateFile = null
      )
    }
    if (handle == INVALID_HANDLE_VALUE) throw WindowsException.onPath(pathName)

    val fileKey =
      try {
        val info = stackalloc[ByHandleFileInformation]()
        if (!GetFileInformationByHandle(handle, info))
          throw WindowsException.onPath(pathName)
        if ((info.fileAttributes & FILE_ATTRIBUTE_DIRECTORY) == 0.toUInt)
          throw new NotDirectoryException(pathName)
        WindowsFileKey(
          volumeId = info.volumeSerialNumber.toLong,
          fileIndex = info.fileIndex.toLong
        )
      } catch {
        case t: Throwable =>
          CloseHandle(handle)
          throw t
      }

    stateLock.synchronized {
      val existing = keysByFile.get(fileKey)
      if (!isOpen() || existing != null) {
        CloseHandle(handle)
        checkOpen()
        existing.kinds = kinds
        existing
      } else {
        val id = nextKeyId
        nextKeyId += 1
        val key = new WindowsWatchKey(this, dir, id, handle, fileKey, kinds)
        val started =
          CreateIoCompletionPort(handle, port, id.toUSize, 0.toUInt) != null &&
            key.startRead()
        if (!started) {
          val err = GetLastError()
          key.release()
          throw WindowsException.onPathWithLastEror(pathName, err)
        }
        keysById.put(id, key)
        keysByFile.put(fileKey, key)
        key
      }
    }
  }

  // Called with stateLock held.
  private def remove(key: WindowsWatchKey): Unit =
    if (keysById.remove(key.id) != null) {
      keysByFile.remove(key.fileKey)
      key.release()
    }

  private[windows] def cancel(key: WindowsWatchKey): Unit =
    stateLock.synchronized(remove(key))

  override protected def awaitEvents(timeoutNanos: Long): Unit = {
    val bytes = stackalloc[DWord]()
    val keyId = stackalloc[CSize]()
    val overlapped = stackalloc[Ptr[OVERLAPPED]]()
    var timeoutMillis = TimeUnit.NANOSECONDS.toMillis(timeoutNanos + 999999L)
    var budget = MaxPacketsPerCall
    var running = isOpen()
    while (running) {
      val ok = GetQueuedCompletionStatus(
        port,
        bytes,
        keyId,
        overlapped,
        timeoutMillis.toUInt
      )
      val err = if (ok) 0.toUInt else GetLastError()
      if (!keyId != 0.toUSize && (ok || !overlapped != null))
        stateLock.synchronized {
          val key = keysById.get((!keyId).toLong)
          if (key != null) onCompletion(key, ok, !bytes, err)
        }
      budget -= 1
      running = (ok || !overlapped != null) && budget > 0 && isOpen()
      timeoutMillis = 0L
    }
  }

  // Called with stateLock held.
  private def onCompletion(
      key: WindowsWatchKey,
      ok: Boolean,
      bytes: DWord,
      err: DWord
  ): Unit = {
    val keepWatching =
      (ok || err == ERROR_NOTIFY_ENUM_DIR) && {
        if (ok && bytes > 0.toUInt) key.dispatchEvents()
        else key.signalEvent(OVERFLOW, null)
        key.startRead()
      }
    if (!keepWatching) {
      remove(key)
      key.signal()
    }
  }

  override protected def wakeup(): Unit =
    PostQueuedCompletionStatus(port, 0.toUInt, 0.toUSize, null)

  override protected def implClose(): Unit = stateLock.synchronized {
    keysById.values().forEach(_.release())
    keysById.clear()
    keysByFile.clear()
  }

  override protected def closeNative(): Unit = CloseHandle(port)
}

private object WindowsWatchService {
  final val BufferSize = 64 * 1024
  final val MaxPacketsPerCall = 64

  final val NotifyFilter =
    FILE_NOTIFY_CHANGE_FILE_NAME | FILE_NOTIFY_CHANGE_DIR_NAME |
      FILE_NOTIFY_CHANGE_ATTRIBUTES | FILE_NOTIFY_CHANGE_SIZE |
      FILE_NOTIFY_CHANGE_LAST_WRITE | FILE_NOTIFY_CHANGE_CREATION |
      FILE_NOTIFY_CHANGE_SECURITY
}

private[windows] final class WindowsWatchKey(
    service: WindowsWatchService,
    dir: WindowsPath,
    val id: Long,
    handle: Handle,
    val fileKey: WindowsFileKey,
    initialKinds: Set[WatchEvent.Kind[_]]
) extends AbstractWatchKey(service, dir, initialKinds) {
  import WindowsWatchService._

  private var released = false
  private val memory: Ptr[Byte] = stdlib
    .malloc(sizeof[OVERLAPPED] + BufferSize.toUSize)
    .asInstanceOf[Ptr[Byte]]
  if (memory == null) {
    CloseHandle(handle)
    throw new OutOfMemoryError("WatchKey buffer")
  }
  // Signalled when the pending read completes, so release() can wait for it.
  private val completed = CreateEventW(null, TRUE, FALSE, null)
  if (completed == null) {
    val failure = WindowsException("CreateEventW")
    stdlib.free(memory)
    CloseHandle(handle)
    throw failure
  }
  private val overlapped = memory.asInstanceOf[Ptr[OVERLAPPED]]
  private val buffer = memory + sizeof[OVERLAPPED]

  override protected def implCancel(): Unit = service.cancel(this)

  private[windows] def startRead(): Boolean = {
    memset(overlapped, 0, sizeof[OVERLAPPED])
    overlapped._4 = completed
    ReadDirectoryChangesW(
      handle,
      buffer,
      BufferSize.toUInt,
      watchSubtree = FALSE,
      NotifyFilter,
      null,
      overlapped,
      null
    )
  }

  private[windows] def dispatchEvents(): Unit = {
    val fs = dir.getFileSystem()
    var entry = buffer
    var more = true
    while (more) {
      val info = entry.asInstanceOf[Ptr[FileNotifyInformation]]
      val kind = info._2 match {
        case FILE_ACTION_ADDED | FILE_ACTION_RENAMED_NEW_NAME   => ENTRY_CREATE
        case FILE_ACTION_REMOVED | FILE_ACTION_RENAMED_OLD_NAME => ENTRY_DELETE
        case _                                                  => ENTRY_MODIFY
      }
      if (kinds.contains(kind)) {
        val name = fromCStringSlice(
          info.at4.asInstanceOf[CString],
          info._3.toUSize,
          StandardCharsets.UTF_16LE
        )
        signalEvent(kind, fs.getPath(name, Array.empty[String]))
      }
      val next = info._1
      if (next == 0.toUInt) more = false
      else entry += next.toLong
    }
  }

  /** Invalidates the key, cancels the pending read and waits for it so the
   *  kernel no longer uses the buffers, then frees them. Called with the
   *  service's stateLock held.
   */
  private[windows] def release(): Unit = if (!released) {
    released = true
    invalidate()
    if (CancelIoEx(handle, overlapped)) {
      val bytes = stackalloc[DWord]()
      GetOverlappedResult(handle, overlapped, bytes, TRUE)
    }
    CloseHandle(handle)
    CloseHandle(completed)
    stdlib.free(memory)
  }
}
