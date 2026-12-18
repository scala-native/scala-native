package scala.compiler

import scala.collection.mutable.ListBuffer

import org.junit.Assert._
import org.junit.Test

class SeqLiteralTest {
  @noinline def id[T](x: T): T = x

  @Test def listAndSeqLiterals(): Unit = {
    val a = id("a")
    assertEquals(List("a", "b", "c"), List(a, "b", "c"))
    assertEquals(List(1, 2), List(id(1), id(2)))
    assertEquals(List('x', 'y'), List(id('x'), 'y'))
    assertEquals(List((), ()), List(id(()), ()))
    assertEquals(List(List(1), Nil), List(List(id(1)), List()))
    assertEquals(3, List(1.5, 2.5, 3.5).size)
    assertTrue(Seq(a, a).isInstanceOf[List[_]])
    assertSame(Nil, Seq())
    assertEquals((1 to 8).toList, List(1, 2, 3, 4, 5, 6, 7, 8))
    assertEquals(List[Any](1, "a", null), List(id[Any](1), a, null))
  }

  @Test def elementsAreEvaluatedInOrder(): Unit = {
    val order = ListBuffer.empty[Int]
    def next(i: Int): Int = { order += i; i }
    assertEquals(List(1, 2, 3), List(next(1), next(2), next(3)))
    assertEquals(List(1, 2, 3), order.toList)
  }
}
