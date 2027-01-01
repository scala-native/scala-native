package testframeworks

import org.scalacheck.Prop.forAll
import org.scalacheck.Properties

object ScalaCheckListProperties extends Properties("List") {
  property("reverse") = forAll((xs: List[Int]) => xs.reverse.reverse == xs)
  property("size") = forAll { (xs: List[Int], ys: List[Int]) =>
    (xs ++ ys).size == xs.size + ys.size
  }
}

object ScalaCheckStringProperties extends Properties("String") {
  property("startsWith") =
    forAll((a: String, b: String) => (a + b).startsWith(a))
  property("length") = forAll { (a: String, b: String) =>
    (a + b).length() == a.length() + b.length()
  }
}
