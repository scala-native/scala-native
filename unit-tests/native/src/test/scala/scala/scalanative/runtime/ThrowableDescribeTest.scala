package scala.scalanative.runtime

import org.junit.Assert._
import org.junit.Test

import scala.scalanative.libc.stdlib
import scala.scalanative.unsafe._

/** `scalanative_Throwable_describe`, used to describe Scala exceptions escaping
 *  to C++ code (#3595)
 */
class ThrowableDescribeTest {
  @noinline private def boom(): Nothing =
    throw new IllegalStateException("boom")

  private def thrown(): java.lang.Throwable =
    try boom()
    catch { case t: java.lang.Throwable => t }

  // null when no description could be produced
  private def describe(
      t: java.lang.Throwable,
      withStackTrace: Boolean
  ): String = {
    val raw =
      Throwable.describe(
        t.asInstanceOf[Throwable],
        if (withStackTrace) 1 else 0
      )
    if (Intrinsics.castRawPtrToLong(raw) == 0L) null
    else {
      val cstr: CString = fromRawPtr(raw)
      try fromCString(cstr)
      finally stdlib.free(cstr)
    }
  }

  @Test def describesMessage(): Unit = {
    val e = thrown()
    assertEquals("java.lang.IllegalStateException: boom", describe(e, false))
  }

  @Test def describesStackTrace(): Unit = {
    val e = thrown()
    val lines = describe(e, true).split("\n").toSeq
    assertEquals(e.toString(), lines.head)
    assertEquals(e.getStackTrace().map("\tat " + _).toSeq, lines.tail)
  }

  @Test def neverThrows(): Unit = {
    val e = new RuntimeException {
      override def toString(): String = throw new IllegalStateException()
    }
    assertNull(describe(e, false))
    assertNull(describe(e, true))
  }
}
