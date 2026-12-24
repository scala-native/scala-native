package scala.scalanative.build

import org.junit.Assert._
import org.junit.Test

class SourceGuardTest {
  private val options = Seq("-std=gnu11", "-DSCALANATIVE_GC_IMMIX", "-O0")
  private val posix = SourceGuard.macroStates(options, targetsWindows = false)
  private val windows = SourceGuard.macroStates(options, targetsWindows = true)

  private def skippedOn(
      macros: String => Option[Boolean],
      lines: String*
  ): Boolean =
    SourceGuard.isEmpty(lines.mkString("\n"), macros)
  private def skipped(lines: String*): Boolean = skippedOn(posix, lines: _*)

  @Test def falseGuard(): Unit = {
    assertTrue(
      skipped("#if defined(SCALANATIVE_GC_COMMIX)", "int x;", "#endif")
    )
    assertTrue(skipped("#ifdef __SCALANATIVE_POSIX_DIRENT", "int x;", "#endif"))
    assertTrue(skipped("#ifndef SCALANATIVE_GC_IMMIX", "int x;", "#endif"))
    assertTrue(skipped("#if 0", "int x;", "#endif"))
    assertTrue(skipped("#if SCALANATIVE_UNDEFINED", "int x;", "#endif"))
    assertTrue(
      skipped(
        "#if defined(SCALANATIVE_COMPILE_ALWAYS) || \\",
        "    defined(__SCALANATIVE_POSIX_NETINET_IN)",
        "int x;",
        "#endif"
      )
    )
  }

  @Test def trueOrUnknownGuard(): Unit = {
    assertFalse(
      skipped("#if defined(SCALANATIVE_GC_IMMIX)", "int x;", "#endif")
    )
    assertFalse(skipped("#ifdef SCALANATIVE_GC_IMMIX", "int x;", "#endif"))
    assertFalse(skipped("#if defined(__linux__)", "int x;", "#endif"))
    assertFalse(skipped("#if !defined(_WIN32)", "int x;", "#endif"))
    assertFalse(skipped("#if SCALANATIVE_GC_IMMIX", "int x;", "#endif"))
    assertFalse(skipped("#if SCALANATIVE_X > 1", "int x;", "#endif"))
    assertFalse(skipped("#if SCALANATIVE_X(1)", "int x;", "#endif"))
    assertFalse(skipped("#if defined(SCALANATIVE_X", "int x;", "#endif"))
  }

  @Test def precedence(): Unit = {
    // `&&` binds tighter than `||`
    assertTrue(
      skipped(
        "#if !defined(_WIN32) && defined(SCALANATIVE_COMPILE_ALWAYS) || \\",
        "    defined(__SCALANATIVE_POSIX_SYS_TIMES)",
        "int x;",
        "#endif"
      )
    )
    assertFalse(
      skipped(
        "#if defined(SCALANATIVE_COMPILE_ALWAYS) || defined(__linux__) && 1",
        "int x;",
        "#endif"
      )
    )
    assertTrue(
      skipped("#if defined(__linux__) && !(1 || defined(X))", "#endif")
    )
  }

  @Test def windowsMacros(): Unit = {
    val guard = Seq("#if defined(_WIN32) || defined(WIN32)", "int x;", "#endif")
    assertTrue(skippedOn(posix, guard: _*))
    assertFalse(skippedOn(windows, guard: _*))
    val posixOnly = Seq("#ifndef _WIN32", "int x;", "#endif")
    assertFalse(skippedOn(posix, posixOnly: _*))
    assertFalse(skippedOn(windows, posixOnly: _*))
  }

  @Test def guardsMustEncloseWholeSource(): Unit = {
    val guard = "#if defined(SCALANATIVE_GC_COMMIX)"
    assertFalse(skipped("#include <stdio.h>", guard, "int x;", "#endif"))
    assertFalse(skipped("int y;", guard, "int x;", "#endif"))
    assertFalse(skipped(guard, "int x;", "#endif", "int y;"))
    assertTrue(skipped(guard, "int x;", "#endif", guard, "#endif"))
    assertFalse(
      skipped(guard, "#endif", "#ifdef SCALANATIVE_GC_IMMIX", "#endif")
    )
    assertFalse(skipped(guard, "int x;", "#else", "int y;", "#endif"))
    assertFalse(skipped(guard, "#elif 1", "int y;", "#endif"))
    assertFalse(skipped(guard, "int x;"))
    assertFalse(skipped(""))
    // Nested groups may have branches
    assertTrue(
      skipped(
        guard,
        "#ifdef A",
        "#else",
        "#endif",
        "# if B",
        "#endif",
        "#endif"
      )
    )
  }

  @Test def commentsAndLiterals(): Unit = {
    assertTrue(
      skipped(
        "// SPDX header",
        "/* #include <x.h>",
        "   int y; */",
        "#if /* c */ defined(SCALANATIVE_GC_COMMIX) // c",
        "const char *s = \"*/ #endif /*\";",
        "char c = '\"';",
        "#endif /* SCALANATIVE_GC_COMMIX",
        "*/",
        ""
      )
    )
    // A directive in a string literal does not close the group
    assertFalse(
      skipped(
        "#if defined(SCALANATIVE_GC_COMMIX)",
        "#endif",
        "const char *s = \"/*\";",
        "int y;"
      )
    )
    assertTrue(
      skipped("#if defined(SCALANATIVE_GC_COMMIX)\r", "int x;\r", "#endif\r")
    )
  }

  @Test def macroStates(): Unit = {
    def states(options: String*) =
      SourceGuard.macroStates(options, targetsWindows = false)
    assertEquals(Some(true), states("-DSCALANATIVE_A=1")("SCALANATIVE_A"))
    assertEquals(Some(true), states("-D", "SCALANATIVE_A")("SCALANATIVE_A"))
    assertEquals(Some(false), states("-DSCALANATIVE_A")("SCALANATIVE_B"))
    assertEquals(Some(false), states()("__SCALANATIVE_C"))
    assertEquals(Some(false), states()("_WIN32"))
    assertEquals(None, states()("__linux__"))
    assertEquals(None, states("-USCALANATIVE_A")("SCALANATIVE_A"))
    assertEquals(None, states("-U", "SCALANATIVE_A")("SCALANATIVE_A"))
    assertEquals(Some(true), states("-D_WIN32")("_WIN32"))
    // Macros may be defined where the options do not say
    assertEquals(None, states("-include", "a.h")("SCALANATIVE_A"))
    assertEquals(None, states("@args.txt")("SCALANATIVE_A"))
    assertEquals(None, states("-Xclang", "-DA")("_WIN32"))
  }
}
