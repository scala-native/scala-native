package java.lang.process

import java.io.{File, FileDescriptor, FileNotFoundException, IOException}
import java.lang.ProcessBuilder._
import java.nio.file.WindowsException
import java.util.ScalaOps._
import java.util.WindowsHelperMethods.toWindowsPath

// Required only for cross-compilation with Scala 2
import scala.language.existentials

import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows._

import winnt.AccessRights._

import ErrorHandlingApi.GetLastError
import FileApiExt._
import HandleApi._
import HandleApiExt._
import NamedPipeApi._
import ProcessThreadsApi._
import ProcessThreadsApiExt._
import ProcessThreadsApiOps._
import WinBaseApi._
import WinBaseApiOps._

private[process] object WindowsProcessFactory {
  type PipeHandles = CArray[Handle, Nat._2]
  private final val readEnd = 0
  private final val writeEnd = 1

  def apply(
      builder: ProcessBuilder
  ): GenericProcess = Zone.acquire { implicit z =>
    val cmd = builder.command()
    val isBatch = WindowsUtils.isBatchFile(cmd.get(0))
    val commandLine =
      if (isBatch) batchCommand(cmd)
      else WindowsUtils.argvToCommand(cmd.iterator())

    val opened = new OpenedHandles
    def closePipesAndThrow(exception: Throwable): Nothing = {
      opened.closeAll()
      throw exception
    }

    val (inRead, inWrite, outRead, outWrite, errRead, errWrite) =
      try {
        val (inRead, inWrite) = createChildHandles(
          builder.redirectInput(),
          ConsoleApiExt.stdIn,
          isStdIn = true,
          opened
        )
        val (outRead, outWrite) = createChildHandles(
          builder.redirectOutput(),
          ConsoleApiExt.stdOut,
          isStdIn = false,
          opened
        )
        val (errRead, errWrite) =
          if (builder.redirectErrorStream()) (INVALID_HANDLE_VALUE, outWrite)
          else
            createChildHandles(
              builder.redirectError(),
              ConsoleApiExt.stdErr,
              isStdIn = false,
              opened
            )
        (inRead, inWrite, outRead, outWrite, errRead, errWrite)
      } catch {
        case e: FileNotFoundException =>
          closePipesAndThrow(cannotRun(builder.command(), e.getMessage(), e))
        case e: Throwable => closePipesAndThrow(e)
      }

    val dir = toCWideStringUTF16LE(builder.directory().getAbsolutePath())
    val appName = if (isBatch) toCWideStringUTF16LE(cmdExe) else null
    val argv = toCWideStringUTF16LE(commandLine)
    val envp = nullTerminatedBlock(builder.getWindowsEnvironmentAsList())

    // stackalloc is documented as returning zeroed memory
    val processInfo = stackalloc[ProcessInformation]()
    val startupInfoEx = stackalloc[StartupInfoExW]()
    val startupInfo = startupInfoEx.startupInfo
    startupInfo.cb = sizeof[StartupInfoExW].toUInt
    startupInfo.stdInput = inRead
    startupInfo.stdOutput = outWrite
    startupInfo.stdError = errWrite
    startupInfo.flags = STARTF_USESTDHANDLES

    // Restrict inheritance to this child's own std handles, so that children
    // started concurrently from other threads cannot inherit them.
    val inherited = alloc[Handle](3)
    var inheritedCount = 0
    def addInherited(handle: Handle): Unit = {
      var i = 0
      var known = handle == null || handle == INVALID_HANDLE_VALUE
      while (!known && i < inheritedCount) {
        known = inherited(i) == handle
        i += 1
      }
      if (!known) {
        inherited(inheritedCount) = handle
        inheritedCount += 1
      }
    }
    addInherited(inRead)
    addInherited(outWrite)
    addInherited(errWrite)

    val attributeList =
      try createHandleListAttribute(inherited, inheritedCount)
      catch { case e: Throwable => closePipesAndThrow(e) }
    startupInfoEx.attributeList = attributeList

    var error = 0.toUInt
    val created =
      try {
        val ok = CreateProcessW(
          applicationName = appName,
          commandLine = argv,
          processAttributres = null,
          threadAttributes = null,
          inheritHandle = if (inheritedCount > 0) TRUE else FALSE,
          creationFlags = CREATE_UNICODE_ENVIRONMENT | CREATE_NO_WINDOW |
            EXTENDED_STARTUPINFO_PRESENT,
          environment = envp.asInstanceOf[Ptr[Byte]],
          currentDirectory = dir,
          startupInfo = startupInfo,
          processInformation = processInfo
        )
        if (!ok) error = GetLastError()
        ok
      } finally DeleteProcThreadAttributeList(attributeList)

    if (created) {
      def toFileDescriptor(handle: Handle, readOnly: Boolean) =
        new FileDescriptor(handle, readOnly = readOnly)

      opened.closeChildEnds()
      CloseHandle(processInfo.thread)

      val handle = new WindowsProcessHandle(
        processInfo.processId,
        processInfo.process,
        builder
      )
      new GenericProcess(handle) {
        override protected def fdIn =
          toFileDescriptor(inWrite, readOnly = false)
        override protected def fdOut =
          toFileDescriptor(outRead, readOnly = true)
        override protected def fdErr =
          toFileDescriptor(errRead, readOnly = true)
      }
    } else {
      closePipesAndThrow(createProcessFailed(cmd, error))
    }
  }

  // Passing a batch file to CreateProcess lets cmd.exe interpret its arguments.
  private def batchCommand(
      cmd: java.util.List[String]
  )(implicit z: Zone): String = {
    val batchFile = resolveBatchFile(cmd.get(0))
    if (batchFile == null)
      throw createProcessFailed(cmd, ErrorCodes.ERROR_FILE_NOT_FOUND)
    val args = cmd.subList(1, cmd.size()).iterator()
    try WindowsUtils.batchCommand(cmdExe, batchFile, args)
    catch {
      case e: IllegalArgumentException => throw cannotRun(cmd, e.getMessage())
    }
  }

  private def resolveBatchFile(program: String)(implicit z: Zone): String = {
    val name = WindowsUtils.stripTrailingDotsAndSpaces(program)
    if (name.exists(c => c == '\\' || c == '/' || c == ':')) {
      val file = new File(name)
      if (file.isFile()) file.getAbsolutePath() else null
    } else {
      val fileName = toCWideStringUTF16LE(name)
      SystemProperties
        .readWideString((size, buffer) =>
          ProcessEnvApi.SearchPathW(null, fileName, null, size, buffer, null)
        )
        .orNull
    }
  }

  private lazy val cmdExe: String = SystemProperties
    .readWideString((size, buffer) =>
      SysInfoApi.GetSystemDirectoryW(buffer, size)
    )
    .getOrElse(throw new IOException("Cannot locate the system directory")) +
    "\\cmd.exe"

  private def createProcessFailed(cmd: java.util.List[String], error: DWord) =
    cannotRun(cmd, s"CreateProcess error=$error, ${systemMessage(error)}")

  private def cannotRun(
      cmd: java.util.List[String],
      detail: String,
      cause: Throwable = null
  ) =
    new IOException(
      "Cannot run program \"" + cmd.get(0) + "\": " + detail,
      cause
    )

  private def systemMessage(error: DWord): String =
    ErrorHandlingApiOps.errorMessage(error).trim().stripSuffix(".")

  private def createHandleListAttribute(handles: Ptr[Handle], count: Int)(
      implicit z: Zone
  ): ProcThreadAttributeList = {
    val size = stackalloc[CSize]()
    InitializeProcThreadAttributeList(null, 1.toUInt, 0.toUInt, size)
    val words = (!size + sizeof[Long] - 1.toUSize) / sizeof[Long]
    val attributeList: ProcThreadAttributeList = alloc[Long](words)
    if (!InitializeProcThreadAttributeList(
          attributeList,
          1.toUInt,
          0.toUInt,
          size
        ))
      throw WindowsException("Couldn't initialize process attribute list")
    if (count > 0) {
      val updated = UpdateProcThreadAttribute(
        attributeList,
        0.toUInt,
        PROC_THREAD_ATTRIBUTE_HANDLE_LIST.toUSize,
        handles,
        sizeof[Handle] * count.toUSize,
        null,
        null
      )
      if (!updated) {
        DeleteProcThreadAttributeList(attributeList)
        throw WindowsException("Couldn't set inherited handles of the process")
      }
    }
    attributeList
  }

  /* Handles opened while starting a process: the child's ends are closed once
   * the child is created, the parent's ends only if starting it fails.
   */
  private final class OpenedHandles {
    private val childEnds = new java.util.ArrayList[Handle](3)
    private val parentEnds = new java.util.ArrayList[Handle](3)

    def child(handle: Handle): Handle = { childEnds.add(handle); handle }
    def parent(handle: Handle): Handle = { parentEnds.add(handle); handle }

    def closeChildEnds(): Unit = {
      childEnds.forEach(CloseHandle(_))
      childEnds.clear()
    }

    def closeAll(): Unit = {
      closeChildEnds()
      parentEnds.forEach(CloseHandle(_))
      parentEnds.clear()
    }
  }

  /* Returns the (read, write) handles of one std stream. The child's end is
   * inheritable; the parent's end is INVALID_HANDLE_VALUE unless redirect is
   * a PIPE.
   */
  private def createChildHandles(
      redirect: Redirect,
      stdHandle: Handle,
      isStdIn: Boolean,
      opened: OpenedHandles
  ): (Handle, Handle) = {
    def withoutParentEnd(child: Handle) =
      if (isStdIn) (child, INVALID_HANDLE_VALUE)
      else (INVALID_HANDLE_VALUE, child)

    def duplicateInheritable(handle: Handle, kind: String): Handle = {
      val target = stackalloc[Handle]()
      val hasSucceded = DuplicateHandle(
        sourceProcess = GetCurrentProcess(),
        source = handle,
        targetProcess = GetCurrentProcess(),
        target = target,
        desiredAccess = 0.toUInt,
        inheritHandle = TRUE,
        options = DUPLICATE_SAME_ACCESS
      )
      if (!hasSucceded)
        throw WindowsException(s"Couldn't duplicate $kind file descriptor")
      opened.child(!target)
    }

    def openFile(access: DWord, disposition: DWord, kind: String): Handle = {
      val handle = Zone.acquire { implicit z =>
        val file = redirect.file()
        FileApi.CreateFileW(
          filename =
            if (file.getPath().equalsIgnoreCase("NUL"))
              toCWideStringUTF16LE("\\\\.\\NUL")
            else toWindowsPath(file.getAbsolutePath()),
          desiredAccess = access,
          shareMode = FILE_SHARE_ALL,
          securityAttributes = null,
          creationDisposition = disposition,
          flagsAndAttributes = FILE_ATTRIBUTE_NORMAL,
          templateFile = null
        )
      }
      if (handle == INVALID_HANDLE_VALUE)
        throw new FileNotFoundException(
          s"${redirect.file().getPath()} (${systemMessage(GetLastError())})"
        )
      try duplicateInheritable(handle, kind)
      finally CloseHandle(handle)
    }

    redirect.`type`() match {
      case Redirect.Type.PIPE =>
        val pipe: PipeHandles = !stackalloc[PipeHandles]()
        if (!CreatePipe(pipe.at(readEnd), pipe.at(writeEnd), null, 0.toUInt))
          throw WindowsException(
            if (isStdIn) "Couldn't create std input pipe"
            else "Couldn't create std output pipe"
          )
        val (read, write) = (pipe(readEnd), pipe(writeEnd))
        val (childEnd, parentEnd) =
          if (isStdIn) (read, write) else (write, read)
        opened.child(childEnd)
        opened.parent(parentEnd)
        if (!SetHandleInformation(childEnd, HANDLE_FLAG_INHERIT, 1.toUInt))
          throw WindowsException("Couldn't make pipe handle inheritable")
        (read, write)

      case Redirect.Type.INHERIT =>
        if (stdHandle == null || stdHandle == INVALID_HANDLE_VALUE)
          withoutParentEnd(null)
        else withoutParentEnd(duplicateInheritable(stdHandle, "inherit"))

      case Redirect.Type.READ =>
        withoutParentEnd(openFile(FILE_GENERIC_READ, OPEN_EXISTING, "read"))

      case Redirect.Type.WRITE =>
        withoutParentEnd(openFile(FILE_GENERIC_WRITE, CREATE_ALWAYS, "write"))

      case Redirect.Type.APPEND =>
        withoutParentEnd(
          openFile(FILE_GENERIC_WRITE | FILE_APPEND_DATA, OPEN_ALWAYS, "append")
        )
    }
  }

  @inline private def nullTerminatedBlock(
      list: java.util.List[String]
  )(implicit z: Zone): CWString = {
    val NUL = 0.toChar.toString
    val block = toCWideStringUTF16LE(list.scalaOps.mkString("", NUL, NUL))

    list.add("")
    val totalSize = list.scalaOps.foldLeft(0)(_ + _.size + 1) - 1
    val blockEnd = block + totalSize
    assert(!blockEnd == 0, s"not null terminated got ${!blockEnd}")
    assert(
      !(blockEnd - 1) == 0,
      s"not null terminated -1, got ${!(blockEnd - 1)}"
    )

    block
  }
}
