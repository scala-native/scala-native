package scala

import org.junit.Assert._
import org.junit.Test

class BoxingTest {
  @noinline def box[T](v: T): Any = v

  // Boxes of other values may be shared too: the optimizer reuses a box of the same value
  private def assertCached(cached: Boolean, a: Any, b: Any): Unit = {
    assertEquals(a, b)
    if (cached)
      assertTrue(s"$a", a.asInstanceOf[AnyRef] eq b.asInstanceOf[AnyRef])
  }

  @Test def boxesShareTheCacheOfValueOf(): Unit = {
    for (i <- Seq(-129, -128, 0, 127, 128, Int.MaxValue, Int.MinValue)) {
      val cached = i >= -128 && i <= 127
      assertCached(cached, box(i), Integer.valueOf(i))
      assertCached(cached, box(i.toLong), java.lang.Long.valueOf(i.toLong))
      if (i.toShort == i)
        assertCached(cached, box(i.toShort), java.lang.Short.valueOf(i.toShort))
      assertCached(true, box(i.toByte), java.lang.Byte.valueOf(i.toByte))
    }
    for (c <- Seq('\u0000', 'a', '\u007f', '\u0080', '\uffff'))
      assertCached(c <= 127, box(c), Character.valueOf(c))
    assertCached(true, box(true), java.lang.Boolean.TRUE)
  }

  @Test def boxedValues(): Unit = {
    assertEquals(java.lang.Double.valueOf(-0.0), box(-0.0))
    assertTrue(box(Double.NaN).asInstanceOf[Double].isNaN)
    assertEquals(java.lang.Float.valueOf(1.5f), box(1.5f))
    assertEquals(Long.MinValue, box(Long.MinValue).asInstanceOf[Long])
    assertEquals('\uffff', box('\uffff').asInstanceOf[Char])
    assertEquals(Short.MinValue, box(Short.MinValue).asInstanceOf[Short])
  }
}
