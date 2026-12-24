package org.scalanative.testsuite.javalib.lang

import java.nio.charset.StandardCharsets

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

class ProcessDefaultsTestOnJDK17 {

  @Test def inputReader(): Unit = {
    val p = new MinimalProcess(stdout = "a\nb\n")
    val r = p.inputReader(StandardCharsets.UTF_8)
    assertSame(r, p.inputReader(StandardCharsets.UTF_8))
    assertEquals("a", r.readLine())
    assertEquals("b", r.readLine())
    assertNull(r.readLine())
    assertThrows(
      classOf[IllegalStateException],
      p.inputReader(StandardCharsets.UTF_16)
    )
    assertThrows(classOf[NullPointerException], p.inputReader(null))
  }

  @Test def inputReaderDefaultCharset(): Unit = {
    val p = new MinimalProcess(stdout = "x\n")
    val r = p.inputReader()
    assertSame(r, p.inputReader())
    assertEquals("x", r.readLine())
  }

  @Test def errorReader(): Unit = {
    val p = new MinimalProcess(stderr = "oops\n")
    val r = p.errorReader()
    assertSame(r, p.errorReader())
    assertEquals("oops", r.readLine())
    assertThrows(classOf[NullPointerException], p.errorReader(null))

    val q = new MinimalProcess()
    q.errorReader(StandardCharsets.UTF_16)
    assertThrows(
      classOf[IllegalStateException],
      q.errorReader(StandardCharsets.UTF_8)
    )
  }

  @Test def outputWriter(): Unit = {
    val p = new MinimalProcess()
    val w = p.outputWriter(StandardCharsets.UTF_8)
    assertSame(w, p.outputWriter(StandardCharsets.UTF_8))
    w.write("héllo")
    w.flush()
    assertEquals("héllo", new String(p.stdin.toByteArray(), "UTF-8"))
    assertThrows(
      classOf[IllegalStateException],
      p.outputWriter(StandardCharsets.UTF_16)
    )
    assertThrows(classOf[NullPointerException], p.outputWriter(null))
    assertNotNull(new MinimalProcess().outputWriter())
  }
}
