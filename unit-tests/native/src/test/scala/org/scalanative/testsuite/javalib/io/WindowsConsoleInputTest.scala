package org.scalanative.testsuite.javalib.io

import org.junit.Assert._
import org.junit.Assume.assumeTrue
import org.junit.Test

import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.unsafe._
import scala.scalanative.windows.ConsoleApi.GetConsoleMode
import scala.scalanative.windows.ConsoleApiExt.stdIn
import scala.scalanative.windows.ConsoleInputApi.GetConsoleCP
import scala.scalanative.windows.DWord
import scala.scalanative.windows.WinNlsApi.GetACP

class WindowsConsoleInputTest {

  @Test def stdinEncodingFollowsCodePage(): Unit = {
    assumeTrue("Windows only", isWindows)
    if (isWindows) {
      val mode = stackalloc[DWord]()
      val console = GetConsoleMode(stdIn, mode)
      val codePage = (if (console) GetConsoleCP() else GetACP()).toInt
      val encoding = System.getProperty("stdin.encoding")
      if (codePage == 65001) assertEquals("UTF-8", encoding)
      else if (codePage < 900 || (codePage >= 1250 && codePage <= 1258))
        assertEquals((if (console) "cp" else "Cp") + codePage, encoding)
      else assertNotNull(encoding)
    }
  }

  @Test def stdinAvailableDoesNotFail(): Unit = {
    assertTrue(System.in.available() >= 0)
  }
}
