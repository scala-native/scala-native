package testframeworks

import org.junit.Assert._
import org.junit.Test

class JUnitListTest {
  @Test def reverse(): Unit = assertEquals(List(2, 1), List(1, 2).reverse)
  @Test def sum(): Unit = assertEquals(3, List(1, 2).sum)
}

class JUnitStringTest {
  @Test def length(): Unit = assertEquals(3, "foo".length())
  @Test def isEmpty(): Unit = assertTrue("".isEmpty())
}

/** Fails only on demand, to check how failures are reported */
class JUnitFailingTest {
  @Test def fail(): Unit =
    if (sys.env.contains("FAIL_TEST")) throw new RuntimeException("on demand")
}
