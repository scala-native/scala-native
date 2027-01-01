package testframeworks

import org.specs2.mutable.Specification

class Specs2ListSpec extends Specification {
  "List" should {
    "reverse" in { List(1, 2).reverse must beEqualTo(List(2, 1)) }
    "sum" in { List(1, 2).sum must beEqualTo(3) }
  }
}

class Specs2StringSpec extends Specification {
  "String" should {
    "have a length" in { "foo".length() must beEqualTo(3) }
    "be empty" in { "".isEmpty() must beTrue }
  }
}
