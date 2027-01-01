package testframeworks

import verify.BasicTestSuite

object VerifyListTests extends BasicTestSuite {
  test("reverse")(assert(List(1, 2).reverse == List(2, 1)))
  test("sum")(assert(List(1, 2).sum == 3))
}

object VerifyStringTests extends BasicTestSuite {
  test("length")(assert("foo".length() == 3))
  test("isEmpty")(assert("".isEmpty()))
}
