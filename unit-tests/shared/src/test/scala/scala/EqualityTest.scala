package scala

import org.junit.Assert._
import org.junit.Test

class EqualityTest {
  case class O(m: Int)

  @Test def caseClassEquality(): Unit = {
    assertTrue(O(5) == O(5))
  }

  @Test def nullEqualsNull(): Unit = {
    assertTrue((null: Object) == (null: Object))
  }

  @Test def nullDoesNotEqualObject(): Unit = {
    val obj = new Object
    assertTrue((null: Object) != obj)
  }

  @Test def objectDoesNotEqualNull(): Unit = {
    val obj = new Object
    assertTrue(obj != (null: Object))
  }

  @Test def notEqNullDoesNotCallEquals(): Unit = {
    var equalsCalled = false
    val obj = new Object {
      override def equals(other: Any) = {
        equalsCalled = true
        other.asInstanceOf[AnyRef] eq this
      }
    }
    assertTrue(obj != null)
    assertFalse(equalsCalled)
    val iamnull: Any = null
    assertTrue(obj != iamnull)
    assertTrue(equalsCalled)
  }

  @Test def boxedNumbersCooperativeEquality(): Unit = {
    def eqv(x: Any, y: Any): Boolean = x == y
    val big = 1 << 20
    assertTrue(eqv(big, Integer.valueOf(big)))
    assertFalse(eqv(big, big + 1))
    assertTrue(eqv(Long.MaxValue, java.lang.Long.valueOf(Long.MaxValue)))
    assertFalse(eqv(Long.MaxValue, Long.MinValue))
    assertTrue(eqv(big, big.toLong))
    assertTrue(eqv(big.toLong, big))
    assertTrue(eqv(big, big.toDouble))
    assertTrue(eqv(7, 7.toByte))
    assertTrue(eqv(65, 'A'))
    assertTrue(eqv(0.0, -0.0))
    assertFalse(eqv(1, "1"))
    assertFalse(eqv(1, null))
    assertFalse(eqv(null, 1L))
  }
}
