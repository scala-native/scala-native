package scala

import org.junit.Assert._
import org.junit.Test

class ExceptionHandlingTest {
  class A extends Exception
  class B extends Exception
  class C extends Exception

  def throwA() = throw new A
  def throwB() = throw new B
  def throwC() = throw new C

  @Test def test1(): Unit = {
    assertTrue {
      try {
        try throwB()
        catch {
          case a: A => false
        }
      } catch {
        case b: B => true
      }
    }
  }

  @Test def test2(): Unit = {
    assertTrue {
      try throwA()
      catch {
        case a: A => true
        case b: B => false
      }
    }
  }

  @Test def test3(): Unit = {
    assertTrue {
      try throwB()
      catch {
        case a: A => false
        case b: B => true
      }
    }
  }

  /* Inlined into the try of its caller in release builds, where the throw of
   * the field becomes a jump to the handler after a null check.
   */
  final class Signals(val signal: Throwable) {
    def take(empty: Boolean): Int = if (empty) throw signal else 1
  }

  def take(signals: Signals, empty: Boolean): String =
    try signals.take(empty).toString
    catch {
      case _: NullPointerException => "npe"
      case _: C                    => "signal"
    }

  @Test def throwOfAFieldInInlinedCallee(): Unit = {
    val signals = new Signals(new C)
    assertEquals("1", take(signals, empty = false))
    assertEquals("signal", take(signals, empty = true))
    assertEquals("npe", take(new Signals(null), empty = true))
  }
}
