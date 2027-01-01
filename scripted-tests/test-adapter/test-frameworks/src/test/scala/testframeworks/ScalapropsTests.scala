package testframeworks

import scalaprops.Property.forAll
import scalaprops.Scalaprops

object ScalapropsListTests extends Scalaprops {
  property("reverse") = forAll((xs: List[Int]) => xs.reverse.reverse == xs)
  property("size") = forAll { (xs: List[Int], ys: List[Int]) =>
    (xs ++ ys).size == xs.size + ys.size
  }
}

object ScalapropsIntTests extends Scalaprops {
  property("commutative") = forAll((a: Int, b: Int) => a + b == b + a)
  property("identity") = forAll((a: Int) => a + 0 == a)
}
