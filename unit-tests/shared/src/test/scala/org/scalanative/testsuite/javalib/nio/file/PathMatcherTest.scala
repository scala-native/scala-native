package org.scalanative.testsuite.javalib.nio.file

import java.nio.file._

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows
import org.scalanative.testsuite.utils.Platform.isWindows

class PathMatcherTest {

  @Test def supportsRegexSyntax(): Unit = {
    val matcher = getMatcher("regex:fo*")
    assertTrue(matcher.matches(Paths.get("foo")))
  }

  @Test def throwsUnsupportedOperationExceptionIfUnknownSyntaxIsUsed(): Unit = {
    assertThrows(
      classOf[UnsupportedOperationException],
      getMatcher("foobar:blabla")
    )
  }

  @Test def throwsIllegalArgumentExceptionIfParamIsNotSyntaxPattern(): Unit = {
    assertThrows(classOf[IllegalArgumentException], getMatcher("helloworld"))
  }

  @Test def matchingIsCaseInsensitiveOnlyOnWindows(): Unit = {
    def matches(pattern: String, path: String) =
      getMatcher(pattern).matches(Paths.get(path))
    assertEquals(isWindows, matches("glob:*.TXT", "a.txt"))
    assertEquals(isWindows, matches("glob:**/foo/*.c", "x/FOO/B.C"))
    assertEquals(isWindows, matches("glob:[A-C]Ł.{zip,gz}", "bł.GZ"))
    assertFalse(matches("glob:[!A-C]x", "bX"))
    assertEquals(isWindows, matches("glob:[!A-C]x", "dX"))
    assertEquals(isWindows, matches("glob:ς", "σ"))
    assertEquals(isWindows, matches("glob:[ς]x", "σx"))
    assertEquals(isWindows, matches("glob:[σ]", "Σ"))
    assertEquals(!isWindows, matches("glob:[!ς]x", "σx"))
    assertEquals(!isWindows, matches("glob:[!σ]", "ς"))
    assertTrue(matches("glob:[!ς]x", "ax"))
    val deseretUpper = new String(Character.toChars(0x10400))
    val deseretLower = new String(Character.toChars(0x10428))
    assertEquals(isWindows, matches("glob:" + deseretUpper, deseretLower))
    assertEquals(
      isWindows,
      matches("glob:*" + deseretLower, "a" + deseretUpper)
    )
    assertTrue(matches("glob:" + deseretUpper + "*", deseretUpper + "x"))
    assertEquals(isWindows, matches("regex:A\\.txt", "a.TXT"))
    assertEquals(isWindows, matches("regex:ŻÓŁW", "żółw"))
    assertTrue(matches("glob:*.txt", "a.txt"))
  }

  private def getMatcher(syntaxAndPattern: String): PathMatcher =
    FileSystems.getDefault().getPathMatcher(syntaxAndPattern)
}
