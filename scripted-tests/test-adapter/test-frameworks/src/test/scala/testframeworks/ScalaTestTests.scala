package testframeworks

import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.funsuite.AnyFunSuite

class ScalaTestListSuite extends AnyFunSuite {
  test("reverse")(assert(List(1, 2).reverse == List(2, 1)))
  test("sum")(assert(List(1, 2).sum == 3))
}

class ScalaTestStringSpec extends AnyFlatSpec {
  "A string" should "have a length" in assert("foo".length() == 3)
  it should "be empty without characters" in assert("".isEmpty())
}
