package testframeworks

import utest._

object UTestListTests extends TestSuite {
  val tests = Tests {
    test("reverse") { assert(List(1, 2).reverse == List(2, 1)) }
    test("sum") { assert(List(1, 2).sum == 3) }
  }
}

object UTestStringTests extends TestSuite {
  val tests = Tests {
    test("length") { assert("foo".length() == 3) }
    test("isEmpty") { assert("".isEmpty()) }
  }
}
