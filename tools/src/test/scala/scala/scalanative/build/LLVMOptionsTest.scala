package scala.scalanative.build

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.linker.ReachabilityAnalysis

class LLVMOptionsTest {

  private def config(f: NativeConfig => NativeConfig): Config =
    Config.empty.withCompilerConfig(
      f(
        NativeConfig.empty
          .withClang(Discover.clang())
          .withClangPP(Discover.clangpp())
      )
    )

  @Test def defaultCStandard(): Unit =
    assertTrue(LLVM.cOptions(config(identity)).contains(LLVM.defaultCStd))

  @Test def cStandardFromCOptions(): Unit = {
    val opts = LLVM.cOptions(config(_.withCOptions(Seq("-std=c17"))))
    assertEquals(Seq("-std=c17"), opts.filter(_.startsWith("-std=")))
  }

  @Test def cStandardFromCompileOptions(): Unit = {
    val opts = LLVM.cOptions(config(_.withCompileOptions(Seq("-std=c17"))))
    assertFalse(opts.exists(_.startsWith("-std=")))
  }

  @Test def languageOptionsWinOverCompileOptions(): Unit = {
    implicit val c: Config = config(
      _.withCompileOptions(Seq("-DLEVEL=1"))
        .withCOptions(Seq("-DLEVEL=2"))
    )
    implicit val analysis: ReachabilityAnalysis.Result = null
    val flags = LLVM.compileFlags("/src/main.c", Seq("-DLEVEL=3"))
    val levels = flags.filter(_.startsWith("-DLEVEL="))
    assertEquals(Seq("-DLEVEL=1", "-DLEVEL=2", "-DLEVEL=3"), levels)
    assertTrue(flags.indexOf("-DLEVEL=1") > flags.indexOf("-O0"))
  }
}
