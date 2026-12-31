package org.scalanative.testsuite.javalib.lang

import org.junit.Assert._
import org.junit.Test

import org.scalanative.testsuite.utils.AssertThrows.assertThrows

/* The optimizer guards calls with two implementations by a test of the class
 * of the receiver, and loads the class of getClass from the object header.
 * Both have to keep the NullPointerException of a null receiver.
 */
class ObjectGetClassTest {
  import ObjectGetClassTest._

  @Test def getClassOfEachClass(): Unit = {
    assertEquals(classOf[Square], pick(0).getClass())
    assertEquals(classOf[Triangle], pick(1).getClass())
    assertEquals(classOf[Array[Int]], ints(4).getClass())
  }

  @Test def getClassOfNullThrows(): Unit = {
    assertThrows(classOf[NullPointerException], pick(2).getClass())
    assertThrows(classOf[NullPointerException], ints(-1).getClass())
  }

  @Test def callWithTwoImplementations(): Unit = {
    assertEquals(4, pick(0).area)
    assertEquals(3, pick(1).area)
    val shapes = Array.tabulate(16)(i => pick(i % 2))
    var sum = 0
    var i = 0
    while (i < shapes.length) { sum += shapes(i).area; i += 1 }
    assertEquals(56, sum)
  }

  @Test def callWithTwoImplementationsOnNullThrows(): Unit = {
    assertThrows(classOf[NullPointerException], pick(2).area)
    val shapes = Array.tabulate(4)(pick(_))
    var sum = 0
    assertThrows(
      classOf[NullPointerException], {
        var i = 0
        while (i < shapes.length) { sum += shapes(i).area; i += 1 }
      }
    )
    assertEquals(7, sum)
  }
}

object ObjectGetClassTest {
  sealed trait Shape { def area: Int }
  final class Square extends Shape { def area: Int = 4 }
  final class Triangle extends Shape { def area: Int = 3 }

  @noinline def pick(i: Int): Shape = i match {
    case 0 => new Square
    case 1 => new Triangle
    case _ => null
  }

  @noinline def ints(n: Int): Array[Int] =
    if (n < 0) null else new Array[Int](n)
}
