package scala.scalanative.build

import org.junit.Assert._
import org.junit.Test

class LLVMOptionsTest {

  private def config(f: NativeConfig => NativeConfig): Config =
    Config.empty.withCompilerConfig(f(NativeConfig.empty))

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
}
