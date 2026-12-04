package test

import org.junit.Assert._
import org.junit.Test

class A2Test {
  @Test def run(): Unit = {
    assertEquals(9, Lib.square(3))
    Record("A2Test")
  }
}
