package scala.scalanative.nio.fs.windows

import java.nio.file.StandardWatchEventKinds._
import java.nio.file._
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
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
  private val keys = new ju.HashMap[Long, WindowsWatchKey]()
  private var nextKeyId = 1L

  private val port: Handle =
    CreateIoCompletionPort(INVALID_HANDLE_VALUE, null, 0.toUSize, 0.toUInt)
  if (port == null) throw WindowsException("CreateIoCompletionPort")

  // One reference held by the open service, one per thread using the port.
  private val portRefs = new AtomicInteger(1)
  private val waiters = new AtomicInteger(0)

  private def acquirePort(): Boolean = {
    var n = portRefs.get()
    while (n > 0) {
      if (portRefs.compareAndSet(n, n + 1)) return true
      n = portRefs.get()
    }
    false
  }

  private def releasePort(): Unit =
    if (portRefs.decrementAndGet() == 0) CloseHandle(port)

  private[windows] def register(
      dir: WindowsPath,
      events: Array[WatchEvent.Kind[_]],
      modifiers: Array[WatchEvent.Modifier]
  ): WatchKey = {
    if (modifiers.nonEmpty)
      throw new UnsupportedOperationException(
        s"Modifier not supported: ${modifiers.head.name()}"
      )
    var mask = 0
    events.foreach {
      case null         => throw new NullPointerException()
      case ENTRY_CREATE => mask |= CreateMask
      case ENTRY_DELETE => mask |= DeleteMask
      case ENTRY_MODIFY => mask |= ModifyMask
      case OVERFLOW     => ()
      case other        =>
        throw new UnsupportedOperationException(other.name())
    }
    if (mask == 0) throw new IllegalArgumentException("No events to register")
    checkOpen()

    val pathName = dir.toString
    val handle = Zone.acquire { implicit z =>
      CreateFileW(
        toCWideStringUTF16LE(pathName),
        desiredAccess = FILE_LIST_DIRECTORY,
        shareMode = FILE_SHARE_ALL,
        securityAttributes = null,
        creationDisposition = OPEN_EXISTING,
        flagsAndAttributes = FILE_FLAG_BACKUP_SEMANTICS | FILE_FLAG_OVERLAPPED,
        templateFile = null
      )
    }
    if (handle == INVALID_HANDLE_VALUE) throw WindowsException.onPath(pathName)

    val info = stackalloc[ByHandleFileInformation]()
    if (!GetFileInformationByHandle(handle, info)) {
      val err = GetLastError()
      CloseHandle(handle)
      throw WindowsException.onPathWithLastEror(pathName, err)
    }
    if ((info.fileAttributes & FILE_ATTRIBUTE_DIRECTORY) == 0.toUInt) {
      CloseHandle(handle)
      throw new NotDirectoryException(pathName)
    }
    val fileKey = (info.volumeSerialNumber.toLong, info.fileIndex.toLong)

    stateLock.synchronized {
      if (!isOpen()) {
        CloseHandle(handle)
        throw new ClosedWatchServiceException()
      }
      var existing: WindowsWatchKey = null
      val it = keys.values().iterator()
      while (existing == null && it.hasNext()) {
        val key = it.next()
        if (key.fileKey == fileKey) existing = key
      }
      if (existing != null) {
        CloseHandle(handle)
        existing.mask = mask
        existing
      } else {
        val id = nextKeyId
        nextKeyId += 1
        val key = new WindowsWatchKey(this, dir, id, handle, fileKey, mask)
        if (CreateIoCompletionPort(
              handle,
              port,
              id.toUSize,
              0.toUInt
            ) == null ||
            !key.startRead()) {
          val err = GetLastError()
          key.release()
          throw WindowsException.onPathWithLastEror(pathName, err)
        }
        keys.put(id, key)
        key
      }
    }
  }

  private[windows] def cancel(key: WindowsWatchKey): Unit =
    stateLock.synchronized {
      if (keys.remove(key.id) != null) key.release()
    }

  override protected def awaitEvents(timeoutNanos: Long): Unit = {
    if (!acquirePort()) return
    waiters.incrementAndGet()
    try {
      val bytes = stackalloc[DWord]()
      val keyId = stackalloc[CSize]()
      val overlapped = stackalloc[Ptr[OVERLAPPED]]()
      var timeoutMillis = TimeUnit.NANOSECONDS.toMillis(timeoutNanos + 999999L)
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
        if (!ok && !overlapped == null) running = false
        else if (!keyId != 0.toUSize) {
          stateLock.synchronized {
            val key = keys.get((!keyId).toLong)
            if (key != null) onCompletion(key, ok, !bytes, err)
          }
        }
        if (!isOpen()) running = false
        timeoutMillis = 0L
      }
    } finally {
      waiters.decrementAndGet()
      releasePort()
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
      if (ok || err == ERROR_NOTIFY_ENUM_DIR) {
        if (ok && bytes > 0.toUInt) key.dispatchEvents()
        else key.signalEvent(OVERFLOW, null)
        key.startRead()
      } else false
    if (!keepWatching) {
      keys.remove(key.id)
      key.invalidate()
      key.release()
      key.signal()
    }
  }

  override protected def wakeup(): Unit =
    if (waiters.get() > 0 && acquirePort()) {
      PostQueuedCompletionStatus(port, 0.toUInt, 0.toUSize, null)
      releasePort()
    }

  override protected def implClose(): Unit = {
    stateLock.synchronized {
      val it = keys.values().iterator()
      while (it.hasNext()) {
        val key = it.next()
        key.invalidate()
        key.release()
      }
      keys.clear()
    }
    var n = waiters.get()
    while (n > 0) {
      PostQueuedCompletionStatus(port, 0.toUInt, 0.toUSize, null)
      n -= 1
    }
    releasePort()
  }
}

private object WindowsWatchService {
  final val CreateMask = 1
  final val DeleteMask = 2
  final val ModifyMask = 4

  final val BufferSize = 64 * 1024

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
    val fileKey: (Long, Long),
    @volatile var mask: Int
) extends AbstractWatchKey(service, dir) {
  import WindowsWatchService._

  private var buffer: Ptr[Byte] =
    stdlib.malloc(BufferSize.toUSize).asInstanceOf[Ptr[Byte]]
  private var overlapped: Ptr[OVERLAPPED] =
    stdlib.malloc(sizeof[OVERLAPPED]).asInstanceOf[Ptr[OVERLAPPED]]
  // Signalled when the pending read completes, so release() can wait for it.
  private val completed = CreateEventW(null, true, false, null)

  override protected def implCancel(): Unit = service.cancel(this)

  private[windows] def startRead(): Boolean = {
    memset(overlapped, 0, sizeof[OVERLAPPED])
    overlapped._4 = completed
    ReadDirectoryChangesW(
      handle,
      buffer,
      BufferSize.toUInt,
      watchSubtree = false,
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
      val nameChars = (info._3 / 2.toUInt).toInt
      val namePtr = info.at4
      val chars = new Array[Char](nameChars)
      var i = 0
      while (i < nameChars) {
        chars(i) = namePtr(i).toChar
        i += 1
      }
      val (kind, bit) = info._2 match {
        case FILE_ACTION_ADDED | FILE_ACTION_RENAMED_NEW_NAME =>
          (ENTRY_CREATE, CreateMask)
        case FILE_ACTION_REMOVED | FILE_ACTION_RENAMED_OLD_NAME =>
          (ENTRY_DELETE, DeleteMask)
        case _ => (ENTRY_MODIFY, ModifyMask)
      }
      if ((mask & bit) != 0)
        signalEvent(kind, fs.getPath(new String(chars), Array.empty[String]))
      val next = info._1
      if (next == 0.toUInt) more = false
      else entry += next.toLong
    }
  }

  /** Cancels the pending read and waits for it, so the kernel no longer uses
   *  the buffers, then frees them. Called with the service's stateLock held.
   */
  private[windows] def release(): Unit = if (buffer != null) {
    if (CancelIoEx(handle, overlapped)) {
      val bytes = stackalloc[DWord]()
      GetOverlappedResult(handle, overlapped, bytes, true)
    }
    CloseHandle(handle)
    CloseHandle(completed)
    stdlib.free(buffer)
    stdlib.free(overlapped)
    buffer = null
    overlapped = null
  }
}
