package scala.scalanative.windows

import java.io.{OutputStream, PrintStream}
import java.nio.charset.StandardCharsets.UTF_8

import org.junit.Assert._
import org.junit.Assume._
import org.junit.Test

import scala.scalanative.meta.LinktimeInfo.isWindows
import scala.scalanative.unsafe._
import scala.scalanative.unsigned._
import scala.scalanative.windows.HandleApi.{CloseHandle, Handle}
import scala.scalanative.windows.HandleApiExt.INVALID_HANDLE_VALUE

object WindowsConsoleOutputTest {
  @extern
  private object Kernel32 {
    def CreateConsoleScreenBuffer(
        desiredAccess: DWord,
        shareMode: DWord,
        securityAttributes: Ptr[Byte],
        flags: DWord,
        screenBufferData: Ptr[Byte]
    ): Handle = extern

    // `readCoord` is a COORD passed by value: X in the low 16 bits
    def ReadConsoleOutputCharacterW(
        consoleOutput: Handle,
        buffer: Ptr[CChar16],
        length: DWord,
        readCoord: UInt,
        numberOfCharsRead: Ptr[DWord]
    ): Boolean = extern
  }

  private final val GenericReadWrite = 0xc0000000.toUInt
  private final val ShareReadWrite = 3.toUInt
}

/* Output to a Windows console must not depend on its code page. Writes go to
 * a fresh console screen buffer, which is then read back.
 */
class WindowsConsoleOutputTest {
  import WindowsConsoleOutputTest.Kernel32._
  import WindowsConsoleOutputTest._

  private def consoleText(length: Int)(write: PrintStream => Unit): String = {
    val buffer = CreateConsoleScreenBuffer(
      GenericReadWrite,
      ShareReadWrite,
      null,
      1.toUInt, // CONSOLE_TEXTMODE_BUFFER
      null
    )
    assumeTrue("process has no console", buffer != INVALID_HANDLE_VALUE)
    try {
      assertTrue(WindowsConsoleOutput.isConsole(buffer))
      val out = new PrintStream(
        new WindowsConsoleOutputStream(buffer, OutputStream.nullOutputStream()),
        true
      )
      try write(out)
      finally out.close()

      val chars = stackalloc[CChar16](length)
      val read = stackalloc[DWord]()
      assertTrue(
        ReadConsoleOutputCharacterW(
          buffer,
          chars,
          length.toUInt,
          0.toUInt,
          read
        )
      )
      new String(Array.tabulate((!read).toInt)(i => chars(i).toChar))
    } finally CloseHandle(buffer)
  }

  @Test def writesUnicode(): Unit = {
    assumeTrue("Windows only", isWindows)
    if (isWindows) {
      val text = "zażółć gęślą jaźń ✓"
      assertEquals(text, consoleText(text.length)(_.print(text)))
    }
  }

  @Test def completesSequencesSplitBetweenWrites(): Unit = {
    assumeTrue("Windows only", isWindows)
    if (isWindows) {
      val text = "aż✓b"
      val written = consoleText(text.length) { out =>
        text.getBytes(UTF_8).foreach(b => out.write(b.toInt))
      }
      assertEquals(text, written)
    }
  }

  @Test def replacesMalformedInput(): Unit = {
    assumeTrue("Windows only", isWindows)
    if (isWindows) {
      val bytes = Array[Byte]('a', 0xff.toByte, 'b')
      val written = consoleText(3)(_.write(bytes, 0, bytes.length))
      assertEquals("a\uFFFDb", written)
    }
  }

  @Test def replacesIncompleteSequenceOnClose(): Unit = {
    assumeTrue("Windows only", isWindows)
    if (isWindows) {
      val bytes = Array[Byte]('a', 0xe2.toByte)
      val written = consoleText(2)(_.write(bytes, 0, bytes.length))
      assertEquals("a\uFFFD", written)
    }
  }
}
