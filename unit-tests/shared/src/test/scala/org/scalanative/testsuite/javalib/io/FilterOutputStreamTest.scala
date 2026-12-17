package org.scalanative.testsuite.javalib.io

import java.io._

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class FilterOutputStreamTest {
  private class Counting(flushError: IOException, closeError: IOException)
      extends OutputStream {
    var flushes = 0
    var closes = 0
    def write(b: Int): Unit = ()
    override def flush(): Unit = {
      flushes += 1
      if (flushError != null) throw flushError
    }
    override def close(): Unit = {
      closes += 1
      if (closeError != null) throw closeError
    }
  }

  @Test def closeFlushesAndClosesOnlyOnce(): Unit = {
    val target = new Counting(null, null)
    val out = new FilterOutputStream(target)
    out.close()
    out.close()
    assertEquals(1, target.flushes)
    assertEquals(1, target.closes)
    // The stream keeps no closed state for writes and flushes
    out.write(1)
    out.flush()
    assertEquals(2, target.flushes)
  }

  @Test def closeClosesTargetWhenFlushFails(): Unit = {
    val flushError = new IOException("flush")
    val target = new Counting(flushError, null)
    val out = new FilterOutputStream(target)
    val e = assertThrows(classOf[IOException], out.close())
    assertSame(flushError, e)
    assertEquals(1, target.closes)
    out.close()
    assertEquals(1, target.closes)
  }

  @Test def closeFailureSuppressesFlushFailure(): Unit = {
    val flushError = new IOException("flush")
    val closeError = new IOException("close")
    val out = new FilterOutputStream(new Counting(flushError, closeError))
    val e = assertThrows(classOf[IOException], out.close())
    assertSame(closeError, e)
    assertArrayEquals(
      Array[AnyRef](flushError),
      e.getSuppressed().asInstanceOf[Array[AnyRef]]
    )
  }
}
