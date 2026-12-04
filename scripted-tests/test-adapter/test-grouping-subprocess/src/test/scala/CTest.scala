package test

import org.junit.Assert._
import org.junit.Test

class CTest {
  @Test def run(): Unit = {
    assertEquals(9, Lib.square(3))
    Record("CTest")
  }
}
