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
 *    - Without source-level debugging: dladdr (macOS) or the compiler-emitted
 *      symbol table
 *
 *  In debug mode: all methods should be present in stack trace In release mode:
 *  LLVM may inline functions, so only key methods are required
 */
object Main {
  def main(args: Array[String]): Unit = {
    printConfiguration()
    testBasicStackTrace() // call in main
    testExceptionStackTrace() // call in main
    testCallsInOneMethod()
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
    level1() // call in testBasicStackTrace
  }

  @noinline def level1(): Unit = {
    level2() // call in level1
  }
  @noinline def level2(): Unit = {
    level3() // call in level2
  }
  @noinline def level3(): Unit = {
    verifyStackTrace() // call in level3
  }

  @noinline def verifyStackTrace(): Unit = {
    checkStackTrace(
      new Error("test").getStackTrace(), // call in verifyStackTrace
      debugMethods = Set(
        "verifyStackTrace",
        "level3",
        "level2",
        "level1",
        "testBasicStackTrace",
        "main"
      ),
      releaseMethods = Set("verifyStackTrace")
    )
    println("Basic stack trace test passed!")
  }

  @noinline def testExceptionStackTrace(): Unit = {
    println("\nTesting exception stack trace...")
    try {
      throwingMethod() // call in testExceptionStackTrace
      assert(false, "Expected exception was not thrown")
    } catch {
      case e: RuntimeException =>
        checkStackTrace(
          e.getStackTrace(),
          debugMethods =
            Set("throwingMethod", "testExceptionStackTrace", "main"),
          releaseMethods = Set("throwingMethod")
        )
        println("Exception stack trace test passed!")
    }
  }

  // In debug mode all methods should be present; in release mode LLVM may inline
  def checkStackTrace(
      stacktrace: Array[StackTraceElement],
      debugMethods: Set[String],
      releaseMethods: Set[String]
  ): Unit = {
    val names = stacktrace.map(e => s"${e.getClassName}.${e.getMethodName}")
    val trace = names.mkString("\n  ", "\n  ", "")
    println(s"Captured ${names.length} frames:$trace")

    if (System.getenv("FRAME_NAMES") == "module-offsets") {
      assert(
        names.count(_.matches("""<none>\..+\+0x[0-9a-f]+""")) >= 2,
        s"Expected <module>+0x<offset> frames, got:$trace"
      )
      assert(!names.exists(_.startsWith("Main")), s"Expected no Main frames")
      return
    }

    val ourMethods = stacktrace.filter(_.getClassName.startsWith("Main"))
    val classNames = ourMethods.map(_.getClassName).distinct
    assert(
      classNames.forall(c => c == "Main$" || c == "Main"),
      s"Expected class names 'Main$$' or 'Main', got: ${classNames.mkString(", ")}"
    )
    val expected = if (LinktimeInfo.debugMode) debugMethods else releaseMethods
    val missing = expected -- ourMethods.map(_.getMethodName)
    assert(
      missing.isEmpty,
      s"Expected methods missing: ${missing.mkString(", ")}$trace"
    )
    if (hasLines) {
      // Without the static forwarder, which is not in the source
      val methods = ourMethods.filter(_.getClassName == "Main$")
      val mispositioned = methods.filterNot { e =>
        e.getFileName != null && e.getFileName.endsWith("Main.scala") &&
        callLines(e.getMethodName).contains(e.getLineNumber)
      }
      assert(
        mispositioned.isEmpty,
        s"Wrong file or line in: ${mispositioned.mkString(", ")}"
      )
    }
    // The C entry point is <none>.main
    assert(names.contains("<none>.main"), s"Expected C entry point main:$trace")
  }

  @noinline def throwingMethod(): Unit = {
    val message = "Test exception for stack trace verification"
    throw new RuntimeException(message) // call in throwingMethod
  }

  // The lines of the calls marked in this file, if they are to be checked
  val hasLines = System.getenv("CALL_LINES") != null
  def callLines(method: String): Seq[Int] =
    System
      .getenv("CALL_LINES")
      .split(',')
      .map(_.split('='))
      .collect { case Array(`method`, line) => line.toInt }
      .toSeq

  @noinline def newException(): Exception =
    new Exception()

  @noinline def callTwice(): Seq[Exception] = {
    val first = newException() // call in callTwice
    val second = newException() // call in callTwice
    Seq(first, second)
  }

  @noinline def testCallsInOneMethod(): Unit = if (hasLines) {
    println("\nTesting calls in one method...")
    val lines = callTwice()
      .flatMap(
        _.getStackTrace().filter(_.getMethodName == "callTwice")
      )
      .map(_.getLineNumber)
    val expected = callLines("callTwice")
    assert(lines == expected, s"Expected lines $expected, got $lines")
    println("Calls in one method test passed!")
  }
}
