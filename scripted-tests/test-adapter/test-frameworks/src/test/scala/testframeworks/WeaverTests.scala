package testframeworks

import cats.effect.IO
import weaver.{FunSuite, SimpleIOSuite}

object WeaverListSuite extends FunSuite {
  test("reverse")(expect(List(1, 2).reverse == List(2, 1)))
  test("sum")(expect(List(1, 2).sum == 3))
}

object WeaverIOSuite extends SimpleIOSuite {
  test("pure")(IO.pure(1).map(x => expect(x == 1)))
  test("delay")(IO.delay("foo".length()).map(x => expect(x == 3)))
}
