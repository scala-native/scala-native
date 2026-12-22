package scala.compiler

import org.junit.Assert._
import org.junit.Test

class StringConcatTest {
  @noinline def id[T](x: T): T = x

  @Test def concatenationOfValuesAndConstants(): Unit = {
    val s = id("abc")
    val long = id("x" * 100)
    val nul: String = id(null)
    assertEquals("abcabc", s + s)
    assertEquals("abc=42;", s + "=" + id(42) + ";")
    assertEquals("abcnull", s + nul)
    assertEquals("null1.5true", nul + id(1.5) + id(true))
    assertEquals("c" + long + "c", id('c') + long + id('c'))
    assertEquals(203, (long + s + long).length)
    assertEquals("abc-1x7", s + id(-1L) + "x" + id(7.toByte))
    assertEquals("42", "" + id(42))
  }
}
