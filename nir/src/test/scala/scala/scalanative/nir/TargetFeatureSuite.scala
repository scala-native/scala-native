package scala.scalanative.nir

import org.junit.Assert._
import org.junit.Test

import TargetFeature._

class TargetFeatureSuite {
  @Test def prefixes(): Unit = {
    def parsed(name: String) = Prefixed.unapply(name)
    assertEquals(Some(X86 -> "sse4.1"), parsed("x86.sse4.1"))
    assertEquals(Some(X86 -> "avx512f"), parsed("x86.avx512f"))
    assertEquals(Some(AArch64 -> "sha2"), parsed("aarch64.sha2"))
    // LLVM names have dots
    assertEquals(None, parsed("sse4.1"))
    assertEquals(None, parsed("sha2"))
    assertEquals(None, parsed("arm.sha2"))
  }

  @Test def checkable(): Unit = {
    def detection(name: String) = Checkable.unapply(name).map(_._3)
    assertEquals(Some(Detection(1, 0x1, 0)), detection("x86.sse3"))
    assertEquals(Some(Detection(3, 0x20, 0x6)), detection("x86.avx2"))
    assertEquals(Some(Detection(1, 0x18, 0)), detection("aarch64.aes"))
    assertEquals(None, detection("sse3"))
    assertEquals(None, detection("x86.sha2"))
    for {
      arch <- Architectures
      (name, detection) <- arch.detections
    } {
      assertTrue(name, Prefixed.unapply(name).exists(_._1 == arch))
      assertTrue(name, detection.word > 0)
    }
  }

  @Test def linktimeProperties(): Unit = {
    import LinktimeProperty._
    val feature = "x86.sse4.1"
    (Presence +: Detections).foreach { property =>
      assertEquals(
        Some(property -> feature),
        LinktimeProperty.unapply(property(feature))
      )
    }
    assertEquals(None, LinktimeProperty.unapply(feature))
  }
}
