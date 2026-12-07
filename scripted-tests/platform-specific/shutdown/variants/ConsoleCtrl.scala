import java.nio.file.{Files, Paths}

import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows.ConsoleApi._
import scala.scalanative.windows.ConsoleApiExt._
import scala.scalanative.windows.HandleApi._
import scala.scalanative.windows.ProcessThreadsApi._
import scala.scalanative.windows.ProcessThreadsApiExt._
import scala.scalanative.windows.ProcessThreadsApiOps._
import scala.scalanative.windows.SynchApi._
import scala.scalanative.windows.SynchApiExt._
import scala.scalanative.windows._

@link("user32")
@extern
object Win32 {
  def AttachConsole(processId: DWord): Boolean = extern
  def FreeConsole(): Boolean = extern
  def GenerateConsoleCtrlEvent(event: DWord, processGroupId: DWord): Boolean =
    extern
  def GetConsoleWindow(): Handle = extern
  def PostMessageW(
      window: Handle,
      msg: UInt,
      wParam: CSize,
      lParam: CSSize
  ): CInt = extern
}

object ConsoleCtrl {
  import Win32._

  final val WM_CLOSE = 0x0010.toUInt

  def main(args: Array[String]): Unit =
    if (!isWindows) println("skipped")
    else if (args(0) == "child") child(args(1), args(2), args(3))
    else Seq("c", "break", "close").foreach(parent(args(0), _))

  def child(mode: String, ready: String, started: String): Unit = {
    Runtime.getRuntime.addShutdownHook(new Thread(() => {
      Files.createFile(Paths.get(started))
      println(s"hook start $mode")
      Thread.sleep(1000)
      println(s"hook done $mode")
    }))
    Files.createFile(Paths.get(ready))
    Thread.sleep(60000)
    println(s"not interrupted $mode")
  }

  def awaitFile(path: String): Unit = {
    val deadline = System.nanoTime() + 60L * 1000000000L
    while (!Files.exists(Paths.get(path))) {
      assert(System.nanoTime() < deadline, s"timeout waiting for $path")
      Thread.sleep(20)
    }
  }

  def attached[T](pid: DWord)(body: => T): T = {
    FreeConsole()
    assert(AttachConsole(pid), "AttachConsole")
    try body
    finally FreeConsole()
  }

  def sendEvent(mode: String, pid: DWord): Unit = attached(pid) {
    mode match {
      case "close" =>
        val window = GetConsoleWindow()
        assert(window != null, "GetConsoleWindow")
        assert(PostMessageW(window, WM_CLOSE, 0.toUSize, 0.toSize) != 0)
      case _ =>
        SetConsoleCtrlHandler(null, add = true)
        // CTRL_C_EVENT reaches the whole console, here only the child
        val (event, group) =
          if (mode == "c") (CTRL_C_EVENT, 0.toUInt)
          else (CTRL_BREAK_EVENT, pid)
        assert(GenerateConsoleCtrlEvent(event, group), "GenerateConsoleCtrl")
    }
  }

  def parent(self: String, mode: String): Unit = Zone.acquire { implicit z =>
    val dir = Files.createTempDirectory("console-ctrl")
    val ready = dir.resolve("ready").toString
    val started = dir.resolve("started").toString
    def quote(s: String) = "\"" + s + "\""
    val cmd = Seq(quote(self), "child", mode, quote(ready), quote(started))
      .mkString(" ")
    val startup = alloc[StartupInfoW]()
    startup.cb = sizeOf[StartupInfoW].toUInt
    startup.flags = STARTF_USESTDHANDLES
    startup.stdInput = ConsoleApiExt.stdIn
    startup.stdOutput = ConsoleApiExt.stdOut
    startup.stdError = ConsoleApiExt.stdErr
    val flags = mode match {
      // A new process group ignores CTRL_C_EVENT
      case "c"     => CREATE_NO_WINDOW
      case "break" => CREATE_NO_WINDOW | CREATE_NEW_PROCESS_GROUP
      case "close" =>
        startup.flags = startup.flags | STARTF_USESHOWWINDOW
        startup.showWindow = 0.toUShort // SW_HIDE
        CREATE_NEW_CONSOLE
    }
    // The child inherits whether CTRL_C_EVENT is ignored
    SetConsoleCtrlHandler(null, add = false)
    val info = alloc[ProcessInformation]()
    assert(
      CreateProcessW(
        null,
        toCWideStringUTF16LE(cmd),
        null,
        null,
        true,
        flags,
        null,
        null,
        startup,
        info
      ),
      "CreateProcessW"
    )
    awaitFile(ready)
    sendEvent(mode, info.processId)
    if (mode != "close") {
      awaitFile(started)
      sendEvent(mode, info.processId)
    }
    assert(WaitForSingleObject(info.process, 60000.toUInt) == WAIT_OBJECT_0)
    val code = stackalloc[DWord]()
    assert(GetExitCodeProcess(info.process, code))
    println(s"exit $mode ${(!code).toInt}")
    CloseHandle(info.process)
    CloseHandle(info.thread)
  }
}
