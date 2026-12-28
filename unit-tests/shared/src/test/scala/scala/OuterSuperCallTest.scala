package scala

import org.junit.Assert._
import org.junit.Test

/** `Outer.super[Parent].method` called from an inner class. */
class OuterSuperCallTest {
  import OuterSuperCallTest._

  private val outer = new Outer("x")
  private val inner = new outer.Inner

  @Test def traitParents(): Unit = {
    assertEquals("T1-x", inner.first)
    assertEquals("T2-x-1", inner.second(1))
  }

  @Test def classParent(): Unit =
    assertEquals("Base-x", inner.base)

  @Test def lambdaInInnerClass(): Unit =
    assertEquals("T1-x", inner.lambda())

  @Test def nestedInnerClass(): Unit = {
    val nested = new inner.Nested
    assertEquals("T1-x", nested.first)
    assertEquals("Inner-T3", nested.third)
  }
}

object OuterSuperCallTest {
  class Base(val id: String) {
    private val prefix = "Base"
    def base: String = s"$prefix-$id"
  }
  trait T1 { self: Base =>
    private val prefix = "T1"
    def first: String = s"$prefix-$id"
  }
  trait T2 { self: Base =>
    private val prefix = "T2"
    def second(n: Int): String = s"$prefix-$id-$n"
  }
  trait T3 {
    private val suffix = "T3"
    def name: String
    def third: String = s"$name-$suffix"
  }

  class Outer(id: String) extends Base(id) with T1 with T2 {
    override def base: String = "Outer"
    override def first: String = "Outer"
    override def second(n: Int): String = "Outer"

    class Inner extends T3 {
      def name: String = "Inner"
      override def third: String = "Inner"

      def base: String = Outer.super[Base].base
      def first: String = Outer.super[T1].first
      def second(n: Int): String = Outer.super[T2].second(n)
      def lambda: () => String = () => Outer.super[T1].first

      class Nested {
        def first: String = Outer.super[T1].first
        def third: String = Inner.super[T3].third
      }
    }
  }
}
