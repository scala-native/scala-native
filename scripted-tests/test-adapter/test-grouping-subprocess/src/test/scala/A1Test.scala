package test

import org.junit.Assert._
import org.junit.Test

class A1Test {
  @Test def run(): Unit = {
    assertEquals(9, Lib.square(3))
    Record("A1Test")
  }
}
