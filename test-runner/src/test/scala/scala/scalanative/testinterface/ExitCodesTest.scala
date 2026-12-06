package scala.scalanative.testinterface

import org.junit.Assert._
import org.junit.Test

class ExitCodesTest {
  import ExitCodes._

  @Test def regularExitCodesAreNotCrashes(): Unit = {
    for (code <- Seq(0, 1, 2, 42, 127, 128, 256, 1000))
      assertEquals(s"$code", None, describeCrash(code, "Linux"))
  }

  @Test def posixSignals(): Unit = {
    assertEquals(
      Some("fatal signal 11 (SIGSEGV)"),
      describeCrash(139, "Linux")
    )
    assertEquals(Some("fatal signal 6 (SIGABRT)"), describeCrash(134, "Linux"))
    assertEquals(Some("fatal signal 7 (SIGBUS)"), describeCrash(135, "Linux"))
    assertEquals(
      Some("fatal signal 10 (SIGBUS)"),
      describeCrash(138, "Mac OS X")
    )
    assertEquals(
      Some("fatal signal 10 (SIGBUS)"),
      describeCrash(138, "FreeBSD")
    )
    assertEquals(Some("fatal signal 64"), describeCrash(192, "Linux"))
  }

  @Test def windowsSignals(): Unit = {
    assertEquals(
      Some("fatal signal 22 (SIGABRT)"),
      describeCrash(150, "Windows 11")
    )
    assertEquals(
      Some("fatal signal 11 (SIGSEGV)"),
      describeCrash(139, "Windows 11")
    )
    assertEquals(Some("fatal signal 6"), describeCrash(134, "Windows 11"))
  }

  @Test def ntStatusExitCodes(): Unit = {
    assertEquals(
      Some("exception EXCEPTION_ACCESS_VIOLATION (0xC0000005)"),
      describeCrash(-1073741819, "Windows 11")
    )
    assertEquals(
      Some("exception EXCEPTION_STACK_OVERFLOW (0xC00000FD)"),
      describeCrash(0xc00000fd, "Windows 11")
    )
    assertEquals(
      Some("exception STATUS_STACK_BUFFER_OVERRUN (0xC0000409)"),
      describeCrash(0xc0000409, "Windows 11")
    )
    assertEquals(
      Some("exception NTSTATUS (0xC0001234)"),
      describeCrash(0xc0001234, "Windows 11")
    )
  }
}
