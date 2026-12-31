package testframeworks

class MUnitListSuite extends munit.FunSuite {
  test("reverse")(assertEquals(List(1, 2).reverse, List(2, 1)))
  test("sum")(assertEquals(List(1, 2).sum, 3))
}

class MUnitStringSuite extends munit.FunSuite {
  test("length")(assertEquals("foo".length(), 3))
  test("isEmpty")(assert("".isEmpty()))
}
