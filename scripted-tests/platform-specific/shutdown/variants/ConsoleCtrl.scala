import java.nio.file.{Files, Paths}
import java.util.concurrent.TimeUnit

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
import scala.scalanative.windows.WinUserApi._
import scala.scalanative.windows.WinUserApiExt._
import scala.scalanative.windows._

object ConsoleCtrl {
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

  def awaitFile(path: String, seconds: Int): Boolean = {
    val file = Paths.get(path)
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds)
    while (!Files.exists(file) && System.nanoTime() < deadline)
      Thread.sleep(20)
    Files.exists(file)
  }

  // The child may exit at any time once its hook has started
  def attached[T](pid: DWord, exited: => Boolean)(body: => T): Option[T] = {
    FreeConsole()
    if (!AttachConsole(pid)) {
      assert(exited, "AttachConsole")
      None
    } else
      try Some(body)
      finally FreeConsole()
  }

  def sendEvent(mode: String, pid: DWord, exited: => Boolean): Unit =
    mode match {
      case "close" =>
        // Detach first, CTRL_CLOSE_EVENT would also reach this process
        attached(pid, exited)(GetConsoleWindow()).foreach { window =>
          assert(window != null, "GetConsoleWindow")
          assert(
            PostMessageW(window, WM_CLOSE, 0.toUSize, 0.toSize) || exited,
            "PostMessageW"
          )
        }
      case _ =>
        attached(pid, exited) {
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
    startup.stdInput = stdIn
    startup.stdOutput = stdOut
    startup.stdError = stdErr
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
    assert(awaitFile(ready, 60), "child not ready")
    def exited = WaitForSingleObject(info.process, 0.toUInt) == WAIT_OBJECT_0
    def signal() = sendEvent(mode, info.processId, exited)
    // A console event is occasionally not delivered, resend it
    val delivered = (1 to 10).exists { attempt =>
      // The hook may start just after a wait times out
      Files.exists(Paths.get(started)) || {
        if (attempt > 1) System.err.println(s"resending $mode")
        signal()
        awaitFile(started, 5)
      }
    }
    assert(delivered, s"hooks not started by $mode events")
    if (mode != "close") signal()
    assert(WaitForSingleObject(info.process, 60000.toUInt) == WAIT_OBJECT_0)
    val code = stackalloc[DWord]()
    assert(GetExitCodeProcess(info.process, code))
    println(s"exit $mode ${(!code).toInt}")
    CloseHandle(info.process)
    CloseHandle(info.thread)
  }
}
