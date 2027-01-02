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

  @Test def wideVectors(): Unit =
    // Only vectors of 128 bits have another alignment on 32-bit Arm
    for (triple <- Seq(
          "x86_64-unknown-linux-gnu",
          "aarch64-unknown-linux-gnu",
          "armv7-unknown-linux-gnueabihf"
        )) {
      implicit val p: PlatformInfo = platform(triple)
      for (size <- Seq(32, 64)) {
        val vector = Type.Vector(Type.Byte, size)
        assertEquals(size, MemoryLayout.sizeOf(vector))
        assertEquals(size, MemoryLayout.alignmentOf(vector))
        assertEquals(p.sizeOfPtr, MemoryLayout.accessAlignmentOf(vector))
        val layout = MemoryLayout(Seq(Type.Ptr, vector, Type.Byte))
        assertEquals(
          Seq(0L, size.toLong, 2L * size),
          layout.tys.map(_.offset)
        )
        assertEquals(3L * size, layout.size)
      }
    }

  @Test def vectorsOnArm32(): Unit = {
    implicit val p: PlatformInfo = platform("armv7-unknown-linux-gnueabihf")
    assertEquals(16, MemoryLayout.sizeOf(Int32x4))
    assertEquals(8, MemoryLayout.alignmentOf(Int32x4))
    assertEquals(4, MemoryLayout.accessAlignmentOf(Int32x4))
  }
}
