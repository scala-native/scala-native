package scala.scalanative
package codegen

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.build.{Config, NativeConfig}
import scala.scalanative.nir.Type

class MemoryLayoutTest {
  private val Int32x4 = Type.Vector(Type.Int, 4)

  private def platform(triple: String): PlatformInfo = PlatformInfo(
    Config.empty.withCompilerConfig((c: NativeConfig) =>
      c.withTargetTriple(triple)
    )
  )

  @Test def vectorsAreAlignedToTheirSize(): Unit = {
    implicit val p: PlatformInfo = platform("x86_64-unknown-linux-gnu")
    assertEquals(16, MemoryLayout.sizeOf(Int32x4))
    assertEquals(16, MemoryLayout.alignmentOf(Int32x4))
    assertEquals(8, MemoryLayout.alignmentOf(Type.Vector(Type.Byte, 8)))
    // Objects on the heap are aligned only to a word
    assertEquals(8, MemoryLayout.accessAlignmentOf(Int32x4))
    val layout = MemoryLayout(Seq(Type.Ptr, Int32x4, Type.Byte))
    assertEquals(Seq(0L, 16L, 32L), layout.tys.map(_.offset))
    assertEquals(48, layout.size)
  }

  @Test def vectorsOnArm32(): Unit = {
    implicit val p: PlatformInfo = platform("armv7-unknown-linux-gnueabihf")
    assertEquals(16, MemoryLayout.sizeOf(Int32x4))
    assertEquals(8, MemoryLayout.alignmentOf(Int32x4))
    assertEquals(4, MemoryLayout.accessAlignmentOf(Int32x4))
  }
}
