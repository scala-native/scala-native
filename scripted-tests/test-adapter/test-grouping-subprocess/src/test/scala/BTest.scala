package test

import org.junit.Assert._
import org.junit.Test

class BTest {
  @Test def run(): Unit = {
    assertEquals(9, Lib.square(3))
    Record("BTest")
  }
}
