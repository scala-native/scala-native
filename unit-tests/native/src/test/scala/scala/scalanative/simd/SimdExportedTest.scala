package scala.scalanative
package simd

import org.junit.Assert._
import org.junit.Assume.assumeTrue
import org.junit.Test

import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.unsafe._

/** A C function calls an exported method that takes vectors. These methods are
 *  always linked and RISC-V rejects them, so the build skips this file there.
 */
object SimdExportedTest {
  @extern object C {
    @name("scalanative_test_simd_call_exported")
    def callExported(): Int = extern
  }

  @exported("scalanative_test_simd_exported")
  def exportedMethod(a: Int32x4, b: Int32x4): Int32x4 = a * b
}

class SimdExportedTest {
  import SimdExportedTest._

  @Test def calledFromC(): Unit =
    // Vectors are passed by C as by LLVM only there
    if (!LinktimeInfo.isWindows &&
        (LinktimeInfo.target.arch == "x86_64" ||
        LinktimeInfo.target.arch == "aarch64"))
      assertEquals(10 + 40 + 90 + 160, C.callExported())
    else assumeTrue("needs the vector ABI of C", false)
}
