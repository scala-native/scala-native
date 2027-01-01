package testframeworks

import hedgehog._
import hedgehog.runner._

object HedgehogListProperties extends Properties {
  private val ints = Gen.int(Range.linear(-100, 100)).list(Range.linear(0, 20))

  def tests: List[Test] = List(
    property("reverse", ints.forAll.map(xs => xs.reverse.reverse ==== xs)),
    example("sum", List(1, 2).sum ==== 3)
  )
}

object HedgehogStringProperties extends Properties {
  private val strings = Gen.string(Gen.alpha, Range.linear(0, 20))

  def tests: List[Test] = List(
    property("reverse", strings.forAll.map(s => s.reverse.reverse ==== s)),
    example("length", "foo".length() ==== 3)
  )
}
