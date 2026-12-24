package scala.scalanative.build

import org.junit.Assert._
import org.junit.Test

class SourceGuardTest {
  private val options = Seq("-std=gnu11", "-DSCALANATIVE_GC_IMMIX", "-O0")
  private val posix =
    SourceGuard.macroStates(options, targetsWindows = false).get
  private val windows =
    SourceGuard.macroStates(options, targetsWindows = true).get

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
    // A macro other than an undefined one may expand to an expression
    assertFalse(skipped("#if 0 && SCALANATIVE_GC_IMMIX", "int x;", "#endif"))
    assertFalse(skipped("#if __linux__ && 0", "int x;", "#endif"))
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
    // Unknown directives are not conditionals
    assertFalse(
      skipped(
        guard,
        "#ifX",
        "#else",
        "int y;",
        "#endif",
        guard,
        "#endifX",
        "#endif"
      )
    )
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
    assertFalse(
      skipped(
        "#if defined(SCALANATIVE_GC_COMMIX)",
        "#el\\ \t",
        "se",
        "int y;",
        "#endif"
      )
    )
    val guard = "#if defined(SCALANATIVE_GC_COMMIX)"
    // Raw strings may hold quotes, comment markers and lines, or be plain
    // strings in C, so they prevent skipping
    assertFalse(
      skipped(
        guard,
        "const char *s = R\"(\" /* )\";",
        "#endif",
        "int y;",
        guard,
        "// */",
        "#endif"
      )
    )
    assertFalse(
      skipped(guard, "auto s = u8R\"x(", "#endif", ")\" */ )x\";", "#endif")
    )
    assertFalse(
      skipped(guard, "auto s = R\"(\";", "#endif", "int y;", guard, "\")\";")
    )
    // `??/` is a backslash, which may continue a line
    assertFalse(skipped(guard, "#el??/", "se", "int y;", "#endif"))
    assertFalse(skipped(guard, "auto s = R\"(", "#endif"))
  }

  @Test def alternateDirectiveSpellings(): Unit = {
    val guard = "#if defined(SCALANATIVE_GC_COMMIX)"
    assertFalse(skipped(guard, "%:else", "int y;", "#endif"))
    assertFalse(skipped(guard, "??=else", "int y;", "#endif"))
  }

  @Test def macroStates(): Unit = {
    def macroStates(options: String*) =
      SourceGuard.macroStates(options, targetsWindows = false)
    def states(options: String*) = macroStates(options: _*).get
    assertEquals(Some(true), states("-DSCALANATIVE_A=1")("SCALANATIVE_A"))
    assertEquals(Some(true), states("-D", "SCALANATIVE_A")("SCALANATIVE_A"))
    assertEquals(Some(false), states("-DSCALANATIVE_A")("SCALANATIVE_B"))
    assertEquals(Some(false), states()("__SCALANATIVE_C"))
    assertEquals(Some(false), states()("_WIN32"))
    assertEquals(None, states()("__linux__"))
    assertEquals(None, states("-USCALANATIVE_A")("SCALANATIVE_A"))
    assertEquals(None, states("-U", "SCALANATIVE_A")("SCALANATIVE_A"))
    assertEquals(Some(true), states("-D_WIN32")("_WIN32"))
    assertEquals(Some(true), states("-DSCALANATIVE_F(x)=x")("SCALANATIVE_F"))
    assertEquals(Some(true), states("-D", "SCALANATIVE_F(x)")("SCALANATIVE_F"))
    assertEquals(Some(true), states("-D SCALANATIVE_A = 1")("SCALANATIVE_A"))
    // Macros may be defined, and files included, where the options do not say
    assertEquals(None, macroStates("-include", "a.h"))
    assertEquals(None, macroStates("@args.txt"))
    assertEquals(None, macroStates("-Xclang", "-DA"))
    assertEquals(None, macroStates("--config=a.cfg"))
  }
}
