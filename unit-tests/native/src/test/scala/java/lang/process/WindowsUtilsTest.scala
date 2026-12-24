package java.lang.process

import org.junit.Assert._
import org.junit.Assume._
import org.junit.{Ignore, Test}

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

import scala.scalanative.JavaConverters._

class WindowsUtilsTest {

  @Test
  def testWindowsArgvToCommandLine(): Unit = {
    val pairs = Seq(
      "foo" -> "foo",
      "" -> """""""",
      "foo bar" -> """"foo bar"""",
      """foo \"bar\"""" -> """"foo \\\"bar\\\""""",
      """a"b""" -> """"a\"b"""",
      """a\"b""" -> """"a\\\"b"""",
      """foo\""" -> """foo\""",
      """"quoted"""" -> """"\"quoted\""""",
      """trailing\backslash\""" -> """trailing\backslash\"""
    )

    val argv = pairs.map(_._1)
    val escaped = pairs.map(_._2)
    val fullCommandLine = escaped.mkString(" ")
    assertEquals(
      escaped,
      argv.map(arg => WindowsUtils.argvToCommand(Iterator(arg).asJava))
    )
    assertEquals(
      fullCommandLine,
      WindowsUtils.argvToCommand(argv.iterator.asJava)
    )
  }

  @Test
  def testBatchArgsToCommandLine(): Unit = {
    def command(args: String*) =
      WindowsUtils.batchCommand(
        "cmd.exe",
        """C:\a b\x.bat""",
        args.iterator.asJava
      )
    val prefix = """"cmd.exe" /d /e:ON /v:OFF /s /c ""C:\a b\x.bat""""
    assertEquals(prefix + """ plain"""", command("plain"))
    assertEquals(prefix + """ "" "a b""""", command("", "a b"))
    assertEquals(prefix + """ "a&b" x\"""", command("a&b", """x\"""))
    assertEquals(prefix + """ "a b""""", command("\"a b\""))
    assertEquals(
      prefix + """ "%%cd:~,%PATH%%cd:~,%""""",
      command("%PATH%")
    )
    for (arg <- Seq("\"", "a\"b", "x\\\"", "a\nb", "a\rb", "a\u0000b"))
      assertThrows(
        classOf[IllegalArgumentException],
        command(arg)
      )
  }

  @Test
  def testIsBatchFile(): Unit = {
    assertTrue(WindowsUtils.isBatchFile("""C:\x\Y.CMD"""))
    assertTrue(WindowsUtils.isBatchFile("y.bat. ."))
    assertFalse(WindowsUtils.isBatchFile("y.exe"))
    assertFalse(WindowsUtils.isBatchFile("y.bat.exe"))
    assertFalse(WindowsUtils.isBatchFile("y"))
  }

}
