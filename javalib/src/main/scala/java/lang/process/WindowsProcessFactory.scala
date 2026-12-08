package java.lang.process

import java.io.FileDescriptor
import java.lang.ProcessBuilder._
import java.nio.file.WindowsException
import java.util.ScalaOps._

// Required only for cross-compilation with Scala 2
import scala.language.existentials

import scala.scalanative.runtime.io.WinOverlapped
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows._

import winnt.AccessRights._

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
    val (inRead, inWrite) =
      createPipeOrThrow(
        builder.redirectInput(),
        ConsoleApiExt.stdIn,
        isStdIn = true,
        "Couldn't create std input pipe."
      )
    val (outRead, outWrite) =
      createPipeOrThrow(
        builder.redirectOutput(),
        ConsoleApiExt.stdOut,
        isStdIn = false,
        "Couldn't create std output pipe."
      )
    val (errRead, errWrite) = {
      if (builder.redirectErrorStream()) (INVALID_HANDLE_VALUE, outWrite)
      else
        createPipeOrThrow(
          builder.redirectError(),
          ConsoleApiExt.stdErr,
          isStdIn = false,
          "Couldn't create std error pipe."
        )
    }

    val cmd = builder.command()
    val dir = toCWideStringUTF16LE(builder.directory().getAbsolutePath())
    val argv = toCWideStringUTF16LE(WindowsUtils.argvToCommand(cmd.iterator()))
    val envp = nullTerminatedBlock(builder.getEnvironmentAsList())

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

    def closePipesAndThrow(exception: Throwable): Nothing = {
      CloseHandle(inRead)
      CloseHandle(inWrite)
      CloseHandle(outRead)
      CloseHandle(outWrite)
      if (errWrite != outWrite) CloseHandle(errWrite)
      if (errRead != INVALID_HANDLE_VALUE) CloseHandle(errRead)
      throw exception
    }

    val attributeList =
      try createHandleListAttribute(inherited, inheritedCount)
      catch { case e: Throwable => closePipesAndThrow(e) }
    startupInfoEx.attributeList = attributeList

    val created =
      try
        CreateProcessW(
          applicationName = null,
          commandLine = argv,
          processAttributres = null,
          threadAttributes = null,
          inheritHandle = true,
          creationFlags = CREATE_UNICODE_ENVIRONMENT | CREATE_NO_WINDOW |
            EXTENDED_STARTUPINFO_PRESENT,
          environment = envp.asInstanceOf[Ptr[Byte]],
          currentDirectory = dir,
          startupInfo = startupInfo,
          processInformation = processInfo
        )
      finally DeleteProcThreadAttributeList(attributeList)

    if (created) {
      def toFileDescriptor(handle: Handle, readOnly: Boolean) =
        new FileDescriptor(handle, readOnly = readOnly)

      CloseHandle(inRead)
      CloseHandle(outWrite)
      // Same handle as outWrite when stderr is redirected to stdout
      if (errWrite != outWrite) CloseHandle(errWrite)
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
      closePipesAndThrow(
        WindowsException(s"Failed to create process for command: $cmd")
      )
    }
  }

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
    attributeList
  }

  private def createPipeOrThrow(
      redirect: Redirect,
      stdHandle: Handle,
      isStdIn: Boolean,
      msg: => String
  ): (Handle, Handle) =
    if (redirect.`type`() == ProcessBuilder.Redirect.Type.PIPE) {
      val (parent, child) = WinOverlapped.createPipe(parentReads = !isStdIn)
      val p = toHandle(parent)
      val c = toHandle(child)
      if (isStdIn) (c, p) else (p, c)
    } else createAnonymousPipe(redirect, stdHandle, isStdIn, msg)

  private def toHandle(h: Long): Handle =
    h.toPtr[Byte]

  private def createAnonymousPipe(
      redirect: Redirect,
      stdHandle: Handle,
      isStdIn: Boolean,
      msg: => String
  ): (Handle, Handle) = {
    val pipe: PipeHandles = !stackalloc[PipeHandles]()
    val pipeEnds @ (pipeRead, pipeWrite) = (pipe.at(readEnd), pipe.at(writeEnd))
    val pipeCreated =
      CreatePipe(pipeRead, pipeWrite, null, 0.toUInt)
    if (!pipeCreated)
      throw WindowsException(msg)

    val (childEnd, parentEnd) =
      if (isStdIn) pipeEnds
      else pipeEnds.swap

    setupRedirect(redirect, childEnd, stdHandle)

    SetHandleInformation(!childEnd, HANDLE_FLAG_INHERIT, 1.toUInt)
    SetHandleInformation(!parentEnd, HANDLE_FLAG_INHERIT, 0.toUInt)

    (!pipeRead, !pipeWrite)
  }

  @inline private def setupRedirect(
      redirect: ProcessBuilder.Redirect,
      childHandle: Ptr[Handle],
      stdHandle: Handle
  ): Unit = {

    @inline def openRedirectFd(
        access: DWord,
        disposition: DWord,
        flagsAndAttributes: DWord = FILE_ATTRIBUTE_NORMAL,
        sharing: DWord = FILE_SHARE_ALL
    ) = Zone.acquire { implicit z =>
      val handle = FileApi.CreateFileW(
        filename = toCWideStringUTF16LE(redirect.file().getAbsolutePath()),
        desiredAccess = access,
        shareMode = sharing,
        securityAttributes = null,
        creationDisposition = disposition,
        flagsAndAttributes = flagsAndAttributes,
        templateFile = null
      )
      if (handle == INVALID_HANDLE_VALUE) {
        throw WindowsException.onPath(redirect.file().toString())
      }
      handle
    }

    def duplicateOrThrow(handle: Handle, kind: String): Unit = {
      val hasSucceded = DuplicateHandle(
        sourceProcess = GetCurrentProcess(),
        source = handle,
        targetProcess = GetCurrentProcess(),
        target = childHandle,
        desiredAccess = 0.toUInt,
        inheritHandle = true,
        options = DUPLICATE_SAME_ACCESS
      )

      if (!hasSucceded) {
        throw WindowsException(s"Couldn't duplicate $kind file descriptor")
      }
    }

    redirect.`type`() match {
      case ProcessBuilder.Redirect.Type.PIPE => ()

      case ProcessBuilder.Redirect.Type.INHERIT =>
        duplicateOrThrow(stdHandle, "inherit")

      case ProcessBuilder.Redirect.Type.READ =>
        val fd = openRedirectFd(
          access = FILE_GENERIC_READ,
          disposition = OPEN_ALWAYS
        )
        duplicateOrThrow(fd, "read")

      case ProcessBuilder.Redirect.Type.WRITE =>
        val fd = openRedirectFd(
          access = FILE_GENERIC_WRITE,
          disposition = CREATE_ALWAYS
        )
        duplicateOrThrow(fd, "write")

      case ProcessBuilder.Redirect.Type.APPEND =>
        val fd = openRedirectFd(
          access = FILE_GENERIC_WRITE | FILE_APPEND_DATA,
          disposition = OPEN_ALWAYS
        )
        duplicateOrThrow(fd, "append")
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
