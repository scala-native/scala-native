package testframeworks

import wvlet.airspec.AirSpec

class AirSpecListTest extends AirSpec {
  test("reverse")(List(1, 2).reverse shouldBe List(2, 1))
  test("sum")(List(1, 2).sum shouldBe 3)
}

class AirSpecStringTest extends AirSpec {
  test("length")("foo".length() shouldBe 3)
  test("isEmpty")("".isEmpty() shouldBe true)
}
