package scala.scalanative.codegen

import java.nio.file.Files

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.build.Mode

/** Local variables in the debug metadata. Without LLVM optimizations a
 *  `llvm.dbg.value` is tracked only until its register is reused, so named
 *  values live in a stack slot there; a `val` bound to a constant or to a cast
 *  has no instruction of its own, but is a variable all the same.
 */
class LocalVariablesDebugInfoTest extends CodeGenSpec {

  private val sources = Map(
    "Main.scala" ->
      """|object Main {
         |  @noinline def use(value: Any): Unit = println(value)
         |  @noinline def erased(): Any = "erased"
         |
         |  def main(args: Array[String]): Unit = {
         |    val computed = args.length + 1
         |    val constant = "constant"
         |    val casted = erased().asInstanceOf[String]
         |    val unused = args.length * 2
         |    use(computed)
         |    use(constant)
         |    use(casted)
         |  }
         |}""".stripMargin
  )

  private def llvmIR(mode: Mode, optimize: Boolean = false): String =
    codegen(
      entry = "Main",
      sources = sources,
      setupConfig = _.withMode(mode)
        .withOptimize(optimize)
        .withSourceLevelDebuggingConfig(_.enableAll)
    ) {
      case (_, _, outfiles) =>
        outfiles.map(p => new String(Files.readAllBytes(p))).mkString("\n")
    }

  private def assertDescribed(ir: String, variable: String): Unit =
    assertTrue(
      s"no debug metadata for the local variable `$variable`",
      ir.contains(s"""!DILocalVariable(name: "$variable"""")
    )

  private val Variables = Seq("computed", "constant", "casted", "args")
  private val SlotAlloca = ".dbg = alloca "
  private val DebugValue = "call void @\"llvm.dbg.value\"("
  private val DebugDeclare = "call void @\"llvm.dbg.declare\"("

  @Test def unoptimizedBuildsKeepLocalsInStackSlots(): Unit = {
    val ir = llvmIR(Mode.debug)
    Variables.foreach(assertDescribed(ir, _))
    assertTrue("named values have no stack slot", ir.contains(SlotAlloca))
    assertTrue(ir.contains(DebugDeclare))
    assertFalse(
      "a value that LLVM would lose track of at -O0",
      ir.contains(DebugValue)
    )
  }

  @Test def unusedValuesStayVisibleInUnoptimizedBuilds(): Unit =
    assertDescribed(llvmIR(Mode.debug), "unused")

  // The default of the debug mode: no LLVM optimizations, but the NIR
  // optimizer runs and reads constants directly
  @Test def constantsStayVisibleToTheNIROptimizer(): Unit = {
    val ir = llvmIR(Mode.debug, optimize = true)
    Seq("computed", "constant").foreach(assertDescribed(ir, _))
  }

  @Test def optimizedBuildsDescribeValues(): Unit = {
    val ir = llvmIR(Mode.releaseFast)
    Variables.foreach(assertDescribed(ir, _))
    assertTrue(ir.contains(DebugValue))
    assertFalse(
      "stack slots would defeat the optimizer",
      ir.contains(SlotAlloca)
    )
  }

  // Only calls need a position for stack traces; a debugger stops at and
  // steps through the other instructions as well
  @Test def everyInstructionHasPosition(): Unit = {
    val ir = llvmIR(Mode.debug)
    val arithmetic = ir.linesIterator.filter(_.contains(" = mul i32 ")).toSeq
    assertTrue("no multiplication found", arithmetic.nonEmpty)
    arithmetic.foreach(line => assertTrue(line, line.contains("!dbg ")))
    assertTrue(
      "the prologue of a function has no line",
      ir.contains("scopeLine: ")
    )
  }
}
