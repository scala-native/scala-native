package scala.scalanative.runtime.gc

import java.lang.ref.WeakReference

import org.junit.Assert._
import org.junit.Assume.assumeTrue
import org.junit.Test

import scala.scalanative.meta.LinktimeInfo
import scala.scalanative.runtime.{Intrinsics, fromRawPtr}
import scala.scalanative.unsafe._

class FakeStackRootTest {
  import FakeStackRootTest._

  @Test def fakeStackFrameRootSurvivesGC(): Unit = {
    assumeTrue(
      "requires Immix or Commix",
      LinktimeInfo.gc.isImmix || LinktimeInfo.gc.isCommix
    )
    assumeTrue("weak references", LinktimeInfo.isWeakReferenceSupported)

    ref = null
    survived = false
    val inFakeStack = Native.collectFromFakeFrame(storeObject, checkObject)
    // Without ASan, or without its detect_stack_use_after_return, the slot is
    // on the real stack
    if (inFakeStack >= 0)
      assertEquals("slot is in a fake stack frame", 1, inFakeStack)
    assertTrue("object referenced from a fake stack was collected", survived)
  }
}

object FakeStackRootTest {
  final class Box(val value: Long)

  // Not GC roots, so the object can be collected
  @volatile var ref: WeakReference[Box] = _
  @volatile var survived = false

  val storeObject: CFuncPtr1[Ptr[Ptr[Byte]], Unit] =
    CFuncPtr1.fromScalaFunction { (slot: Ptr[Ptr[Byte]]) =>
      ref = store(slot)
    }

  val checkObject: CFuncPtr0[Unit] =
    CFuncPtr0.fromScalaFunction { () =>
      survived = ref.get() != null
    }

  @noinline def store(slot: Ptr[Ptr[Byte]]): WeakReference[Box] = {
    val obj = new Box(42L)
    !slot = fromRawPtr[Byte](Intrinsics.castObjectToRawPtr(obj))
    new WeakReference(obj)
  }

  @extern private object Native {
    @name("scalanative_test_collect_from_fake_frame")
    def collectFromFakeFrame(
        store: CFuncPtr1[Ptr[Ptr[Byte]], Unit],
        check: CFuncPtr0[Unit]
    ): CInt = extern
  }
}
