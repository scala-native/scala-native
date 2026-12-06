import scala.scalanative.meta.LinktimeInfo

/** Test that stack traces work correctly across different build configurations.
 *
 *  This tests both:
 *    1. Eager stack trace capture (Windows, 32-bit platforms)
 *    2. Lazy stack trace materialization (64-bit POSIX) where:
 *       - fillInStackTrace() captures raw instruction pointers
 *       - getStackTrace() materializes them to StackTraceElements later
 *
 *  Symbol resolution varies by configuration:
 *    - With source-level debugging: DWARF-based symbol lookup
 *    - Without source-level debugging: dladdr (POSIX); the compiler-emitted
 *      symbol table (Windows), which needs no PDB
 *
 *  In debug mode: all methods should be present in stack trace In release mode:
 *  LLVM may inline functions, so only key methods are required
 */
object Main {
  def main(args: Array[String]): Unit = {
    printConfiguration()
    testBasicStackTrace()
    testExceptionStackTrace()
    println("All stack trace tests passed!")
  }

  def printConfiguration(): Unit = {
    println("=== Stack Trace Test Configuration ===")
    println(s"  OS: ${if (LinktimeInfo.isLinux) "Linux"
      else if (LinktimeInfo.isMac) "macOS"
      else if (LinktimeInfo.isWindows) "Windows"
      else "Other"}")
    println(s"  Architecture: ${if (LinktimeInfo.is32BitPlatform) "32-bit"
      else "64-bit"}")
    println(s"  Debug mode: ${LinktimeInfo.debugMode}")
    println(s"  Release mode: ${LinktimeInfo.releaseMode}")
    println(
      s"  Source-level debugging: ${LinktimeInfo.sourceLevelDebuging.generateFunctionSourcePositions}"
    )
    println("======================================")
  }

  @noinline def testBasicStackTrace(): Unit = {
    println("\nTesting basic stack trace capture...")
    level1()
  }

  @noinline def level1(): Unit = level2()
  @noinline def level2(): Unit = level3()
  @noinline def level3(): Unit = verifyStackTrace()

  @noinline def verifyStackTrace(): Unit = {
    val error = new Error("test")
    val stacktrace = error.getStackTrace()
    if (moduleOffsetsOnly) return checkModuleOffsets(stacktrace)

    // Filter to only our Scala test methods (Main$ or Main.)
    val ourMethods = stacktrace.filter(_.getClassName.startsWith("Main"))

    println(s"Captured ${ourMethods.length} frames from Main:")
    ourMethods.foreach(m => println(s"  $m"))

    // Key test: Verify that frames with "Main" class have proper resolution
    // (not "<none>" which would indicate broken symbol lookup)
    val mainClassNames = ourMethods.map(_.getClassName).distinct
    assert(
      mainClassNames.forall(c => c == "Main$" || c == "Main"),
      s"Expected class names to be 'Main$$' or 'Main', got: ${mainClassNames.mkString(", ")}"
    )

    // In debug mode all methods should be present; in release mode LLVM may inline
    val expectedMethods =
      if (LinktimeInfo.debugMode)
        Set(
          "verifyStackTrace",
          "level3",
          "level2",
          "level1",
          "testBasicStackTrace",
          "main"
        )
      else Set("verifyStackTrace")

    val ourMethodNames = ourMethods.map(_.getMethodName).toSet
    val missingMethods = expectedMethods -- ourMethodNames
    assert(
      missingMethods.isEmpty,
      s"Expected methods missing: ${missingMethods.mkString(", ")}\n" +
        s"Found: ${ourMethodNames.mkString(", ")}\n" +
        s"Full stack trace:\n${stacktrace.map(e => s"  ${e.getClassName}.${e.getMethodName}").mkString("\n")}"
    )

    // Verify the C entry point exists (it's <none>.main, not filtered into ourMethods)
    val hasCEntryPoint = stacktrace.exists(e =>
      e.getClassName == "<none>" && e.getMethodName == "main"
    )
    assert(
      hasCEntryPoint,
      s"Expected 'main' C entry point in stack trace, got:\n${stacktrace.map(e => s"  ${e.getClassName}.${e.getMethodName}").mkString("\n")}"
    )

    println("Basic stack trace test passed!")
  }

  @noinline def testExceptionStackTrace(): Unit = {
    println("\nTesting exception stack trace...")
    try {
      throwingMethod()
      assert(false, "Expected exception was not thrown")
    } catch {
      case e: RuntimeException =>
        val stacktrace = e.getStackTrace()
        if (moduleOffsetsOnly) return checkModuleOffsets(stacktrace)

        // Filter to our Scala methods
        val ourMethods = stacktrace.filter(_.getClassName.startsWith("Main"))

        println(
          s"Exception stack trace (${ourMethods.length} frames from Main):"
        )
        ourMethods.foreach(m => println(s"  $m"))

        // Key test: All Main frames should have proper class names (not "<none>")
        val mainClassNames = ourMethods.map(_.getClassName).distinct
        assert(
          mainClassNames.forall(c => c == "Main$" || c == "Main"),
          s"Expected class names to be 'Main$$' or 'Main', got: ${mainClassNames.mkString(", ")}"
        )

        // In debug mode all methods should be present; in release mode LLVM may inline
        val expectedMethods =
          if (LinktimeInfo.debugMode)
            Set("throwingMethod", "testExceptionStackTrace", "main")
          else Set("throwingMethod")

        val ourMethodNames = ourMethods.map(_.getMethodName).toSet
        val missingMethods = expectedMethods -- ourMethodNames
        assert(
          missingMethods.isEmpty,
          s"Expected methods missing: ${missingMethods.mkString(", ")}\n" +
            s"Found: ${ourMethodNames.mkString(", ")}\n" +
            s"Full stack trace:\n${stacktrace.map(e => s"  ${e.getClassName}.${e.getMethodName}").mkString("\n")}"
        )

        println("Exception stack trace test passed!")
    }
  }

  // Release-size Windows binaries have no symbol table
  def moduleOffsetsOnly: Boolean =
    System.getenv("FRAME_NAMES") == "module-offsets"

  def checkModuleOffsets(stacktrace: Array[StackTraceElement]): Unit = {
    val names = stacktrace.map(e => s"${e.getClassName}.${e.getMethodName}")
    println(s"Captured ${names.length} frames:")
    names.foreach(n => println(s"  $n"))
    assert(
      names.count(_.matches("""<none>\.[^.]+\+0x[0-9a-f]+""")) >= 2,
      s"Expected <module>+0x<rva> frames, got:\n${names.mkString("\n")}"
    )
    assert(!names.exists(_.startsWith("Main")), "Expected no Main frames")
    println("Module offset stack trace test passed!")
  }

  @noinline def throwingMethod(): Unit = {
    throw new RuntimeException("Test exception for stack trace verification")
  }
}
