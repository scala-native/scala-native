package testframeworks

import zio.ZIO
import zio.test._

object ZIOListSpec extends ZIOSpecDefault {
  def spec: Spec[Any, Any] = suite("ZIOListSpec")(
    test("reverse")(assertTrue(List(1, 2).reverse == List(2, 1))),
    test("sum")(assertTrue(List(1, 2).sum == 3))
  )
}

object ZIOEffectSpec extends ZIOSpecDefault {
  def spec: Spec[Any, Any] = suite("ZIOEffectSpec")(
    test("succeed")(ZIO.succeed(1).map(x => assertTrue(x == 1))),
    test("attempt")(ZIO.attempt("foo".length()).map(x => assertTrue(x == 3)))
  )
}
